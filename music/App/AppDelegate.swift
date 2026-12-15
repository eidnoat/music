#if os(macOS)
import AppKit
import SwiftUI

public final class AppDelegate: NSObject, NSApplicationDelegate {
    public static private(set) var shared: AppDelegate?
    public static let mainWindowID = "main"
    
    private var statusItem: NSStatusItem?
    private var statusPopover: NSPopover?
    private var mainWindowDelegateProxy: MainWindowDelegateProxy?
    @MainActor public var openMainWindowAction: (@MainActor () -> Void)?
    
    @MainActor
    public var mainWindow: NSWindow? {
        NSApplication.shared.windows.first { window in
            !(window is NSPanel)
                && window.level == .normal
                && window.styleMask.contains(.titled)
                && window.canBecomeMain
        }
    }
    
    @MainActor
    public func configureMainWindow(_ window: NSWindow) {
        window.minSize = NSSize(width: 850, height: 550)
        window.animationBehavior = .none
        guard !(window.delegate is MainWindowDelegateProxy) else { return }
        let proxy = MainWindowDelegateProxy(
            originalDelegate: window.delegate,
            shouldHideInsteadOfClose: {
                let status = AudioPlayerEngine.shared.status
                let isPlayingOrLoading = (status == .playing || status == .loading)
                let hasVisibleMiniPlayer = NSApplication.shared.windows.contains {
                    $0 is MiniPlayerPanel && $0.isVisible
                }
                return isPlayingOrLoading && !hasVisibleMiniPlayer
            },
            onHide: {
                NSApp.hide(nil)
            }
        )
        self.mainWindowDelegateProxy = proxy
        window.delegate = proxy
    }
    
    @MainActor
    public func showMainWindow() {
        if NSApp.isHidden {
            NSApp.unhide(nil)
        }
        if let window = mainWindow, window.isMiniaturized {
            window.deminiaturize(nil)
        } else if mainWindow?.isVisible != true {
            if let openMainWindowAction {
                openMainWindowAction()
            } else if let window = mainWindow {
                window.makeKeyAndOrderFront(nil)
            }
        } else {
            mainWindow?.makeKeyAndOrderFront(nil)
        }
        NSApp.activate()
    }
    
    @MainActor
    public func showMiniPlayer() {
        if NSApp.isHidden {
            mainWindow?.orderOut(nil)
            NSApp.unhideWithoutActivation()
        }
        MiniPlayerPanel.shared.makeKeyAndOrderFront(nil)
    }
    
