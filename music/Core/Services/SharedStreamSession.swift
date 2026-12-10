import Foundation
import AVFoundation
import UniformTypeIdentifiers

/// One network download of a remote track that is shared by playback and the audio cache.
///
/// * A single sequential `GET` (no `Range`) downloads the whole file into a temporary file.
/// * `AVPlayer` reads the track through an `AVAssetResourceLoader` backed by this session:
///   bytes that are already on disk are served from the file, bytes that are not yet there are
///   either awaited (when the sequential download is about to reach them) or fetched with a
///   short-lived `Range` request (seeks, `moov` atoms at the end of an `.m4a`, ...).
/// * When the sequential download finishes, the file is handed to `SongCacheManager`, which runs the
///   very same post-processing as for a classic cache download (FLAC -> ALAC, naming, index, UI).
///
/// The session keeps serving the player after the hand-off (it holds its own link to the file), so
/// playback is never interrupted by the cache finalization. All mutable state is confined to `queue`,
/// which is also the delegate queue of the resource loader and of the underlying `URLSession`.
final class SharedStreamSession: NSObject, AVAssetResourceLoaderDelegate, URLSessionDataDelegate, @unchecked Sendable {
    static let scheme = "musicstream"
    /// A request more than this far beyond the downloaded frontier gets its own `Range` request.
    private static let sideFetchGap: Int64 = 1024 * 1024
    private static let maxSideFetchAttempts = 3
    private static let serveChunkSize: Int64 = 256 * 1024

    private final class PendingRequest {
        let request: AVAssetResourceLoadingRequest
        var sideTask: URLSessionDataTask?
        var sideAttempts = 0
        init(_ request: AVAssetResourceLoadingRequest) { self.request = request }
    }

    private enum SessionError: Error { case aborted }

    let song: Song
    let queue: DispatchQueue
    /// Custom-scheme URL to give to `AVURLAsset`.
    let assetUrl: URL

    private let sourceUrl: URL
    private weak var manager: SongCacheManager?
    private var urlSession: URLSession!
    private let tempUrl: URL

    private var mainTask: URLSessionDataTask?
    private var writeHandle: FileHandle?
    private var readHandle: FileHandle?
    private var pending: [PendingRequest] = []

    private var contentLength: Int64 = 0
    private var mimeType: String?
    private var frontier: Int64 = 0
    private var isComplete = false
    private var handedOff = false
    private var isFinished = false
    private var playerAttached = true
    private var rangeSupported = true
    private var lastReportedPercent = -1

    init(song: Song, sourceUrl: URL, manager: SongCacheManager) {
        self.song = song
        self.sourceUrl = sourceUrl
        self.manager = manager
        self.queue = DispatchQueue(label: "com.music.cache.stream.\(UUID().uuidString)", qos: .userInitiated)
        self.tempUrl = FileManager.default.temporaryDirectory
            .appendingPathComponent("music_stream_\(UUID().uuidString).part")

        let ext = AudioTranscoder.normalizedExtension(suffix: song.format, contentType: nil)
        let safeId = manager.safeIdentifier(for: song.id)
        self.assetUrl = URL(string: "\(SharedStreamSession.scheme)://stream/\(safeId).\(ext)")
            ?? URL(string: "\(SharedStreamSession.scheme)://stream/track.\(ext)")!

        super.init()

        let operationQueue = OperationQueue()
        operationQueue.maxConcurrentOperationCount = 1
        operationQueue.underlyingQueue = queue

        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 3600
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        // Keep Content-Length equal to the number of bytes we receive.
        config.httpAdditionalHeaders = ["Accept-Encoding": "identity"]
        self.urlSession = URLSession(configuration: config, delegate: self, delegateQueue: operationQueue)
    }

    // MARK: - Public API (any thread)

    func start() {
        queue.async { [self] in
            guard !isFinished else { return }
            guard FileManager.default.createFile(atPath: tempUrl.path, contents: nil),
                  let writer = try? FileHandle(forWritingTo: tempUrl),
                  let reader = try? FileHandle(forReadingFrom: tempUrl) else {
                teardown(notifyManager: true)
                return
            }
            writeHandle = writer
            readHandle = reader

            var request = URLRequest(url: sourceUrl)
            request.cachePolicy = .reloadIgnoringLocalCacheData
            let task = urlSession.dataTask(with: request)
            mainTask = task
            task.resume()
        }
    }

    /// A (new) `AVURLAsset` is about to use this session again, e.g. the same song was replayed while
    /// its detached background download was still running. Returns false if the session already ended.
    /// Synchronous so it is ordered after any pending `endPlaybackUse()`; the session queue never waits on other queues.
    func reserveForPlayer() -> Bool {
        queue.sync {
            guard !isFinished else { return false }
            playerAttached = true
            return true
        }
    }

