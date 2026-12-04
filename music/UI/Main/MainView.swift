#if os(macOS)
import AppKit
import QuartzCore
import SwiftUI

public struct MainView: View {
    @ObservedObject var nav = NavigationCoordinator.shared
    @State private var showLyrics: Bool = false
    @State private var showQueue: Bool = false
    
    @ObservedObject var storage = StorageManager.shared
    @ObservedObject var themeManager = ThemeManager.shared
    @State private var isRefreshing: Bool = false
    
    public init() {}
    
    private let sidePanelWidth: CGFloat = 260
    
    public var body: some View {
        NavigationSplitView {
            SidebarView(selection: $nav.selectedSidebarItem)
                .navigationSplitViewColumnWidth(min: 180, ideal: 220, max: 300)
                .toolbar {
                    ToolbarItem {
                        Button {
                            refreshServerData()
                        } label: {
                            SmoothRotatingRefreshIcon(isRefreshing: isRefreshing)
                        }
                        .disabled(isRefreshing)
                        .keyboardShortcut("r", modifiers: .command)
                        .help(
                            !NavidromeClient.shared.hasValidCredentials
                                ? "Connect to Navidrome in settings to enable server sync"
                                : (isRefreshing ? "Fetching latest data from server..." : "Refresh library from server (⌘R)")
                        )
                    }
                }
        } detail: {
            HStack(spacing: 0) {
                // Main Content View
                Group {
                    switch nav.selectedSidebarItem {
                    case .songs, .none:
                        SongListView(title: "Tracks", songs: storage.songs)
                            .id("all_songs")
                    case .albums:
                        AlbumGridView()
                            .id("albums")
                    case .artists:
                        ArtistListView()
                            .id("artists")
                    case .settings:
                        SettingsView()
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                
                // Optional Side Lyrics Panel
                if showLyrics {
                    Divider()
                    LyricsView()
                        .frame(width: sidePanelWidth)
                        .background(.ultraThinMaterial)
                        .transition(.move(edge: .trailing))
                }
                
                // Optional Side Queue Panel
                if showQueue {
                    Divider()
                    QueueSideView()
                        .frame(width: sidePanelWidth)
                        .transition(.move(edge: .trailing))
                }
            }
            .safeAreaInset(edge: .bottom) {
                BottomPlayerBar(
                    showLyrics: $showLyrics,
                    showQueue: $showQueue
                )
            }
            .toolbar {
                ToolbarItem {
                    Spacer()
                }
            }
            .searchable(text: $nav.searchText, placement: .toolbar, prompt: "Search songs, artists, or albums")
        }
        .navigationTitle("Music")
        .tint(Color.appleMusicRed)
        .accentColor(Color.appleMusicRed)
        .preferredColorScheme(themeManager.effectiveColorScheme)
        .onChange(of: nav.searchText) { _, newQuery in
            if !newQuery.trimmingCharacters(in: .whitespaces).isEmpty {
                if nav.selectedSidebarItem == .settings {
                    nav.selectedSidebarItem = .songs
                }
            }
        }
        .onChange(of: showLyrics) { _, isShown in
            if isShown { showQueue = false }
        }
        .onChange(of: showQueue) { _, isShown in
            if isShown { showLyrics = false }
        }
        .task {
            // Auto-refresh Navidrome tracks if configured and any tracks are missing dateAdded
            if NavidromeClient.shared.hasValidCredentials &&
                storage.songs.contains(where: { $0.dateAdded == nil }) {
                if let songs = try? await NavidromeClient.shared.getAllSongs(), !songs.isEmpty {
                    await MainActor.run {
                        storage.upsertSongs(songs)
                    }
                }
            }
        }
    }
    
    private func refreshServerData() {
        guard !isRefreshing else { return }
        guard NavidromeClient.shared.hasValidCredentials else {
            nav.selectedSidebarItem = .settings
            return
        }
        
        isRefreshing = true
        Task {
            let startTime = Date()
            do {
                let songs = try await NavidromeClient.shared.getAllSongs()
                let elapsed = Date().timeIntervalSince(startTime)
                if elapsed < 0.8 {
                    try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
                }
                await MainActor.run {
                    storage.upsertSongs(songs)
                    self.isRefreshing = false
                }
            } catch {
                let elapsed = Date().timeIntervalSince(startTime)
                if elapsed < 0.8 {
                    try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
                }
                await MainActor.run {
                    self.isRefreshing = false
                }
            }
        }
    }
}

public struct QueueSideView: View {
    @ObservedObject var queue = PlayQueueManager.shared
    @ObservedObject var cacheManager = SongCacheManager.shared
    @State private var isPlaying: Bool = (AudioPlayerEngine.shared.status == .playing)
    
    public var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Queue (\(queue.queue.count))")
                    .font(.subheadline.bold())
                Spacer()
                Button("Clear") {
                    queue.queue.removeAll()
                    queue.currentIndex = -1
                }
                .buttonStyle(.plain)
                .font(.system(size: 11))
                .foregroundColor(.secondary)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            
            Divider()
            
            List {
                ForEach(Array(queue.queue.enumerated()), id: \.element.id) { index, song in
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 5) {
                                Text(song.title)
                                    .font(.system(size: 12, weight: index == queue.currentIndex ? .bold : .regular))
                                    .foregroundColor(index == queue.currentIndex ? .appleMusicRed : .primary)
                                    .lineLimit(1)
                                
                                if cacheManager.downloadingIds.contains(song.id) {
                                    DownloadProgressRingView(
                                        progress: cacheManager.downloadProgress[song.id],
                                        size: 10,
                                        lineWidth: 1.4,
                                        color: .appleMusicRed
                                    )
                                    .help("Caching audio...")
                                } else if cacheManager.cachedIds.contains(song.id) {
                                    Image(systemName: "arrow.down.circle.fill")
                                        .foregroundColor(index == queue.currentIndex ? .appleMusicRed : .secondary)
                                        .font(.system(size: 9))
                                        .help("Cached locally")
                                }
                                
                                if index == queue.currentIndex {
                                    Image(systemName: isPlaying ? "speaker.wave.2.fill" : "speaker.fill")
                                        .foregroundColor(.appleMusicRed)
                                        .font(.system(size: 10))
                                }
                            }
                            
                            Text(song.artist)
                                .font(.system(size: 10))
                                .foregroundColor(.secondary)
                                .lineLimit(1)
                        }
                        
                        Spacer()
                        
                        Text(song.formattedDuration)
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundColor(.secondary)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        AudioPlayerEngine.shared.loadAndPlay(song: song)
                        queue.currentIndex = index
                    }
                }
                .onDelete { indexSet in
                    queue.remove(atOffsets: indexSet)
                }
                .onMove { indices, newOffset in
                    queue.move(from: indices, to: newOffset)
                }
            }
            .listStyle(.plain)
        }
        .background(.ultraThinMaterial)
        .onReceive(AudioPlayerEngine.shared.$status) { newStatus in
            let playing = (newStatus == .playing)
            if isPlaying != playing {
                isPlaying = playing
            }
        }
    }
}

