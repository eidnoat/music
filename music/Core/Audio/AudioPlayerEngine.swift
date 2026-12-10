import Foundation
import AVFoundation
import Combine
#if os(iOS)
import UIKit
#endif

public final class AudioPlayerEngine: ObservableObject, @unchecked Sendable {
    public static let shared = AudioPlayerEngine()
    
    private let player = AVPlayer()
    private var timeObserverToken: Any?
    private var cancellables = Set<AnyCancellable>()
    
    @Published public var currentSong: Song?
    @Published public var status: PlaybackStatus = .stopped
    @Published public var volume: Float = 0.8 {
        didSet {
            player.volume = volume
            UserDefaults.standard.set(volume, forKey: "music.player.volume")
        }
    }
    
    @Published public var parsedLyrics: ParsedLyrics = ParsedLyrics()
    public var activeLyricIndex: Int = -1
    
    public let progress = AudioProgressTracker.shared
    public var currentTime: TimeInterval {
        get { progress.currentTime }
        set { progress.currentTime = newValue }
    }
    public var duration: TimeInterval {
        get { progress.duration }
        set { progress.duration = newValue }
    }
    
    private let playQueue = PlayQueueManager.shared
    private var scrobbledCurrentSong = false
    /// Only used when a track is played directly (no shared stream: metered network, fallback, ...):
    /// it is then cached only after min(15 s, 25 % of the track) of playback, not on tap.
    private var playbackCacheTriggered = false
    /// While set, the current remote track is played through (and cached from) one shared download.
    private var activeStreamSession: SharedStreamSession?
    private let playbackCacheDelay: TimeInterval = 15.0
    private var isSeeking = false
    private var seekGeneration = 0
    private var playbackGeneration = 0
    private var flacPrepareTask: Task<Void, Never>?
    private var ephemeralLocalUrl: URL?
    private var isPlayingRawRemoteFLAC = false
    private var didSeekOnRemoteFLAC = false
    private var shouldPlayAfterPreparation = false
    private var pendingInitialSeekTime: TimeInterval?
    private var itemStatusObservation: NSKeyValueObservation?
    private var timeControlObservation: NSKeyValueObservation?
    private var playerTimeControlObservation: NSKeyValueObservation?
    #if os(iOS)
    private var wasPlayingBeforeInterruption = false
    #endif
    private var loadingTimeoutTask: Task<Void, Never>?
    private let playbackLoadingTimeout: TimeInterval = 12.0
    @Published public var errorMessage: String? = nil
    
    private init() {
        #if os(iOS)
        configureAudioSession()
        setupAudioSessionNotifications()
        #endif
        
        let savedVol = UserDefaults.standard.object(forKey: "music.player.volume") != nil
            ? UserDefaults.standard.float(forKey: "music.player.volume")
            : UserDefaults.standard.float(forKey: "sylvakru.player.volume")
        self.volume = savedVol > 0 ? savedVol : 0.8
        self.player.volume = self.volume
        
        setupTimeObserver()
        setupPlayerObservers()
        
        // Listen to queue song changes
        playQueue.$currentIndex
            .receive(on: RunLoop.main)
            .sink { [weak self] newIdx in
                guard let self = self else { return }
                guard !self.playQueue.isReorganizingQueue else { return }
                guard newIdx >= 0 && newIdx < self.playQueue.queue.count else { return }
                let song = self.playQueue.queue[newIdx]
                if song.id != self.currentSong?.id {
                    self.loadAndPlay(song: song)
                }
            }
            .store(in: &cancellables)

        SongCacheManager.shared.trackCachedSubject
            .receive(on: RunLoop.main)
            .sink { [weak self] event in
                guard let self else { return }
                guard event.songId == self.currentSong?.id,
                      self.isPlayingRawRemoteFLAC,
                      self.didSeekOnRemoteFLAC,
                      !AudioTranscoder.isFLACFile(at: event.fileUrl) else {
                    return
                }
                let shouldResume = (self.status == .playing || self.status == .loading || self.shouldPlayAfterPreparation)
                self.promoteCurrentTrackToLocalFile(
                    event.fileUrl,
                    targetTime: self.currentTime,
                    shouldResume: shouldResume
                )
            }
            .store(in: &cancellables)
    }
    
    // MARK: - Playback Control
    
    public func playSong(_ song: Song, in queue: [Song]? = nil) {
        if let queue = queue {
            if let idx = queue.firstIndex(where: { $0.id == song.id }) {
                playQueue.setQueue(queue, startAt: idx)
            } else {
                playQueue.setQueue([song] + queue, startAt: 0)
            }
        } else {
            playQueue.append(song)
        }
        loadAndPlay(song: song, forceRestart: true)
    }
    
