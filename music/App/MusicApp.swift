import SwiftUI

#if os(macOS)
import AppKit
#endif

@main
public struct MusicApp: App {
    #if os(macOS)
    @NSApplicationDelegateAdaptor(AppDelegate.self) var appDelegate
    #elseif os(iOS)
    @UIApplicationDelegateAdaptor(IOSAppDelegate.self) var appDelegate
    #endif
    
    @ObservedObject var themeManager = ThemeManager.shared
    
    public init() {}
    
    public var body: some Scene {
        #if os(macOS)
        // Main macOS Application Window
        Window("Music", id: AppDelegate.mainWindowID) {
            MainView()
                .frame(minWidth: 850, minHeight: 550)
                .preferredColorScheme(themeManager.currentTheme.colorScheme)
                .tint(Color.appleMusicRed)
                .accentColor(Color.appleMusicRed)
                .background(
                    OpenWindowBridge(
                        onRegister: { openAction in
                            appDelegate.openMainWindowAction = openAction
                        },
                        onWindow: { window in
                            appDelegate.configureMainWindow(window)
                        }
                    )
                )
        }
        .windowToolbarStyle(.unified(showsTitle: false))
        .defaultSize(width: 1080, height: 700)
        .windowManagerRole(.principal)
        .commands {
            SidebarCommands()
            CommandGroup(replacing: .appSettings) {
                Button("Settings...") {
                    NavigationCoordinator.shared.showSettings()
                }
                .keyboardShortcut(",", modifiers: .command)
            }
            PlaybackCommands()
        }
        #elseif os(iOS)
        // Main iOS / iPadOS Application Scene
        WindowGroup {
            AppRootView()
                .preferredColorScheme(themeManager.currentTheme.colorScheme)
                .tint(Color.appleMusicRed)
                .accentColor(Color.appleMusicRed)
        }
        #endif
    }
}

#if os(macOS)
private struct OpenWindowBridge: View {
    @Environment(\.openWindow) private var openWindow
    let onRegister: (@escaping @MainActor () -> Void) -> Void
    let onWindow: @MainActor (NSWindow) -> Void
    
    var body: some View {
        MainWindowAccessor(onWindow: onWindow)
            .frame(width: 0, height: 0)
            .onAppear {
                let action = openWindow
                onRegister {
                    action(id: AppDelegate.mainWindowID)
                }
            }
    }
}

private struct MainWindowAccessor: NSViewRepresentable {
    let onWindow: @MainActor (NSWindow) -> Void
    
    func makeNSView(context: Context) -> WindowObserverView {
        let view = WindowObserverView()
        view.onWindow = onWindow
        return view
    }
    
    func updateNSView(_ nsView: WindowObserverView, context: Context) {
        nsView.onWindow = onWindow
    }
    
    final class WindowObserverView: NSView {
        var onWindow: (@MainActor (NSWindow) -> Void)?
        
        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            DispatchQueue.main.async { [weak self] in
                guard let self, let window = self.window else { return }
                self.onWindow?(window)
            }
        }
    }
}

public struct PlaybackCommands: Commands {
    @ObservedObject var player = AudioPlayerEngine.shared
    
    public var body: some Commands {
        CommandMenu("Playback") {
            Button(player.status == .playing ? "Pause" : "Play") {
                player.togglePlayPause()
            }
            .keyboardShortcut(.space, modifiers: [])
            
            Button("Next Track") {
                player.skipToNext()
            }
            .keyboardShortcut(.rightArrow, modifiers: .command)
            
            Button("Previous Track") {
                player.skipToPrevious()
            }
            .keyboardShortcut(.leftArrow, modifiers: .command)
            
            Divider()
            
            Button("Volume Up") {
                player.volume = min(player.volume + 0.05, 1.0)
            }
            .keyboardShortcut(.upArrow, modifiers: .command)
            
            Button("Volume Down") {
                player.volume = max(player.volume - 0.05, 0.0)
            }
            .keyboardShortcut(.downArrow, modifiers: .command)
            
            Divider()
            
            Button("Toggle Mini Player") {
                let panel = MiniPlayerPanel.shared
                if panel.isVisible {
                    panel.orderOut(nil)
                } else {
                    AppDelegate.shared?.showMiniPlayer()
                }
            }
            .keyboardShortcut("m", modifiers: [.command, .shift])
        }
    }
}
#endif
