import XCTest
import AVFoundation
import CoreMedia
@testable import music

final class AudioTranscoderTests: XCTestCase {
    func testNormalizedExtension() {
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: "flac", contentType: "audio/x-flac"),
            "flac"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/mpeg"),
            "mp3"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: "mpeg", contentType: "audio/mpeg"),
            "mp3"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/x-flac"),
            "flac"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/mp4"),
            "m4a"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: "m4a", contentType: "audio/mp4"),
            "m4a"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/x-m4a"),
            "m4a"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/x-wav"),
            "wav"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: ".MP3 ", contentType: nil),
            "mp3"
        )
        XCTAssertEqual(
            AudioTranscoder.normalizedExtension(suffix: nil, contentType: "audio/mpeg; charset=utf-8"),
            "mp3"
        )
    }

    func testFLACMagicDetectionAndBitDepthParsing() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("AudioTranscoderTests_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let flac16Url = tempDir.appendingPathComponent("sample16.flac")
        let flac16Data = makeVerbatimFLACData(
            sampleRate: 44100,
            channels: 2,
            bitsPerSample: 16,
            frameCount: 2
        ) { _, _ in 0 }
        try flac16Data.write(to: flac16Url)
        XCTAssertTrue(AudioTranscoder.isFLACFile(at: flac16Url))
        XCTAssertEqual(AudioTranscoder.parseFLACBitDepth(at: flac16Url), 16)
        XCTAssertEqual(AudioTranscoder.alacBitDepth(for: 16), 16)

        let flac24Url = tempDir.appendingPathComponent("sample24.flac")
        let flac24Data = makeVerbatimFLACData(
            sampleRate: 48000,
            channels: 2,
            bitsPerSample: 24,
            frameCount: 2
        ) { _, _ in 0 }
        try flac24Data.write(to: flac24Url)
        XCTAssertTrue(AudioTranscoder.isFLACFile(at: flac24Url))
        XCTAssertEqual(AudioTranscoder.parseFLACBitDepth(at: flac24Url), 24)
        XCTAssertEqual(AudioTranscoder.alacBitDepth(for: 24), 24)

        // ID3v2-tagged FLAC stream (common in older releases)
        let id3FlacUrl = tempDir.appendingPathComponent("tagged.flac")
        var id3Data = Data([
            0x49, 0x44, 0x33, // "ID3"
            0x03, 0x00,       // v2.3
            0x00,             // flags
            0x00, 0x00, 0x01, 0x00 // syncsafe size = 128 bytes
        ])
        id3Data.append(Data(repeating: 0, count: 128))
        id3Data.append(flac16Data)
        try id3Data.write(to: id3FlacUrl)
        XCTAssertTrue(AudioTranscoder.isFLACFile(at: id3FlacUrl))
        XCTAssertEqual(AudioTranscoder.parseFLACBitDepth(at: id3FlacUrl), 16)

        // MP4 / M4A container header (`ftyp` at offset 4) must not be detected as FLAC even with `.flac` extension
        let fakeM4aUrl = tempDir.appendingPathComponent("not_really.flac")
        let mp4Header = Data([0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x4D, 0x34, 0x41, 0x20])
        try mp4Header.write(to: fakeM4aUrl)
        XCTAssertFalse(AudioTranscoder.isFLACFile(at: fakeM4aUrl))
    }

    func testConvertFLACToALAC16BitAndSeekAccuracy() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("AudioTranscoderSeek16_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let sampleRate = 44100
        let blockSize = 4096
        let framesCount = 33 // 135,168 samples (~3.065s) with NO SEEKTABLE
        let flacUrl = tempDir.appendingPathComponent("seek_test.flac")
        let m4aUrl = tempDir.appendingPathComponent("seek_test.m4a")

        let flacData = makeVerbatimFLACData(
            sampleRate: sampleRate,
            channels: 2,
            bitsPerSample: 16,
            blockSize: blockSize,
            frameCount: framesCount
        ) { sampleIndex, _ in
            let t = Double(sampleIndex) / Double(sampleRate)
            let freq: Double
            if t < 1.0 {
                freq = 440.0
            } else if t < 2.0 {
                freq = 880.0
            } else {
                freq = 1320.0
            }
            return Int32((sin(2.0 * .pi * freq * t) * 16000.0).rounded())
        }
        try flacData.write(to: flacUrl)

        try AudioTranscoder.convertFLACToALAC(inputURL: flacUrl, outputURL: m4aUrl)
        XCTAssertTrue(FileManager.default.fileExists(atPath: m4aUrl.path))
        XCTAssertFalse(AudioTranscoder.isFLACFile(at: m4aUrl))

        let originalSamples = try readAllFloatSamples(from: flacUrl)
        let convertedSamples = try readAllFloatSamples(from: m4aUrl)
        XCTAssertEqual(convertedSamples.frames, originalSamples.frames)
        XCTAssertEqual(convertedSamples.sampleRate, 44100.0)
        XCTAssertEqual(convertedSamples.channels, 2)
        XCTAssertEqual(convertedSamples.left.count, originalSamples.left.count)

        var maxDiff: Float = 0
        for i in 0..<originalSamples.left.count {
            maxDiff = max(maxDiff, abs(convertedSamples.left[i] - originalSamples.left[i]))
            maxDiff = max(maxDiff, abs(convertedSamples.right[i] - originalSamples.right[i]))
        }
        XCTAssertLessThan(maxDiff, 1e-3)

        // Verify precise duration and random-access audio frame decode at 2.2s (should be 1320 Hz segment)
        let asset = AVURLAsset(url: m4aUrl, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
        let loadedDuration = try await asset.load(.duration)
        let expectedDuration = Double(framesCount * blockSize) / Double(sampleRate)
        XCTAssertEqual(CMTimeGetSeconds(loadedDuration), expectedDuration, accuracy: 0.05)

        let audioTracks = try await asset.loadTracks(withMediaType: .audio)
        let audioTrack = try XCTUnwrap(audioTracks.first)

        let reader = try AVAssetReader(asset: asset)
        reader.timeRange = CMTimeRange(
            start: CMTime(seconds: 2.2, preferredTimescale: 60000),
            duration: CMTime(seconds: 0.35, preferredTimescale: 60000)
        )
        let outputSettings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false
        ]
        let trackOutput = AVAssetReaderTrackOutput(track: audioTrack, outputSettings: outputSettings)
        reader.add(trackOutput)
        XCTAssertTrue(reader.startReading())

        var segmentSamples: [Double] = []
        while let sampleBuffer = trackOutput.copyNextSampleBuffer(),
              let blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) {
            var lengthAtOffset = 0
            var totalLength = 0
            var dataPtr: UnsafeMutablePointer<Int8>?
            let status = CMBlockBufferGetDataPointer(
                blockBuffer,
                atOffset: 0,
                lengthAtOffsetOut: &lengthAtOffset,
                totalLengthOut: &totalLength,
                dataPointerOut: &dataPtr
            )
            XCTAssertEqual(status, kCMBlockBufferNoErr)
            if let dataPtr {
                let sampleCount = totalLength / MemoryLayout<Int16>.size
                dataPtr.withMemoryRebound(to: Int16.self, capacity: sampleCount) { int16Ptr in
                    // Interleaved stereo -> take left channel (stride 2)
                    var idx = 0
                    while idx < sampleCount {
                        segmentSamples.append(Double(int16Ptr[idx]) / 32768.0)
                        idx += 2
                    }
                }
            }
        }
        XCTAssertGreaterThan(segmentSamples.count, sampleRate / 4)

        let power440 = goertzelPower(samples: segmentSamples, targetFreq: 440.0, sampleRate: Double(sampleRate))
        let power880 = goertzelPower(samples: segmentSamples, targetFreq: 880.0, sampleRate: Double(sampleRate))
        let power1320 = goertzelPower(samples: segmentSamples, targetFreq: 1320.0, sampleRate: Double(sampleRate))
        XCTAssertGreaterThan(power1320, power440 * 50.0)
        XCTAssertGreaterThan(power1320, power880 * 50.0)

        // Verify repeated back-and-forth zero-tolerance seeks on AVPlayer stay accurate
        let item = AVPlayerItem(asset: asset)
        let player = AVPlayer(playerItem: item)
        let readyExpectation = expectation(description: "AVPlayerItem readyToPlay")
        readyExpectation.assertForOverFulfill = false
        var statusObs: NSKeyValueObservation?
        statusObs = item.observe(\.status, options: [.new, .initial]) { observed, _ in
            switch observed.status {
            case .readyToPlay:
                readyExpectation.fulfill()
            case .failed:
                XCTFail("AVPlayerItem failed: \(String(describing: observed.error))")
                readyExpectation.fulfill()
            default:
                break
            }
        }
        await fulfillment(of: [readyExpectation], timeout: 10.0)
        statusObs?.invalidate()

        let jumpTargets: [Double] = [2.4, 0.4, 1.6, 0.2, 2.5]
        for target in jumpTargets {
            let seekExp = expectation(description: "Seek to \(target)")
            seekExp.assertForOverFulfill = false
            let cmTarget = CMTime(seconds: target, preferredTimescale: 60000)
            player.seek(to: cmTarget, toleranceBefore: .zero, toleranceAfter: .zero) { _ in
                seekExp.fulfill()
            }
            await fulfillment(of: [seekExp], timeout: 5.0)
            let landed = CMTimeGetSeconds(player.currentTime())
            XCTAssertEqual(landed, target, accuracy: 0.02, "Seek to \(target) landed at \(landed)")
        }
    }

    func testConvertFLACToALAC24Bit() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("AudioTranscoder24_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let sampleRate = 48000
        let blockSize = 4096
        let framesCount = 12 // 49,152 frames (~1.024s)
        let flacUrl = tempDir.appendingPathComponent("hires24.flac")
        let m4aUrl = tempDir.appendingPathComponent("hires24.m4a")

        let flacData = makeVerbatimFLACData(
            sampleRate: sampleRate,
            channels: 2,
            bitsPerSample: 24,
            blockSize: blockSize,
            frameCount: framesCount
        ) { sampleIndex, channel in
            let t = Double(sampleIndex) / Double(sampleRate)
            let freq = channel == 0 ? 523.25 : 659.25
            let val = sin(2.0 * .pi * freq * t) * 4_000_000.0 + sin(2.0 * .pi * 1500.0 * t) * 4000.0
            return Int32(val.rounded())
        }
        try flacData.write(to: flacUrl)
        XCTAssertEqual(AudioTranscoder.parseFLACBitDepth(at: flacUrl), 24)

        try AudioTranscoder.convertFLACToALAC(inputURL: flacUrl, outputURL: m4aUrl)
        XCTAssertFalse(AudioTranscoder.isFLACFile(at: m4aUrl))

        let originalSamples = try readAllFloatSamples(from: flacUrl)
        let convertedSamples = try readAllFloatSamples(from: m4aUrl)
        XCTAssertEqual(convertedSamples.frames, originalSamples.frames)
        XCTAssertEqual(convertedSamples.sampleRate, 48000.0)
        XCTAssertEqual(convertedSamples.channels, 2)

        var maxDiff: Float = 0
        for i in 0..<originalSamples.left.count {
            maxDiff = max(maxDiff, abs(convertedSamples.left[i] - originalSamples.left[i]))
            maxDiff = max(maxDiff, abs(convertedSamples.right[i] - originalSamples.right[i]))
        }
        XCTAssertLessThan(maxDiff, 1e-4)
    }

    // MARK: - Helpers

    private func readAllFloatSamples(
        from url: URL
    ) throws -> (left: [Float], right: [Float], frames: AVAudioFramePosition, sampleRate: Double, channels: AVAudioChannelCount) {
        let file = try AVAudioFile(forReading: url)
        let format = file.processingFormat
        let totalFrames = file.length
        guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 16384) else {
            throw NSError(domain: "AudioTranscoderTests", code: -1)
        }

        var left: [Float] = []
        var right: [Float] = []
        while file.framePosition < totalFrames {
            let remaining = AVAudioFrameCount(min(16384, totalFrames - file.framePosition))
            buffer.frameLength = 0
            try file.read(into: buffer, frameCount: remaining)
            if buffer.frameLength == 0 { break }
            if let channelData = buffer.floatChannelData {
                let count = Int(buffer.frameLength)
                left.append(contentsOf: UnsafeBufferPointer(start: channelData[0], count: count))
                if format.channelCount > 1 {
                    right.append(contentsOf: UnsafeBufferPointer(start: channelData[1], count: count))
                }
            }
        }
        return (left, right, totalFrames, format.sampleRate, format.channelCount)
    }

    private func goertzelPower(samples: [Double], targetFreq: Double, sampleRate: Double) -> Double {
        let omega = 2.0 * .pi * targetFreq / sampleRate
        let coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for sample in samples {
            let s = sample + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        return sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
    }

    /// Generates an RFC 9639 spec-compliant FLAC file using VERBATIM frames without a SEEKTABLE.
    private func makeVerbatimFLACData(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        blockSize: Int = 4096,
        frameCount: Int,
        sampleGenerator: (_ sampleIndex: Int, _ channel: Int) -> Int32
    ) -> Data {
        precondition(blockSize == 4096, "Helper assumes fixed 4096 blockSize code 0b1100")
        precondition(channels == 2, "Helper assumes stereo channel assignment 0b0001")
        precondition(frameCount <= 127, "Helper uses 1-byte UTF-8 coded frame number")

        let sampleRateCode: UInt8
        switch sampleRate {
        case 44100: sampleRateCode = 0b1001
        case 48000: sampleRateCode = 0b1010
        default: fatalError("Unsupported sample rate in test fixture: \(sampleRate)")
        }

        let sampleSizeCode: UInt8
        switch bitsPerSample {
        case 16: sampleSizeCode = 0b100
        case 24: sampleSizeCode = 0b110
        default: fatalError("Unsupported bit depth in test fixture: \(bitsPerSample)")
        }

        let totalSamples = UInt64(blockSize * frameCount)
        var data = Data([0x66, 0x4C, 0x61, 0x43]) // "fLaC"

        // STREAMINFO metadata block (last metadata block flag = 1, type = 0, length = 34)
        data.append(contentsOf: [0x80, 0x00, 0x00, 0x22])
        appendUInt16BE(UInt16(blockSize), to: &data) // minBlockSize
        appendUInt16BE(UInt16(blockSize), to: &data) // maxBlockSize
        data.append(contentsOf: [0x00, 0x00, 0x00])    // minFrameSize (unknown)
        data.append(contentsOf: [0x00, 0x00, 0x00])    // maxFrameSize (unknown)

        let packedStreamInfo = (UInt64(sampleRate) << 44)
            | (UInt64(channels - 1) << 41)
            | (UInt64(bitsPerSample - 1) << 36)
            | totalSamples
        appendUInt64BE(packedStreamInfo, to: &data)
        data.append(Data(repeating: 0, count: 16)) // MD5 signature unset

        let bytesPerSample = bitsPerSample / 8
        for frameIdx in 0..<frameCount {
            var frameBytes: [UInt8] = [
                0xFF, 0xF8,                              // Sync code + fixed blocksize
                (0b1100 << 4) | sampleRateCode,          // 4096 blocksize + sample rate
                (0b0001 << 4) | (sampleSizeCode << 1),   // Stereo L/R + bit depth + reserved 0
                UInt8(frameIdx)                          // 1-byte coded frame number
            ]
            frameBytes.append(crc8(frameBytes))

            for ch in 0..<channels {
                // Subframe header: zero=0, type=0b000001 (VERBATIM), wastedBits=0 => 0x02
                frameBytes.append(0x02)
                for i in 0..<blockSize {
                    let sample = sampleGenerator(frameIdx * blockSize + i, ch)
                    for byteIdx in stride(from: bytesPerSample - 1, through: 0, by: -1) {
                        frameBytes.append(UInt8((sample >> (byteIdx * 8)) & 0xFF))
                    }
                }
            }

            let footerCRC = crc16(frameBytes)
            frameBytes.append(UInt8((footerCRC >> 8) & 0xFF))
            frameBytes.append(UInt8(footerCRC & 0xFF))
            data.append(contentsOf: frameBytes)
        }

        return data
    }

    private func appendUInt16BE(_ value: UInt16, to data: inout Data) {
        data.append(UInt8((value >> 8) & 0xFF))
        data.append(UInt8(value & 0xFF))
    }

    private func appendUInt64BE(_ value: UInt64, to data: inout Data) {
        for shift in stride(from: 56, through: 0, by: -8) {
            data.append(UInt8((value >> shift) & 0xFF))
        }
    }

    private func crc8(_ bytes: [UInt8]) -> UInt8 {
        var crc: UInt8 = 0
        for b in bytes {
            crc ^= b
            for _ in 0..<8 {
                crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x07) : (crc << 1)
            }
        }
        return crc
    }

    private func crc16(_ bytes: [UInt8]) -> UInt16 {
        var crc: UInt16 = 0
        for b in bytes {
            crc ^= UInt16(b) << 8
            for _ in 0..<8 {
                crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x8005) : (crc << 1)
            }
        }
        return crc
    }
}