    public func loadAndPlay(song: Song, forceRestart: Bool = false) {
        assert(Thread.isMainThread, "AudioPlayerEngine.loadAndPlay must be called on the main thread")
        // Idempotency guard: an automated index-driven reload of the already-active stream is a no-op.
        // Explicit user actions (playSong / skip) pass forceRestart to replay from the beginning.
        if !forceRestart,
           song.id == currentSong?.id,
           status == .playing || status == .loading {
            return
        }
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        releaseStreamSession()
        resetPlaybackPreparationState()
        self.errorMessage = nil
        
        // Before unloading outgoing song, commit play count if it met completion threshold
        if !self.scrobbledCurrentSong,
           let previousSong = self.currentSong,
           self.duration > 0,
           (self.currentTime > (self.duration / 2.0) || self.currentTime > 240) {
            triggerScrobbleAndPlayCount(for: previousSong)
        }
        
        // Leaving the previous track: drop its auto-started download unless it is nearly done.
        if let previousSong = self.currentSong, previousSong.id != song.id {
            SongCacheManager.shared.cancelPlaybackCacheIfUnfinished(songId: previousSong.id)
        }
        self.playbackCacheTriggered = false
        
        self.seekGeneration += 1
        self.isSeeking = false
        self.shouldPlayAfterPreparation = true
        self.currentSong = song
        self.currentTime = 0
        self.duration = song.duration
        self.status = .loading
        self.scrobbledCurrentSong = false
        self.activeLyricIndex = -1
        
        StorageManager.shared.recordPlayStart(song: song)
        loadLyrics(for: song)
        
        var playUrl: URL?
        var isLocalOrCached = false
        
        if let cachedUrl = SongCacheManager.shared.getCachedFileUrl(for: song) {
            playUrl = cachedUrl
            isLocalOrCached = true
            SongCacheManager.shared.recordAccess(songId: song.id)
            if let remoteId = song.remoteId {
                Task { await NavidromeClient.shared.scrobble(songId: remoteId, submission: false) }
            }
        } else if let remoteId = song.remoteId {
            playUrl = NavidromeClient.shared.getStreamUrl(songId: remoteId)
            Task { await NavidromeClient.shared.scrobble(songId: remoteId, submission: false) }
        }
        
        guard let url = playUrl else {
            let msg = "Unable to get playback URL"
            self.status = .error(msg)
            self.errorMessage = msg
            return
        }

        if isLocalOrCached {
            if AudioTranscoder.isFLACFile(at: url) {
                flushCurrentPlayerItem()
                self.status = .loading
                NowPlayingManager.shared.updateNowPlaying(
                    song: song,
                    playbackRate: 0.0,
                    currentTime: 0
                )

                let expectedGen = self.playbackGeneration
                self.flacPrepareTask = Task { @MainActor [weak self] in
                    let upgradedUrl = await SongCacheManager.shared.upgradeCachedFLACToALAC(
                        songId: song.id,
                        flacUrl: url
                    )
                    guard !Task.isCancelled,
                          let self,
                          self.playbackGeneration == expectedGen,
                          self.currentSong?.id == song.id else {
                        return
                    }
                    self.flacPrepareTask = nil
                    let initialSeek = self.pendingInitialSeekTime
                    let shouldPlay = self.shouldPlayAfterPreparation
                    self.attachAndStartPlayerItem(
                        url: upgradedUrl,
                        song: song,
                        isLocalOrCached: true,
                        initialSeekTime: initialSeek,
                        shouldPlay: shouldPlay
                    )
                }
                return
            }

            attachAndStartPlayerItem(
                url: url,
                song: song,
                isLocalOrCached: true,
                initialSeekTime: nil,
                shouldPlay: true
            )
        } else {
            let mayBeFLAC = AudioTranscoder.isLikelyFLAC(song) || song.format == nil
            self.isPlayingRawRemoteFLAC = mayBeFLAC

            // Preferred path: one download feeds both the player and the cache. FLAC tracks take this
            // path too; once the download is complete the cache converts it to ALAC exactly as before
            // and `trackCachedSubject` promotes the player to the local file after a seek.
            if let session = SongCacheManager.shared.makeSharedStreamSession(for: song) {
                self.activeStreamSession = session
                attachAndStartPlayerItem(
                    url: session.assetUrl,
                    song: song,
                    isLocalOrCached: false,
                    initialSeekTime: nil,
                    shouldPlay: true,
                    streamSession: session
                )
                return
            }

            attachAndStartPlayerItem(
                url: url,
                song: song,
                isLocalOrCached: false,
                initialSeekTime: nil,
                shouldPlay: true
            )

            if SongCacheManager.shared.isEnabled {
                // Direct playback (e.g. metered network): caching is deferred, see maybeStartPlaybackCache(at:).
            } else if mayBeFLAC, let remoteId = song.remoteId {
                startEphemeralFLACConversion(for: song, remoteId: remoteId, fallbackStreamUrl: url)
            }
        }
    }