private struct SmoothRotatingRefreshIcon: NSViewRepresentable {
    let isRefreshing: Bool

    func makeNSView(context: Context) -> RotatingImageContainerView {
        RotatingImageContainerView()
    }

    func updateNSView(_ nsView: RotatingImageContainerView, context: Context) {
        nsView.setRefreshing(isRefreshing)
    }
}

private final class RotatingImageContainerView: NSView {
    private let imageView = NSImageView()
    private var isCurrentlyRefreshing = false
    private var animationGeneration = 0

    override var intrinsicContentSize: NSSize {
        NSSize(width: 20, height: 20)
    }

    override init(frame frameRect: NSRect) {
        super.init(frame: frameRect)
        wantsLayer = true

        imageView.wantsLayer = true
        let config = NSImage.SymbolConfiguration(pointSize: 13, weight: .medium)
        imageView.image = NSImage(
            systemSymbolName: "arrow.triangle.2.circlepath",
            accessibilityDescription: "Refresh"
        )?.withSymbolConfiguration(config)
        imageView.imageScaling = .scaleProportionallyDown
        addSubview(imageView)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layout() {
        super.layout()
        let b = bounds
        imageView.layer?.anchorPoint = CGPoint(x: 0.5, y: 0.5)
        imageView.layer?.position = CGPoint(x: b.midX, y: b.midY)
        imageView.bounds = b
    }

    func setRefreshing(_ refreshing: Bool) {
        guard refreshing != isCurrentlyRefreshing else { return }
        isCurrentlyRefreshing = refreshing
        animationGeneration += 1
        let gen = animationGeneration

        if refreshing {
            imageView.contentTintColor = NSColor(Color.appleMusicRed)
            imageView.layer?.removeAnimation(forKey: "spin")
            imageView.layer?.removeAnimation(forKey: "finishSpin")

            let anim = CABasicAnimation(keyPath: "transform.rotation.z")
            anim.fromValue = 0.0
            anim.toValue = -2.0 * Double.pi
            anim.duration = 0.9
            anim.repeatCount = .infinity
            anim.isRemovedOnCompletion = false
            imageView.layer?.add(anim, forKey: "spin")
        } else {
            let currentAngle = (imageView.layer?.presentation()?.value(forKeyPath: "transform.rotation.z") as? Double) ?? 0.0
            var normalized = currentAngle.truncatingRemainder(dividingBy: 2.0 * Double.pi)
            if normalized > 0 { normalized -= 2.0 * Double.pi }

            if abs(normalized) < 0.05 || abs(normalized + 2.0 * Double.pi) < 0.05 {
                stopImmediately()
                return
            }

            let remainingFraction = (2.0 * Double.pi + normalized) / (2.0 * Double.pi)
            let finishDuration = max(0.06, remainingFraction * 0.9)

            CATransaction.begin()
            CATransaction.setCompletionBlock { [weak self] in
                guard let self = self, self.animationGeneration == gen, !self.isCurrentlyRefreshing else { return }
                self.stopImmediately()
            }
            imageView.layer?.removeAnimation(forKey: "spin")
            let finishAnim = CABasicAnimation(keyPath: "transform.rotation.z")
            finishAnim.fromValue = normalized
            finishAnim.toValue = -2.0 * Double.pi
            finishAnim.duration = finishDuration
            finishAnim.timingFunction = CAMediaTimingFunction(name: .easeOut)
            finishAnim.fillMode = .forwards
            finishAnim.isRemovedOnCompletion = false
            imageView.layer?.add(finishAnim, forKey: "finishSpin")
            CATransaction.commit()
        }
    }

    private func stopImmediately() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        imageView.layer?.removeAnimation(forKey: "spin")
        imageView.layer?.removeAnimation(forKey: "finishSpin")
        imageView.layer?.transform = CATransform3DIdentity
        imageView.contentTintColor = nil
        CATransaction.commit()
    }
}
#endif
