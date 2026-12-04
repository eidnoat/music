import Foundation
import AVFoundation
import AudioToolbox

public enum AudioTranscoder {
    private static let flacMagic: [UInt8] = [0x66, 0x4C, 0x61, 0x43] // "fLaC"
    private static let id3Magic: [UInt8] = [0x49, 0x44, 0x33]        // "ID3"
    private static let ftypMagic: [UInt8] = [0x66, 0x74, 0x79, 0x70] // "ftyp"

    /// Normalizes an audio track extension from Navidrome `suffix` and/or MIME `contentType`
    /// so files are saved with standard container extensions (e.g., `mp3` instead of `mpeg`).
    public static func normalizedExtension(
        suffix: String?,
        contentType: String?,
        fallback: String = "mp3"
    ) -> String {
        if let rawSuffix = suffix {
            let cleaned = normalizeCandidate(rawSuffix, stripMimePrefix: false)
            if !cleaned.isEmpty {
                return cleaned
            }
        }

        if let rawMime = contentType {
            let cleaned = normalizeCandidate(rawMime, stripMimePrefix: true)
            if !cleaned.isEmpty {
                return cleaned
            }
        }

        let cleanedFallback = normalizeCandidate(fallback, stripMimePrefix: false)
        return cleanedFallback.isEmpty ? "mp3" : cleanedFallback
    }