    public func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        // Keep playing in background if a song is currently playing; otherwise quit
        let status = AudioPlayerEngine.shared.status
        return status != .playing && status != .loading
    }
    
    public func applicationWillTerminate(_ notification: Notification) {
        StorageManager.shared.flushPendingSaves()
    }
    
    public func applicationDidFinishLaunching(_ notification: Notification) {
        AppDelegate.shared = self
        
        // Constrain global URLCache to prevent unbounded memory growth from remote artwork
        let memoryCapacity = 10 * 1024 * 1024 // 10 MB RAM
        let diskCapacity = 100 * 1024 * 1024  // 100 MB Disk
        URLCache.shared = URLCache(
            memoryCapacity: memoryCapacity,
            diskCapacity: diskCapacity,
            diskPath: "music_network_cache"
        )
        
        ThemeManager.shared.apply()
        updateStatusItemVisibility()
        Task { @MainActor [weak self] in
            if let window = self?.mainWindow {
                self?.configureMainWindow(window)
            }
        }
    }
    
    public func updateStatusItemVisibility() {
        let show = (UserDefaults.standard.object(forKey: "music.settings.showMenuBarExtra")
            ?? UserDefaults.standard.object(forKey: "sylvakru.settings.showMenuBarExtra")) as? Bool ?? true
        if show {
            if statusItem == nil {
                let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
                if let button = item.button {
                    button.image = NSImage(systemSymbolName: "music.note", accessibilityDescription: "Music")
                    button.target = self
                    button.action = #selector(toggleStatusPopover(_:))
                }
                self.statusItem = item
            }
        } else {
            if let item = statusItem {
                NSStatusBar.system.removeStatusItem(item)
                statusItem = nil
            }
            statusPopover?.close()
        }
    }
    
    @objc private func toggleStatusPopover(_ sender: AnyObject?) {
        guard let button = statusItem?.button else { return }
        if statusPopover == nil {
            let popover = NSPopover()
            popover.contentSize = NSSize(width: 260, height: 160)
            popover.behavior = .transient
            popover.contentViewController = NSHostingController(rootView: MenuBarView())
            self.statusPopover = popover
        }
        if let popover = statusPopover {
            if popover.isShown {
                popover.performClose(sender)
            } else {
                popover.show(relativeTo: button.bounds, of: button, preferredEdge: .minY)
                popover.contentViewController?.view.window?.makeKey()
            }
        }
    }
    
    public func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if NSApp.isHidden {
            NSApp.unhide(nil)
            return false
        }
        let hasVisibleMainWindow = mainWindow?.isVisible == true
        if !flag || !hasVisibleMainWindow {
            if let window = mainWindow, window.isMiniaturized {
                window.deminiaturize(nil)
                return false
            }
            if let openMainWindowAction {
                openMainWindowAction()
                return false
            }
            if let window = mainWindow {
                window.makeKeyAndOrderFront(nil)
                return false
            }
        }
        return true
    }
    
    public func applicationDockMenu(_ sender: NSApplication) -> NSMenu? {
        let menu = NSMenu()
        
        let player = AudioPlayerEngine.shared
        let isPlaying = player.status == .playing
        
        let playPauseItem = NSMenuItem(
            title: isPlaying ? "Pause" : "Play",
            action: #selector(dockTogglePlayPause),
            keyEquivalent: ""
        )
        playPauseItem.target = self
        menu.addItem(playPauseItem)
        
        let nextItem = NSMenuItem(
            title: "Next Track",
            action: #selector(dockNext),
            keyEquivalent: ""
        )
        nextItem.target = self
        menu.addItem(nextItem)
        
        let prevItem = NSMenuItem(
            title: "Previous Track",
            action: #selector(dockPrevious),
            keyEquivalent: ""
        )
        prevItem.target = self
        menu.addItem(prevItem)
        
        menu.addItem(NSMenuItem.separator())
        
        let miniItem = NSMenuItem(
            title: "Open Mini Player",
            action: #selector(dockOpenMiniPlayer),
            keyEquivalent: ""
        )
        miniItem.target = self
        menu.addItem(miniItem)
        
        return menu
    }
    
    @objc private func dockTogglePlayPause() {
        AudioPlayerEngine.shared.togglePlayPause()
    }
    
    @objc private func dockNext() {
        AudioPlayerEngine.shared.skipToNext()
    }
    
    @objc private func dockPrevious() {
        AudioPlayerEngine.shared.skipToPrevious()
    }
    
    @MainActor
    @objc private func dockOpenMiniPlayer() {
        showMiniPlayer()
    }
}

@MainActor
private final class MainWindowDelegateProxy: NSObject, NSWindowDelegate {
    nonisolated(unsafe) weak var originalDelegate: NSWindowDelegate?
    private let shouldHideInsteadOfClose: @MainActor () -> Bool
    private let onHide: @MainActor () -> Void
    
    init(
        originalDelegate: NSWindowDelegate?,
        shouldHideInsteadOfClose: @escaping @MainActor () -> Bool,
        onHide: @escaping @MainActor () -> Void
    ) {
        self.originalDelegate = originalDelegate
        self.shouldHideInsteadOfClose = shouldHideInsteadOfClose
        self.onHide = onHide
        super.init()
    }
    
    nonisolated override func responds(to aSelector: Selector!) -> Bool {
        if aSelector == #selector(NSWindowDelegate.windowShouldClose(_:)) {
            return true
        }
        if super.responds(to: aSelector) {
            return true
        }
        return originalDelegate?.responds(to: aSelector) ?? false
    }
    
    nonisolated override func forwardingTarget(for aSelector: Selector!) -> Any? {
        if aSelector != #selector(NSWindowDelegate.windowShouldClose(_:)),
           let original = originalDelegate,
           original.responds(to: aSelector) {
            return original
        }
        return super.forwardingTarget(for: aSelector)
    }
    
    func windowShouldClose(_ sender: NSWindow) -> Bool {
        if shouldHideInsteadOfClose() {
            onHide()
            return false
        }
        return originalDelegate?.windowShouldClose?(sender) ?? true
    }
}
#endif
