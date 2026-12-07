import XCTest
@testable import music

final class NavigationCoordinatorTests: XCTestCase {
    private func withIsolatedNavigationLibrary(_ body: (NavigationCoordinator, StorageManager, Artist, Artist) throws -> Void) rethrows {
        let storage = StorageManager.shared
        let nav = NavigationCoordinator.shared

        let originalSongs = storage.songs
        let originalSidebarItem = nav.selectedSidebarItem
        let originalSelectedAlbum = nav.selectedAlbum
        let originalSelectedArtist = nav.selectedArtist
        let originalScrollRequest = nav.artistScrollRequest

        defer {
            storage.songs = originalSongs
            storage.updateDerivedCollections()
            nav.selectedSidebarItem = originalSidebarItem
            nav.selectedAlbum = originalSelectedAlbum
            nav.selectedArtist = originalSelectedArtist
            nav.artistScrollRequest = originalScrollRequest
        }

        storage.songs = [
            Song(id: "nav_test_1", title: "Track 1", artist: "Artist Alpha", album: "Album 1"),
            Song(id: "nav_test_2", title: "Track 2", artist: "Artist Beta", album: "Album 2")
        ]
        storage.updateDerivedCollections()

        guard let artistAlpha = storage.artists.first(where: { $0.name == "Artist Alpha" }),
              let artistBeta = storage.artists.first(where: { $0.name == "Artist Beta" }) else {
            XCTFail("Expected derived artists Artist Alpha and Artist Beta to exist")
            return
        }

        try body(nav, storage, artistAlpha, artistBeta)
    }

    func testDirectArtistSelectionDoesNotEmitScrollRequest() {
        withIsolatedNavigationLibrary { nav, _, _, artistBeta in
            nav.selectedSidebarItem = .artists
            nav.selectedArtist = nil
            nav.artistScrollRequest = nil

            nav.selectedArtist = artistBeta

            XCTAssertEqual(nav.selectedArtist?.id, artistBeta.id)
            XCTAssertNil(nav.artistScrollRequest)
        }
    }

    func testNavigateToArtistFromAnotherTabEmitsScrollRequest() {
        withIsolatedNavigationLibrary { nav, _, artistAlpha, _ in
            nav.selectedSidebarItem = .songs
            nav.selectedArtist = nil
            nav.artistScrollRequest = nil

            nav.navigateToArtist(named: "Artist Alpha")

            XCTAssertEqual(nav.selectedSidebarItem, .artists)
            XCTAssertEqual(nav.selectedArtist?.id, artistAlpha.id)
            XCTAssertEqual(nav.artistScrollRequest?.artistId, artistAlpha.id)
        }
    }

    func testNavigateToSameArtistWhileOnArtistsDoesNotEmitScrollRequest() {
        withIsolatedNavigationLibrary { nav, _, artistAlpha, _ in
            nav.selectedSidebarItem = .artists
            nav.selectedArtist = artistAlpha
            nav.artistScrollRequest = nil

            nav.navigateToArtist(named: "artist alpha")

            XCTAssertEqual(nav.selectedSidebarItem, .artists)
            XCTAssertEqual(nav.selectedArtist?.id, artistAlpha.id)
            XCTAssertNil(nav.artistScrollRequest)
        }
    }

    func testNavigateToDifferentArtistWhileOnArtistsEmitsScrollRequest() {
        withIsolatedNavigationLibrary { nav, _, artistAlpha, artistBeta in
            nav.selectedSidebarItem = .artists
            nav.selectedArtist = artistAlpha
            nav.artistScrollRequest = nil

            nav.navigateToArtist(named: "Artist Beta")

            XCTAssertEqual(nav.selectedSidebarItem, .artists)
            XCTAssertEqual(nav.selectedArtist?.id, artistBeta.id)
            XCTAssertEqual(nav.artistScrollRequest?.artistId, artistBeta.id)
        }
    }
}