    private static func normalizeCandidate(_ raw: String, stripMimePrefix: Bool) -> String {
        var value = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if stripMimePrefix {
            if let semicolon = value.firstIndex(of: ";") {
                value = String(value[..<semicolon])
            }
            if value.hasPrefix("audio/") {
                value = String(value.dropFirst("audio/".count))
            } else if let slash = value.lastIndex(of: "/") {
                value = String(value[value.index(after: slash)...])
            }
            value = value.trimmingCharacters(in: .whitespacesAndNewlines)
        }

        while value.hasPrefix(".") {
            value.removeFirst()
        }

        switch value {
        case "mpeg", "mp3", "mpeg3":
            return "mp3"
        case "flac", "x-flac":
            return "flac"
        case "mp4", "m4a", "x-m4a", "aac", "aacp":
            return "m4a"
        case "wav", "x-wav", "wave":
            return "wav"
        case "aiff", "x-aiff":
            return "aiff"
        case "ogg", "vorbis":
            return "ogg"
        case "opus":
            return "opus"
        default:
            return String(value.unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) })
        }
    }

    /// Detects whether the file at `url` is a raw FLAC stream (optionally preceded by an ID3v2 tag),
    /// rather than relying solely on its filename extension.
    public static func isFLACFile(at url: URL) -> Bool {
        do {
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            return isFLACStream(in: handle, fileExtension: url.pathExtension)
        } catch {
            return ["flac", "x-flac"].contains(url.pathExtension.lowercased())
        }
    }

    private static func isFLACStream(in handle: FileHandle, fileExtension: String) -> Bool {
        guard let header = try? handle.read(upToCount: 10), !header.isEmpty else {
            return ["flac", "x-flac"].contains(fileExtension.lowercased())
        }
        return findFLACHeaderOffset(startingWith: header, handle: handle) != nil
    }

    private static func findFLACHeaderOffset(in handle: FileHandle) -> UInt64? {
        try? handle.seek(toOffset: 0)
        guard let header = try? handle.read(upToCount: 10), !header.isEmpty else {
            return nil
        }
        return findFLACHeaderOffset(startingWith: header, handle: handle)
    }

    private static func findFLACHeaderOffset(startingWith header: Data, handle: FileHandle) -> UInt64? {
        let bytes = [UInt8](header)
        if bytes.count >= 4 && Array(bytes[0..<4]) == flacMagic {
            return 0
        }
        if bytes.count >= 8 && Array(bytes[4..<8]) == ftypMagic {
            return nil
        }
        if bytes.count >= 10 && Array(bytes[0..<3]) == id3Magic {
            let tagLen = (Int(bytes[6] & 0x7F) << 21)
                | (Int(bytes[7] & 0x7F) << 14)
                | (Int(bytes[8] & 0x7F) << 7)
                | Int(bytes[9] & 0x7F)
            let footerLen = (bytes[5] & 0x10) != 0 ? 10 : 0
            let offset = UInt64(10 + tagLen + footerLen)
            do {
                try handle.seek(toOffset: offset)
                if let tagCheck = try handle.read(upToCount: 4),
                   tagCheck.count == 4,
                   [UInt8](tagCheck) == flacMagic {
                    return offset
                }
            } catch {
                return nil
            }
        }
        return nil
    }

    public static func isLikelyFLAC(_ song: Song) -> Bool {
        song.format?.lowercased().contains("flac") == true
    }

    /// Extracts the bit depth (bits per sample) from a FLAC file's STREAMINFO metadata block.
    public static func parseFLACBitDepth(at url: URL) -> Int? {
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            return nil
        }
        defer { try? handle.close() }

        guard let flacOffset = findFLACHeaderOffset(in: handle) else {
            return nil
        }

        do {
            try handle.seek(toOffset: flacOffset + 4)
            guard let block = try handle.read(upToCount: 38), block.count >= 38 else {
                return nil
            }
            let bytes = [UInt8](block)
            let blockType = bytes[0] & 0x7F
            let blockLength = (Int(bytes[1]) << 16) | (Int(bytes[2]) << 8) | Int(bytes[3])
            guard blockType == 0, blockLength >= 34 else {
                return nil
            }
            // STREAMINFO begins at bytes[4]; bits-per-sample (minus 1) spans bit 0 of offset 12
            // and the upper 4 bits of offset 13.
            let b12 = bytes[4 + 12]
            let b13 = bytes[4 + 13]
            let bitsPerSample = ((Int(b12 & 0x01) << 4) | Int((b13 & 0xF0) >> 4)) + 1
            guard (4...32).contains(bitsPerSample) else {
                return nil
            }
            return bitsPerSample
        } catch {
            return nil
        }
    }

    public static func alacBitDepth(for bitsPerSample: Int) -> Int {
        switch bitsPerSample {
        case ...16:
            return 16
        case 17...20:
            return 20
        case 21...24:
            return 24
        default:
            return 32
        }
    }

    /// Losslessly transcodes a FLAC file into an Apple Lossless (ALAC) `.m4a` container
    /// so `AVPlayer` uses sample-accurate `moov`/`stbl` tables rather than raw FLAC frame estimation.
    public static func convertFLACToALAC(inputURL: URL, outputURL: URL) throws {
        let parentDir = outputURL.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: parentDir, withIntermediateDirectories: true)

        // AVAudioFile infers kAudioFileM4AType from the file extension, so the temp file must end in `.m4a`.
        let tempURL = parentDir.appendingPathComponent(".\(UUID().uuidString)_alac.m4a")
        var succeeded = false
        defer {
            if !succeeded {
                try? FileManager.default.removeItem(at: tempURL)
            }
        }

        try writeALACFile(from: inputURL, to: tempURL)

        try? FileManager.default.removeItem(at: outputURL)
        try FileManager.default.moveItem(at: tempURL, to: outputURL)
        succeeded = true
    }

    private static func writeALACFile(from inputURL: URL, to tempURL: URL) throws {
        let inputFile = try AVAudioFile(forReading: inputURL)
        let fileFormat = inputFile.fileFormat
        let processingFormat = inputFile.processingFormat

        let targetBitDepth = resolvedALACBitDepth(for: inputURL, fileFormat: fileFormat)

        var settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatAppleLossless,
            AVSampleRateKey: fileFormat.sampleRate,
            AVNumberOfChannelsKey: fileFormat.channelCount,
            AVEncoderBitDepthHintKey: targetBitDepth
        ]

        if fileFormat.channelCount > 2, let channelLayout = fileFormat.channelLayout {
            let layoutPtr = channelLayout.layout
            let headerOffset = MemoryLayout<AudioChannelLayout>.offset(of: \.mChannelDescriptions) ?? 12
            let descCount = Int(layoutPtr.pointee.mNumberChannelDescriptions)
            let layoutSize = max(
                MemoryLayout<AudioChannelLayout>.size,
                headerOffset + descCount * MemoryLayout<AudioChannelDescription>.size
            )
            settings[AVChannelLayoutKey] = Data(bytes: layoutPtr, count: layoutSize)
        }

        // Let ARC deallocate `outputFile` on scope return (compatible with iOS 17+, avoiding iOS 18's `.close()`).
        let outputFile = try AVAudioFile(
            forWriting: tempURL,
            settings: settings,
            commonFormat: processingFormat.commonFormat,
            interleaved: processingFormat.isInterleaved
        )

        let chunkSize: AVAudioFrameCount = 32768
        guard let buffer = AVAudioPCMBuffer(pcmFormat: processingFormat, frameCapacity: chunkSize) else {
            throw NSError(
                domain: "AudioTranscoder",
                code: -1,
                userInfo: [NSLocalizedDescriptionKey: "Failed to allocate PCM buffer for ALAC conversion"]
            )
        }

        let totalLength = inputFile.length
        var totalFramesWritten: AVAudioFramePosition = 0

        while true {
            if Task.isCancelled {
                throw CancellationError()
            }
            if totalLength > 0 && inputFile.framePosition >= totalLength {
                break
            }

            let framesToRead: AVAudioFrameCount
            if totalLength > 0 {
                framesToRead = AVAudioFrameCount(min(Int64(chunkSize), totalLength - inputFile.framePosition))
            } else {
                framesToRead = chunkSize
            }
            if framesToRead == 0 {
                break
            }

            buffer.frameLength = 0
            try inputFile.read(into: buffer, frameCount: framesToRead)
            if buffer.frameLength == 0 {
                break
            }

            try outputFile.write(from: buffer)
            totalFramesWritten += AVAudioFramePosition(buffer.frameLength)
        }

        guard totalFramesWritten > 0 else {
            throw NSError(
                domain: "AudioTranscoder",
                code: -2,
                userInfo: [NSLocalizedDescriptionKey: "ALAC conversion produced zero audio frames"]
            )
        }
    }

    private static func resolvedALACBitDepth(for inputURL: URL, fileFormat: AVAudioFormat) -> Int {
        if let parsed = parseFLACBitDepth(at: inputURL) {
            return alacBitDepth(for: parsed)
        }

        let flags = fileFormat.streamDescription.pointee.mFormatFlags
        let flagBitDepth: Int
        switch flags {
        case kAppleLosslessFormatFlag_16BitSourceData:
            flagBitDepth = 16
        case kAppleLosslessFormatFlag_20BitSourceData:
            flagBitDepth = 20
        case kAppleLosslessFormatFlag_24BitSourceData:
            flagBitDepth = 24
        case kAppleLosslessFormatFlag_32BitSourceData:
            flagBitDepth = 32
        default:
            flagBitDepth = 16
        }
        return alacBitDepth(for: flagBitDepth)
    }
}