    /// The player no longer uses this session (track changed, stopped or promoted to a local file).
    /// Keeps downloading in the background only if the track is at least half done and the network allows it.
    func endPlaybackUse(keepAboveProgress: Double = 0.5) {
        queue.async { [self] in
            guard !isFinished else { return }
            playerAttached = false
            dropPendingRequests()

            if isComplete {
                teardown(notifyManager: false)
                return
            }
            let blocked = manager?.isAutoCacheBlockedByNetwork ?? true
            if currentProgress >= keepAboveProgress && !blocked {
                return // finish the download without a player
            }
            teardown(notifyManager: true)
        }
    }

    /// Aborts the download and discards everything.
    func cancel() {
        queue.async { [self] in
            teardown(notifyManager: !handedOff)
        }
    }

    // MARK: - AVAssetResourceLoaderDelegate (runs on `queue`)

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
    ) -> Bool {
        guard !isFinished else {
            loadingRequest.finishLoading(with: SessionError.aborted)
            return true
        }
        pending.append(PendingRequest(loadingRequest))
        processPending()
        return true
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        didCancel loadingRequest: AVAssetResourceLoadingRequest
    ) {
        guard let entry = pending.first(where: { $0.request === loadingRequest }) else { return }
        cancelSideFetch(entry)
        pending.removeAll { $0 === entry }
    }

    // MARK: - URLSessionDataDelegate (runs on `queue`)

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        guard !isFinished else {
            completionHandler(.cancel)
            return
        }

        if dataTask === mainTask {
            // A shared stream needs a plain 200 with a known length; anything else (chunked or
            // transcoded streams, redirects to HTML error pages, ...) is left to the direct-playback fallback.
            guard let http = response as? HTTPURLResponse,
                  http.statusCode == 200,
                  response.expectedContentLength > 0 else {
                completionHandler(.cancel)
                teardown(notifyManager: true)
                return
            }
            contentLength = response.expectedContentLength
            mimeType = http.mimeType
            completionHandler(.allow)
            processPending()
        } else if let entry = pending.first(where: { $0.sideTask === dataTask }) {
            if let http = response as? HTTPURLResponse, http.statusCode == 206 {
                completionHandler(.allow)
            } else {
                // Server ignores Range: wait for the sequential download instead.
                rangeSupported = false
                entry.sideTask = nil
                completionHandler(.cancel)
            }
        } else {
            completionHandler(.cancel)
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard !isFinished else { return }

        if dataTask === mainTask {
            guard let writer = writeHandle else { return }
            do {
                try writer.write(contentsOf: data)
            } catch {
                teardown(notifyManager: true)
                return
            }
            frontier += Int64(data.count)
            processPending()
            reportProgress()
        } else if let entry = pending.first(where: { $0.sideTask === dataTask }) {
            guard !entry.request.isCancelled, !entry.request.isFinished,
                  let dataRequest = entry.request.dataRequest else { return }
            let remaining = requestEnd(for: dataRequest) - dataRequest.currentOffset
            if remaining > 0 {
                dataRequest.respond(with: data.prefix(Int(min(remaining, Int64(data.count)))))
            }
            processPending()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let cancelled = (error as NSError?)?.code == NSURLErrorCancelled

        if task === mainTask {
            mainTask = nil
            guard !isFinished, !cancelled else { return }
            guard error == nil, contentLength > 0, frontier == contentLength else {
                teardown(notifyManager: true)
                return
            }
            isComplete = true
            try? writeHandle?.close()
            writeHandle = nil
            processPending()
            handOffCompletedDownload()
        } else if let entry = pending.first(where: { $0.sideTask === task }) {
            entry.sideTask = nil
            if let error, !cancelled {
                finish(entry, error: error)
            } else {
                processPending()
            }
        }
    }

    // MARK: - Serving the player

    private var currentProgress: Double {
        contentLength > 0 ? min(1, Double(frontier) / Double(contentLength)) : 0
    }

    private func requestEnd(for dataRequest: AVAssetResourceLoadingDataRequest) -> Int64 {
        if dataRequest.requestsAllDataToEndOfResource { return contentLength }
        return min(contentLength, dataRequest.requestedOffset + Int64(dataRequest.requestedLength))
    }

    private func processPending() {
        guard !isFinished else { return }
        for entry in pending {
            serve(entry)
        }
    }

    private func serve(_ entry: PendingRequest) {
        let request = entry.request
        if request.isCancelled || request.isFinished {
            cancelSideFetch(entry)
            pending.removeAll { $0 === entry }
            return
        }
        // Nothing can be answered before the response headers told us the length.
        guard contentLength > 0 else { return }

        if let info = request.contentInformationRequest {
            info.contentType = contentTypeIdentifier
            info.contentLength = contentLength
            info.isByteRangeAccessSupported = true
        }

        guard let dataRequest = request.dataRequest else {
            request.finishLoading()
            pending.removeAll { $0 === entry }
            return
        }

        let end = requestEnd(for: dataRequest)
        var offset = dataRequest.currentOffset

        while offset < end && offset < frontier {
            let count = Int(min(Self.serveChunkSize, end - offset, frontier - offset))
            guard let chunk = readFile(offset: offset, count: count), !chunk.isEmpty else {
                finish(entry, error: SessionError.aborted)
                return
            }
            // The file has caught up with this request: a pending range request is obsolete.
            cancelSideFetch(entry)
            dataRequest.respond(with: chunk)
            offset += Int64(chunk.count)
        }

        if offset >= end {
            cancelSideFetch(entry)
            request.finishLoading()
            pending.removeAll { $0 === entry }
            return
        }

        if entry.sideTask == nil,
           rangeSupported,
           entry.sideAttempts < Self.maxSideFetchAttempts,
           offset - frontier > Self.sideFetchGap {
            startSideFetch(entry, from: offset, to: end)
        }
    }

    private func startSideFetch(_ entry: PendingRequest, from offset: Int64, to end: Int64) {
        var request = URLRequest(url: sourceUrl)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("bytes=\(offset)-\(end - 1)", forHTTPHeaderField: "Range")
        let task = urlSession.dataTask(with: request)
        entry.sideTask = task
        entry.sideAttempts += 1
        task.resume()
    }

    private func cancelSideFetch(_ entry: PendingRequest) {
        guard let task = entry.sideTask else { return }
        entry.sideTask = nil // clear first so late callbacks of this task are ignored
        task.cancel()
    }

    private func finish(_ entry: PendingRequest, error: Error) {
        cancelSideFetch(entry)
        pending.removeAll { $0 === entry }
        if !entry.request.isCancelled && !entry.request.isFinished {
            entry.request.finishLoading(with: error)
        }
    }

    private func dropPendingRequests() {
        for entry in pending {
            cancelSideFetch(entry)
        }
        pending.removeAll()
    }

    private func readFile(offset: Int64, count: Int) -> Data? {
        guard let reader = readHandle else { return nil }
        do {
            try reader.seek(toOffset: UInt64(offset))
            return try reader.read(upToCount: count)
        } catch {
            return nil
        }
    }

    /// UTI describing the container, preferably derived from the server's `Content-Type`.
    private var contentTypeIdentifier: String {
        if let mime = mimeType?.split(separator: ";").first.map({ String($0).trimmingCharacters(in: .whitespaces).lowercased() }),
           let type = UTType(mimeType: mime),
           !type.isDynamic,
           type.conforms(to: .audio) {
            return type.identifier
        }
        switch AudioTranscoder.normalizedExtension(suffix: song.format, contentType: mimeType) {
        case "mp3": return "public.mp3"
        case "flac": return "org.xiph.flac"
        case "m4a", "mp4", "alac": return "com.apple.m4a-audio"
        case "aac": return "public.aac-audio"
        case "wav": return "com.microsoft.waveform-audio"
        case "aif", "aiff": return "public.aiff-audio"
        default: return "public.audio"
        }
    }

    // MARK: - Cache hand-off & lifecycle

    private func reportProgress() {
        let percent = Int(currentProgress * 100)
        guard percent != lastReportedPercent else { return }
        lastReportedPercent = percent
        manager?.streamSessionDidProgress(songId: song.id, progress: max(0.05, currentProgress))
    }

    private func handOffCompletedDownload() {
        let handoffUrl = tempUrl.deletingLastPathComponent()
            .appendingPathComponent("music_stream_\(UUID().uuidString).download")
        do {
            // A hard link keeps our copy alive for the player while the cache consumes (moves/deletes) the other name.
            try FileManager.default.linkItem(at: tempUrl, to: handoffUrl)
        } catch {
            do {
                try FileManager.default.copyItem(at: tempUrl, to: handoffUrl)
            } catch {
                teardown(notifyManager: true)
                return
            }
        }
        handedOff = true
        manager?.streamSessionDidComplete(self, handoffUrl: handoffUrl, mimeType: mimeType)
        if !playerAttached {
            teardown(notifyManager: false)
        }
    }

    /// Stops everything and removes our temp file. `notifyManager` is false once the download was
    /// handed to the cache (which then owns the bookkeeping) or when the manager initiated the stop.
    private func teardown(notifyManager: Bool) {
        guard !isFinished else { return }
        isFinished = true

        let task = mainTask
        mainTask = nil
        task?.cancel()

        for entry in pending {
            cancelSideFetch(entry)
            if !entry.request.isCancelled && !entry.request.isFinished {
                entry.request.finishLoading(with: SessionError.aborted)
            }
        }
        pending.removeAll()

        try? writeHandle?.close()
        try? readHandle?.close()
        writeHandle = nil
        readHandle = nil
        try? FileManager.default.removeItem(at: tempUrl)
        urlSession.invalidateAndCancel() // breaks the URLSession -> delegate retain cycle

        if notifyManager {
            manager?.streamSessionDidTerminate(self)
        }
    }
}
