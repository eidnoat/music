import Foundation
import SwiftUI
import Combine

public enum NavigationItem: Hashable {
    case songs
    case albums
    case artists
    case settings
}

public struct ArtistScrollRequest: Equatable, Sendable {
    public let id: UUID
    public let artistId: String

    public init(id: UUID = UUID(), artistId: String) {
        self.id = id
        self.artistId = artistId
    }
}

public final class NavigationCoordinator: ObservableObject {
    public static let shared = NavigationCoordinator()
    
    @Published public var selectedSidebarItem: NavigationItem? = .songs
    @Published public var selectedAlbum: Album? = nil
    @Published public var selectedArtist: Artist? = nil
    @Published public var artistScrollRequest: ArtistScrollRequest? = nil
    @Published public var searchText: String = ""
    
    private init() {}
    
    @MainActor
    public func showSettings() {
        #if os(macOS)
        AppDelegate.shared?.showMainWindow()
        #endif
        self.selectedSidebarItem = .settings
    }
    
    public func navigateToArtist(named artistName: String) {
        let trimmed = artistName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        
        let storage = StorageManager.shared
        // 1. Exact case-insensitive match, then substring fallback
        let matchedArtist =
            storage.artists.first(where: { $0.name.localizedCaseInsensitiveCompare(trimmed) == .orderedSame }) ??
            storage.artists.first(where: {
                $0.name.localizedCaseInsensitiveContains(trimmed) || trimmed.localizedCaseInsensitiveContains($0.name)
            })
        
        guard let artist = matchedArtist else { return }
        let shouldScroll = self.selectedSidebarItem != .artists || self.selectedArtist?.id != artist.id
        self.selectedArtist = artist
        self.selectedSidebarItem = .artists
        if shouldScroll {
            self.artistScrollRequest = ArtistScrollRequest(artistId: artist.id)
        }
    }
    
    public func navigateToAlbum(title albumTitle: String, artist: String? = nil) {
        let trimmedTitle = albumTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedTitle.isEmpty else { return }
        
        let storage = StorageManager.shared
        let trimmedArtist = artist?.trimmingCharacters(in: .whitespacesAndNewlines)
        
        // 1. Try match title and artist
        if let trimmedArtist = trimmedArtist, !trimmedArtist.isEmpty {
            let songsById = Dictionary(storage.songs.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            if let album = storage.albums.first(where: {
                $0.title.localizedCaseInsensitiveCompare(trimmedTitle) == .orderedSame &&
                ($0.artist.localizedCaseInsensitiveCompare(trimmedArtist) == .orderedSame ||
                 $0.songIds.contains { songsById[$0]?.artist.localizedCaseInsensitiveCompare(trimmedArtist) == .orderedSame })
            }) {
                self.selectedAlbum = album
                self.selectedSidebarItem = .albums
                return
            }
        }
        
        // 2. Match title only
        if let album = storage.albums.first(where: { $0.title.localizedCaseInsensitiveCompare(trimmedTitle) == .orderedSame }) {
            self.selectedAlbum = album
            self.selectedSidebarItem = .albums
        }
    }
}
