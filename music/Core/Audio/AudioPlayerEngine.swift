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
    private var isSeeking = false
    private var seekGeneration = 0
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
        self.errorMessage = nil
        
        // Before unloading outgoing song, commit play count if it met completion threshold
        if !self.scrobbledCurrentSong,
           let previousSong = self.currentSong,
           self.duration > 0,
           (self.currentTime > (self.duration / 2.0) || self.currentTime > 240) {
            triggerScrobbleAndPlayCount(for: previousSong)
        }
        
        self.seekGeneration += 1
        self.isSeeking = false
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
            
            // Auto-cache played song in background if enabled
            if SongCacheManager.shared.isEnabled {
                SongCacheManager.shared.startAutoCache(for: song)
            }
        }
        
        guard let url = playUrl else {
            let msg = "Unable to get playback URL"
            self.status = .error(msg)
            self.errorMessage = msg
            return
        }
        
        // Detach old item observers and cleanly flush CoreMedia decoder pipeline
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemDidPlayToEndTime, object: nil)
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemPlaybackStalled, object: nil)
        
        if let oldItem = self.player.currentItem {
            oldItem.asset.cancelLoading()
            self.player.replaceCurrentItem(with: nil)
        }
        
        let playerItem = AVPlayerItem(url: url)
        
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
        
        if isLocalOrCached {
            self.player.play()
            self.status = .playing
            NowPlayingManager.shared.updateNowPlaying(
                song: song,
                playbackRate: 1.0,
                currentTime: 0
            )
        } else {
            self.status = .loading
            NowPlayingManager.shared.updateNowPlaying(
                song: song,
                playbackRate: 0.0,
                currentTime: 0
            )
        }
        
        itemStatusObservation = playerItem.observe(\.status, options: [.new, .initial]) { [weak self] item, _ in
            DispatchQueue.main.async {
                guard let self = self, self.currentSong?.id == song.id else { return }
                switch item.status {
                case .readyToPlay:
                    self.cancelLoadingTimeout()
                    if self.status == .loading {
                        self.player.play()
                        self.status = .playing
                        NowPlayingManager.shared.updateNowPlaying(
                            song: song,
                            playbackRate: 1.0,
                            currentTime: 0
                        )
                    }
                case .failed:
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
        
        if !isLocalOrCached {
            
            timeControlObservation = self.player.observe(\.timeControlStatus, options: [.new, .initial]) { [weak self] player, _ in
                DispatchQueue.main.async {
                    guard let self = self, self.currentSong?.id == song.id else { return }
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
                guard !Task.isCancelled, let self = self else { return }
                guard self.currentSong?.id == song.id, self.status == .loading else { return }
                self.handleLoadingTimeout(song: song)
            }
        }
    }
    
    private func cancelLoadingTimeout() {
        loadingTimeoutTask?.cancel()
        loadingTimeoutTask = nil
    }
    
    private func handleLoadingTimeout(song: Song) {
        cancelLoadingTimeout()
        itemStatusObservation?.invalidate()
        itemStatusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemDidPlayToEndTime, object: nil)
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemPlaybackStalled, object: nil)
        
        self.seekGeneration += 1
        self.isSeeking = false
        player.pause()
        player.replaceCurrentItem(with: nil)
        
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
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemDidPlayToEndTime, object: nil)
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemPlaybackStalled, object: nil)
        
        self.seekGeneration += 1
        self.isSeeking = false
        player.pause()
        player.replaceCurrentItem(with: nil)
        
        SongCacheManager.shared.cancelCaching(songId: song.id)
        
        let msg = "Network error: \(message)"
        self.status = .error(msg)
        self.errorMessage = msg
    }
    
    public func play() {
        if player.currentItem == nil {
            if let first = playQueue.currentSong {
                loadAndPlay(song: first)
            }
            return
        }
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(true)
        #endif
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
        self.seekGeneration += 1
        self.isSeeking = false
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
        guard player.currentItem != nil else { return }
        guard !seconds.isNaN && !seconds.isInfinite && seconds >= 0 else { return }
        let targetSeconds = min(seconds, duration > 0 ? duration : seconds)
        let cmTime = CMTime(seconds: targetSeconds, preferredTimescale: 1000)
        let wasPlaying = (self.status == .playing)
        
        self.seekGeneration += 1
        let currentGeneration = self.seekGeneration
        self.isSeeking = true
        self.currentTime = targetSeconds
        self.updateLyricsActiveIndex()
        
        player.seek(to: cmTime, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self = self, self.seekGeneration == currentGeneration else { return }
                let actualSeconds = CMTimeGetSeconds(self.player.currentTime())
                let resolvedTime: TimeInterval
                if !actualSeconds.isNaN && actualSeconds.isFinite && actualSeconds >= 0 {
                    resolvedTime = actualSeconds
                } else {
                    resolvedTime = targetSeconds
                }
                self.currentTime = resolvedTime
                self.updateLyricsActiveIndex()
                self.isSeeking = false
                if wasPlaying {
                    self.player.play()
                    self.status = .playing
                }
                NowPlayingManager.shared.updateNowPlaying(
                    song: self.currentSong,
                    playbackRate: wasPlaying ? 1.0 : 0.0,
                    currentTime: resolvedTime
                )
            }
        }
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
        // 250ms interval (4 Hz) provides smooth UI progress updates while saving ~80% CPU overhead
        let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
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
            }
            
            if let itemDuration = self.player.currentItem?.duration {
                let durSeconds = CMTimeGetSeconds(itemDuration)
                if !durSeconds.isNaN && durSeconds > 0 && abs(self.duration - durSeconds) > 0.5 {
                    self.duration = durSeconds
                }
            }
            
            // Scrobble & play count trigger (> 50% duration or > 4 minutes)
            if !self.scrobbledCurrentSong && self.duration > 0 {
                if seconds > (self.duration / 2.0) || seconds > 240 {
                    self.triggerScrobbleAndPlayCount()
                }
            }
        }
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
                self.status = .playing
                self.seek(to: 0)
                self.play()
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
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemDidPlayToEndTime, object: nil)
        NotificationCenter.default.removeObserver(self, name: .AVPlayerItemPlaybackStalled, object: nil)
        self.seekGeneration += 1
        self.isSeeking = false
        player.pause()
        player.replaceCurrentItem(with: nil) // Explicitly flush and release CoreMedia audio buffers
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