    private func makePlayerItem(for url: URL, streamSession: SharedStreamSession? = nil) -> AVPlayerItem {
        if let streamSession {
            // Custom-scheme asset: AVFoundation asks the session for the bytes (see SharedStreamSession).
            let asset = AVURLAsset(url: url)
            asset.resourceLoader.setDelegate(streamSession, queue: streamSession.queue)
            return AVPlayerItem(asset: asset)
        }

        // Only force precise pre-indexing on local files; on remote HTTP streams it forces
        // AVURLAsset to scan/download the entire track before becoming readyToPlay, causing timeouts.
        if url.isFileURL {
            let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
            return AVPlayerItem(asset: asset)
        }
        return AVPlayerItem(url: url)
    }

    private func flushCurrentPlayerItem() {
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemDidPlayToEndTime, object: nil)
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemPlaybackStalled, object: nil)
        if let oldItem = self.player.currentItem {
            oldItem.cancelPendingSeeks()
            oldItem.asset.cancelLoading()
            self.player.replaceCurrentItem(with: nil)
        }
    }

    private func resetPlaybackPreparationState() {
        playbackGeneration += 1
        flacPrepareTask?.cancel()
        flacPrepareTask = nil
        if let tempUrl = ephemeralLocalUrl {
            try? FileManager.default.removeItem(at: tempUrl)
            ephemeralLocalUrl = nil
        }
        isPlayingRawRemoteFLAC = false
        didSeekOnRemoteFLAC = false
        shouldPlayAfterPreparation = false
        pendingInitialSeekTime = nil
    }

    private func attachAndStartPlayerItem(
        url: URL,
        song: Song,
        isLocalOrCached: Bool,
        initialSeekTime: TimeInterval?,
        shouldPlay: Bool,
        streamSession: SharedStreamSession? = nil
    ) {
        flushCurrentPlayerItem()

        let playerItem = makePlayerItem(for: url, streamSession: streamSession)
        let expectedPlaybackGen = self.playbackGeneration

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(playerItemDidReachEnd),
            name: .AVPlayerItemDidPlayToEndTime,
            object: playerItem
        )
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(playerItemDidStall),
            name: .AVPlayerItemPlaybackStalled,
            object: playerItem
        )

        // Reuse persistent AVPlayer and replace item: frees previous decoded audio buffers
        self.player.replaceCurrentItem(with: playerItem)
        self.player.volume = volume

        if let targetSeek = initialSeekTime {
            self.pendingInitialSeekTime = targetSeek
            self.isSeeking = true
            self.seekGeneration += 1
            let expectedSeekGen = self.seekGeneration
            self.status = shouldPlay ? .loading : .paused
            NowPlayingManager.shared.updateNowPlaying(
                song: song,
                playbackRate: 0.0,
                currentTime: targetSeek
            )

            itemStatusObservation = playerItem.observe(\.status, options: [.new, .initial]) { [weak self] item, _ in
                DispatchQueue.main.async {
                    guard let self,
                          self.playbackGeneration == expectedPlaybackGen,
                          self.currentSong?.id == song.id,
                          self.player.currentItem === item else { return }

                    switch item.status {
                    case .readyToPlay:
                        self.cancelLoadingTimeout()
                        let finalTarget = self.pendingInitialSeekTime ?? targetSeek
                        self.pendingInitialSeekTime = nil
                        if finalTarget > 0 {
                            let cmTime = CMTime(seconds: finalTarget, preferredTimescale: 60000)
                            self.player.seek(to: cmTime, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
                                DispatchQueue.main.async {
                                    guard let self,
                                          self.playbackGeneration == expectedPlaybackGen,
                                          self.seekGeneration == expectedSeekGen else { return }
                                    let resolvedTime = self.resolveSeekTime(requested: finalTarget)
                                    self.finishSeekTransition(resolvedTime: resolvedTime, for: self.currentSong)
                                }
                            }
                        } else {
                            guard self.seekGeneration == expectedSeekGen else { return }
                            self.finishSeekTransition(resolvedTime: 0, for: self.currentSong)
                        }
                    case .failed:
                        self.isSeeking = false
                        self.pendingInitialSeekTime = nil
                        self.cancelLoadingTimeout()
                        if isLocalOrCached {
                            SongCacheManager.shared.removeSong(id: song.id)
                        }
                        let err = item.error?.localizedDescription ?? "Failed to load audio stream"
                        self.handleLoadingFailure(message: err, song: song)
                    case .unknown:
                        break
                    @unknown default:
                        break
                    }
                }
            }
            return
        }

        if isLocalOrCached {
            if shouldPlay {
                self.player.play()
                self.status = .playing
            } else {
                self.player.pause()
                self.status = .paused
            }
            NowPlayingManager.shared.updateNowPlaying(
                song: song,
                playbackRate: shouldPlay ? 1.0 : 0.0,
                currentTime: self.currentTime
            )
        } else {
            self.status = shouldPlay ? .loading : .paused
            NowPlayingManager.shared.updateNowPlaying(
                song: song,
                playbackRate: 0.0,
                currentTime: self.currentTime
            )
        }

        itemStatusObservation = playerItem.observe(\.status, options: [.new, .initial]) { [weak self] item, _ in
            DispatchQueue.main.async {
                guard let self,
                      self.playbackGeneration == expectedPlaybackGen,
                      self.currentSong?.id == song.id,
                      self.player.currentItem === item else { return }
                switch item.status {
                case .readyToPlay:
                    self.cancelLoadingTimeout()
                    if self.status == .loading {
                        self.player.play()
                        self.status = .playing
                        NowPlayingManager.shared.updateNowPlaying(
                            song: song,
                            playbackRate: 1.0,
                            currentTime: self.currentTime
                        )
                    }
                case .failed:
                    self.cancelLoadingTimeout()
                    if isLocalOrCached {
                        SongCacheManager.shared.removeSong(id: song.id)
                    }
                    // The shared stream is an optimisation: if it breaks, retry once with plain direct
                    // playback (and the classic deferred caching) before reporting an error.
                    if let streamSession, self.activeStreamSession === streamSession {
                        self.fallbackToDirectStream(song: song)
                        return
                    }
                    let err = item.error?.localizedDescription ?? "Failed to load audio stream"
                    self.handleLoadingFailure(message: err, song: song)
                case .unknown:
                    break
                @unknown default:
                    break
                }
            }
        }

        if !isLocalOrCached {
            timeControlObservation = self.player.observe(\.timeControlStatus, options: [.new, .initial]) { [weak self] player, _ in
                DispatchQueue.main.async {
                    guard let self,
                          self.playbackGeneration == expectedPlaybackGen,
                          self.currentSong?.id == song.id else { return }
                    if player.timeControlStatus == .playing {
                        self.cancelLoadingTimeout()
                        if self.status == .loading {
                            self.status = .playing
                            NowPlayingManager.shared.updateNowPlaying(
                                song: song,
                                playbackRate: 1.0,
                                currentTime: CMTimeGetSeconds(player.currentTime())
                            )
                        }
                    }
                }
            }

            loadingTimeoutTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(12 * 1_000_000_000))
                guard !Task.isCancelled,
                      let self,
                      self.playbackGeneration == expectedPlaybackGen,
                      self.currentSong?.id == song.id,
                      self.status == .loading else { return }
                self.handleLoadingTimeout(song: song)
            }
        }
    }

    private func releaseStreamSession(cancelDownload: Bool = false) {
        guard let session = activeStreamSession else { return }
        activeStreamSession = nil
        if cancelDownload {
            session.cancel()
        } else {
            session.endPlaybackUse()
        }
    }

    private func fallbackToDirectStream(song: Song) {
        guard let remoteId = song.remoteId,
              let url = NavidromeClient.shared.getStreamUrl(songId: remoteId) else {
            releaseStreamSession(cancelDownload: true)
            handleLoadingFailure(message: "Failed to load audio stream", song: song)
            return
        }

        let resumeAt = self.currentTime
        releaseStreamSession(cancelDownload: true)
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        cancelLoadingTimeout()

        // Direct playback again: let the classic deferred cache take over.
        self.playbackCacheTriggered = false
        self.shouldPlayAfterPreparation = true
        attachAndStartPlayerItem(
            url: url,
            song: song,
            isLocalOrCached: false,
            initialSeekTime: resumeAt > 1 ? resumeAt : nil,
            shouldPlay: true
        )
    }

    private func startEphemeralFLACConversion(for song: Song, remoteId: String, fallbackStreamUrl: URL) {
        let expectedGen = self.playbackGeneration
        let sourceUrl = NavidromeClient.shared.getDownloadUrl(songId: remoteId) ?? fallbackStreamUrl
        let songId = song.id

        self.flacPrepareTask = Task.detached(priority: .utility) { [weak self] in
            var downloadedTempUrl: URL?
            defer {
                if let downloadedTempUrl {
                    try? FileManager.default.removeItem(at: downloadedTempUrl)
                }
            }

            do {
                guard !Task.isCancelled else { return }
                let (tempLocation, response) = try await URLSession.shared.download(from: sourceUrl)
                downloadedTempUrl = tempLocation

                guard !Task.isCancelled else { return }
                if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
                    return
                }
                guard AudioTranscoder.isFLACFile(at: tempLocation) else {
                    return
                }

                let outputUrl = FileManager.default.temporaryDirectory
                    .appendingPathComponent("music_ephemeral_\(UUID().uuidString).m4a")
                do {
                    try AudioTranscoder.convertFLACToALAC(inputURL: tempLocation, outputURL: outputUrl)
                } catch {
                    try? FileManager.default.removeItem(at: outputUrl)
                    throw error
                }

                try? FileManager.default.removeItem(at: tempLocation)
                downloadedTempUrl = nil

                guard !Task.isCancelled else {
                    try? FileManager.default.removeItem(at: outputUrl)
                    return
                }

                await MainActor.run { [weak self] in
                    guard let self,
                          self.playbackGeneration == expectedGen,
                          self.currentSong?.id == songId else {
                        try? FileManager.default.removeItem(at: outputUrl)
                        return
                    }
                    self.flacPrepareTask = nil
                    self.ephemeralLocalUrl = outputUrl
                    if self.didSeekOnRemoteFLAC {
                        let shouldResume = (self.status == .playing || self.status == .loading || self.shouldPlayAfterPreparation)
                        self.promoteCurrentTrackToLocalFile(
                            outputUrl,
                            targetTime: self.currentTime,
                            shouldResume: shouldResume
                        )
                    }
                }
            } catch {
                // Non-fatal: continue playing the active remote stream cleanly
            }
        }
    }

    private func promoteCurrentTrackToLocalFile(_ localUrl: URL, targetTime: TimeInterval, shouldResume: Bool) {
        guard let song = self.currentSong else { return }

        releaseStreamSession()
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil

        isPlayingRawRemoteFLAC = false
        didSeekOnRemoteFLAC = false
        shouldPlayAfterPreparation = shouldResume

        // Mark seeking BEFORE swapping items so iOS timeControlStatus KVO does not flip status to .paused.
        isSeeking = true
        let clampedTarget = min(max(0, targetTime), duration > 0 ? duration : max(0, targetTime))
        currentTime = clampedTarget
        updateLyricsActiveIndex()

        attachAndStartPlayerItem(
            url: localUrl,
            song: song,
            isLocalOrCached: true,
            initialSeekTime: clampedTarget,
            shouldPlay: shouldResume
        )
    }

    private func finishSeekTransition(resolvedTime: TimeInterval, for song: Song?) {
        self.currentTime = resolvedTime
        self.updateLyricsActiveIndex()
        self.isSeeking = false

        let shouldPlayNow = (self.status == .playing)
            || (self.status == .loading && self.shouldPlayAfterPreparation)
        if shouldPlayNow {
            self.player.play()
            self.status = .playing
        } else {
            self.player.pause()
            self.status = .paused
        }
        NowPlayingManager.shared.updateNowPlaying(
            song: song,
            playbackRate: shouldPlayNow ? 1.0 : 0.0,
            currentTime: resolvedTime
        )
    }
    
    private func cancelLoadingTimeout() {
        loadingTimeoutTask?.cancel()
        loadingTimeoutTask = nil
    }
    
    private func handleLoadingTimeout(song: Song) {
        // A stalled shared stream gets one chance to start via plain direct playback before we give up.
        if activeStreamSession != nil {
            fallbackToDirectStream(song: song)
            return
        }
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        resetPlaybackPreparationState()

        self.seekGeneration += 1
        self.isSeeking = false
        flushCurrentPlayerItem()
        player.pause()
        
        releaseStreamSession(cancelDownload: true)
        SongCacheManager.shared.cancelCaching(songId: song.id)
        
        let msg = "Network timeout: track failed to load. Please check your network connection."
        self.status = .error(msg)
        self.errorMessage = msg
    }
    
    private func handleLoadingFailure(message: String, song: Song) {
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        resetPlaybackPreparationState()

        self.seekGeneration += 1
        self.isSeeking = false
        flushCurrentPlayerItem()
        player.pause()
        
        releaseStreamSession(cancelDownload: true)
        SongCacheManager.shared.cancelCaching(songId: song.id)
        
        let msg = "Network error: \(message)"
        self.status = .error(msg)
        self.errorMessage = msg
    }
    
    public func play() {
        if player.currentItem == nil {
            if flacPrepareTask != nil {
                self.shouldPlayAfterPreparation = true
                self.status = .loading
                return
            }
            if let first = playQueue.currentSong {
                loadAndPlay(song: first)
            }
            return
        }
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(true)
        #endif
        self.shouldPlayAfterPreparation = true
        player.play()
        self.status = .playing
        NowPlayingManager.shared.updateNowPlaying(
            song: currentSong,
            playbackRate: 1.0,
            currentTime: currentTime
        )
    }
    
    public func pause() {
        #if os(iOS)
        self.wasPlayingBeforeInterruption = false
        #endif
        self.shouldPlayAfterPreparation = false
        player.pause()
        self.status = .paused
        NowPlayingManager.shared.updateNowPlaying(
            song: currentSong,
            playbackRate: 0.0,
            currentTime: currentTime
        )
    }
    
    public func togglePlayPause() {
        switch status {
        case .playing:
            pause()
        case .loading:
            stop()
        case .paused:
            play()
        case .stopped, .error:
            if let song = currentSong ?? playQueue.currentSong {
                loadAndPlay(song: song)
            }
        }
    }
    
    public func skipToNext() {
        if let next = playQueue.nextSong() {
            loadAndPlay(song: next, forceRestart: true)
        } else {
            stop()
        }
    }
    
    public func skipToPrevious() {
        if currentTime > 3.0 {
            self.scrobbledCurrentSong = false
            seek(to: 0)
        } else if let prev = playQueue.previousSong() {
            loadAndPlay(song: prev, forceRestart: true)
        }
    }
    
    public func seek(to seconds: TimeInterval) {
        guard !seconds.isNaN && !seconds.isInfinite && seconds >= 0 else { return }
        let targetSeconds = min(seconds, duration > 0 ? duration : seconds)

        if player.currentItem == nil && flacPrepareTask != nil {
            self.pendingInitialSeekTime = targetSeconds
            self.currentTime = targetSeconds
            self.updateLyricsActiveIndex()
            return
        }

        if self.pendingInitialSeekTime != nil && self.player.currentItem?.status != .readyToPlay {
            self.pendingInitialSeekTime = targetSeconds
            self.currentTime = targetSeconds
            self.updateLyricsActiveIndex()
            return
        }

        guard player.currentItem != nil else { return }
        let shouldResume = (self.status == .playing || self.status == .loading)

        // A manual seek into the track means the user is really listening: start caching now.
        if targetSeconds > 1 {
            maybeStartPlaybackCache(at: targetSeconds, force: true)
        }

        if self.isPlayingRawRemoteFLAC {
            let readyLocalUrl = (self.currentSong.flatMap { SongCacheManager.shared.getCachedFileUrl(for: $0) } ?? self.ephemeralLocalUrl)
            if let localUrl = readyLocalUrl, !AudioTranscoder.isFLACFile(at: localUrl) {
                promoteCurrentTrackToLocalFile(localUrl, targetTime: targetSeconds, shouldResume: shouldResume)
                return
            } else {
                self.didSeekOnRemoteFLAC = true
            }
        }

        let cmTime = CMTime(seconds: targetSeconds, preferredTimescale: 60000)
        self.seekGeneration += 1
        let currentGeneration = self.seekGeneration
        let expectedPlaybackGen = self.playbackGeneration
        self.isSeeking = true
        self.currentTime = targetSeconds
        self.updateLyricsActiveIndex()

        self.player.currentItem?.cancelPendingSeeks()
        player.seek(to: cmTime, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self = self,
                      self.playbackGeneration == expectedPlaybackGen,
                      self.seekGeneration == currentGeneration else { return }
                let resolvedTime = self.resolveSeekTime(requested: targetSeconds)
                self.finishSeekTransition(resolvedTime: resolvedTime, for: self.currentSong)
            }
        }
    }

    private func resolveSeekTime(requested targetSeconds: TimeInterval) -> TimeInterval {
        let actualSeconds = CMTimeGetSeconds(self.player.currentTime())
        if !actualSeconds.isNaN && actualSeconds.isFinite && actualSeconds >= 0 {
            if abs(actualSeconds - targetSeconds) < 0.02 {
                return targetSeconds
            }
            return actualSeconds
        }
        return targetSeconds
    }
    
    // MARK: - Lyrics
    
    private func loadLyrics(for song: Song) {
        self.parsedLyrics = ParsedLyrics()
        self.activeLyricIndex = -1

        if let embedded = song.lyrics, !embedded.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let parsed = LyricsService.shared.parse(lrcContent: embedded, songDuration: song.duration)
            self.parsedLyrics = parsed
            self.updateLyricsActiveIndex()
            return
        }
        
        if let cached = SongCacheManager.shared.getCachedLyrics(forId: song.id),
           !cached.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let parsed = LyricsService.shared.parse(lrcContent: cached, songDuration: song.duration)
            self.parsedLyrics = parsed
            self.updateLyricsActiveIndex()
            return
        }
        
        if let remoteId = song.remoteId {
            Task { @MainActor [weak self] in
                let lrc = try? await NavidromeClient.shared.getLyrics(songId: remoteId)
                guard let self = self, self.currentSong?.id == song.id else { return }
                if let lrc = lrc {
                    SongCacheManager.shared.saveCachedLyrics(forId: song.id, lyrics: lrc)
                    let parsed = LyricsService.shared.parse(lrcContent: lrc, songDuration: song.duration)
                    self.parsedLyrics = parsed
                    self.updateLyricsActiveIndex()
                } else {
                    self.parsedLyrics = ParsedLyrics(isKaraoke: false, lines: [LyricLine(start: 0, text: "No lyrics available")])
                }
            }
        } else {
            self.parsedLyrics = ParsedLyrics(isKaraoke: false, lines: [LyricLine(start: 0, text: "No lyrics available")])
        }
    }
    
    private func updateLyricsActiveIndex() {
        let active = LyricsService.shared.activeLineIndex(
            in: parsedLyrics.lines,
            position: currentTime
        )
        if active != self.activeLyricIndex {
            self.activeLyricIndex = active
        }
    }
    
    // MARK: - Time Observer & End of Track
    
    private func setupTimeObserver() {
        // 100ms interval (10 Hz) keeps lyrics highlighting tight while remaining lightweight
        let interval = CMTime(seconds: 0.1, preferredTimescale: 600)
        timeObserverToken = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            guard let self = self else { return }
            let seconds = CMTimeGetSeconds(time)
            if !seconds.isNaN && seconds > 0 && self.status == .loading {
                self.cancelLoadingTimeout()
                self.status = .playing
                if let song = self.currentSong {
                    NowPlayingManager.shared.updateNowPlaying(song: song, playbackRate: 1.0, currentTime: seconds)
                }
            }
            guard self.status == .playing else { return }
            guard !self.isSeeking else { return }
            if !seconds.isNaN && seconds >= 0 {
                self.currentTime = seconds
                self.updateLyricsActiveIndex()
            }
            
            if let itemDuration = self.player.currentItem?.duration {
                let durSeconds = CMTimeGetSeconds(itemDuration)
                if !durSeconds.isNaN && durSeconds > 0 && abs(self.duration - durSeconds) > 0.5 {
                    self.duration = durSeconds
                }
            }
            
            self.maybeStartPlaybackCache(at: seconds)
            
            // Scrobble & play count trigger (> 50% duration or > 4 minutes)
            if !self.scrobbledCurrentSong && self.duration > 0 {
                if seconds > (self.duration / 2.0) || seconds > 240 {
                    self.triggerScrobbleAndPlayCount()
                }
            }
        }
    }
    
    /// - Parameter force: skips the time threshold; used when the user seeks, which signals real listening.
    private func maybeStartPlaybackCache(at seconds: TimeInterval, force: Bool = false) {
        guard !playbackCacheTriggered, let song = currentSong else { return }
        // The shared stream is already caching this track; no separate delayed download is needed.
        guard activeStreamSession == nil else { return }
        let cache = SongCacheManager.shared
        guard cache.isEnabled else { return }
        if cache.isSongCached(id: song.id) {
            playbackCacheTriggered = true
            return
        }
        let threshold = duration > 0 ? min(playbackCacheDelay, duration * 0.25) : playbackCacheDelay
        guard force || seconds >= threshold else { return }
        // Metered network: keep checking, so caching starts if the device joins Wi-Fi mid-track.
        guard !cache.isAutoCacheBlockedByNetwork else { return }
        playbackCacheTriggered = true
        cache.startPlaybackCache(for: song)
    }
    
    private func triggerScrobbleAndPlayCount(for song: Song? = nil) {
        guard !self.scrobbledCurrentSong, let targetSong = song ?? self.currentSong else { return }
        self.scrobbledCurrentSong = true
        StorageManager.shared.incrementPlayCount(songId: targetSong.id)
        if let remoteId = targetSong.remoteId {
            Task { await NavidromeClient.shared.scrobble(songId: remoteId, submission: true) }
        }
    }
    
    @objc private func playerItemDidReachEnd() {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            self.triggerScrobbleAndPlayCount()
            
            if self.playQueue.playMode == .repeatOne {
                self.scrobbledCurrentSong = false // Reset so next loop will count as a fresh play!
                self.activeLyricIndex = -1
                #if os(iOS)
                try? AVAudioSession.sharedInstance().setActive(true)
                #endif
                self.shouldPlayAfterPreparation = true
                self.status = .playing
                self.seek(to: 0)
            } else {
                self.skipToNext()
            }
        }
    }
    
    @objc private func playerItemDidStall() {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            if self.status == .playing {
                self.player.play()
            }
        }
    }
    
    public func stop() {
        #if os(iOS)
        self.wasPlayingBeforeInterruption = false
        #endif
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        resetPlaybackPreparationState()
        releaseStreamSession()
        if let song = self.currentSong {
            SongCacheManager.shared.cancelPlaybackCacheIfUnfinished(songId: song.id)
        }
        self.seekGeneration += 1
        self.isSeeking = false
        flushCurrentPlayerItem()
        player.pause()
        self.status = .stopped
        self.currentTime = 0
        self.duration = 0
        self.errorMessage = nil
        NowPlayingManager.shared.updateNowPlaying(song: nil, playbackRate: 0, currentTime: 0)
    }
    
    #if os(iOS)
    private func setupPlayerObservers() {
        playerTimeControlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            DispatchQueue.main.async {
                guard let self = self else { return }
                if self.status == .playing && !self.isSeeking && player.timeControlStatus == .paused {
                    // Ignore EOF transition so repeatOne / skipToNext isn't raced by a spurious .paused state.
                    if let item = player.currentItem,
                       item.duration.isNumeric {
                        let dur = CMTimeGetSeconds(item.duration)
                        let cur = CMTimeGetSeconds(player.currentTime())
                        if dur > 0 && cur >= dur - 0.5 {
                            return
                        }
                    }
                    self.status = .paused
                    NowPlayingManager.shared.updateNowPlaying(
                        song: self.currentSong,
                        playbackRate: 0.0,
                        currentTime: self.currentTime
                    )
                }
            }
        }
    }
    #else
    private func setupPlayerObservers() {}
    #endif
    
    private func teardownPlayer() {
        if let token = timeObserverToken {
            player.removeTimeObserver(token)
            timeObserverToken = nil
        }
        playerTimeControlObservation?.invalidate()
        playerTimeControlObservation = nil
        #if os(iOS)
        NotificationCenter.default.removeObserver(self, name: AVAudioSession.interruptionNotification, object: nil)
        NotificationCenter.default.removeObserver(self, name: AVAudioSession.routeChangeNotification, object: nil)
        NotificationCenter.default.removeObserver(self, name: UIApplication.willEnterForegroundNotification, object: nil)
        #endif
        stop()
    }
    
    #if os(iOS)
    private func configureAudioSession() {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default, options: [])
            try session.setActive(true)
        } catch {
            print("[AudioPlayerEngine] Failed to configure AVAudioSession: \(error)")
        }
    }
    
    private func setupAudioSessionNotifications() {
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAudioSessionInterruption),
            name: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance()
        )
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAudioRouteChange),
            name: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance()
        )
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAppWillEnterForeground),
            name: UIApplication.willEnterForegroundNotification,
            object: nil
        )
    }
    
    @objc private func handleAudioSessionInterruption(_ notification: Notification) {
        guard let userInfo = notification.userInfo,
              let typeValue = userInfo[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: typeValue) else {
            return
        }
        
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            switch type {
            case .began:
                let isCurrentlyPlaying = (self.status == .playing)
                self.wasPlayingBeforeInterruption = isCurrentlyPlaying
                if isCurrentlyPlaying {
                    self.status = .paused
                    NowPlayingManager.shared.updateNowPlaying(
                        song: self.currentSong,
                        playbackRate: 0.0,
                        currentTime: self.currentTime
                    )
                }
            case .ended:
                guard let optionsValue = userInfo[AVAudioSessionInterruptionOptionKey] as? UInt else {
                    self.wasPlayingBeforeInterruption = false
                    return
                }
                let options = AVAudioSession.InterruptionOptions(rawValue: optionsValue)
                if options.contains(.shouldResume) && self.wasPlayingBeforeInterruption {
                    self.wasPlayingBeforeInterruption = false
                    do {
                        try AVAudioSession.sharedInstance().setActive(true)
                        self.play()
                    } catch {
                        print("[AudioPlayerEngine] Failed to reactivate audio session: \(error)")
                    }
                } else {
                    self.wasPlayingBeforeInterruption = false
                }
            @unknown default:
                break
            }
        }
    }
    
    @objc private func handleAudioRouteChange(_ notification: Notification) {
        guard let userInfo = notification.userInfo,
              let reasonValue = userInfo[AVAudioSessionRouteChangeReasonKey] as? UInt,
              let reason = AVAudioSession.RouteChangeReason(rawValue: reasonValue) else {
            return
        }
        
        if reason == .oldDeviceUnavailable {
            DispatchQueue.main.async { [weak self] in
                guard let self = self else { return }
                if self.status == .playing {
                    self.pause()
                }
            }
        }
    }
    
    @objc private func handleAppWillEnterForeground() {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            if self.status == .playing {
                let isActuallyPlaying = (self.player.timeControlStatus == .playing)
                if !isActuallyPlaying && !self.isSeeking {
                    self.status = .paused
                    NowPlayingManager.shared.updateNowPlaying(
                        song: self.currentSong,
                        playbackRate: 0.0,
                        currentTime: self.currentTime
                    )
                }
            }
        }
    }
    #endif
    
    deinit {
        teardownPlayer()
    }
}
