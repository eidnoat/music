import Foundation
import Combine

public final class StorageManager: ObservableObject, @unchecked Sendable {
    public static let shared = StorageManager()
    
    private let libraryFileName = "library_cache.json"
    private let historyFileName = "history.json"
    
    private let ioQueue = DispatchQueue(label: "com.music.storage.io", qos: .utility)
    private var pendingSaveWorkItem: DispatchWorkItem?
    
    @Published public var songs: [Song] = []
    @Published public var albums: [Album] = []
    @Published public var artists: [Artist] = []
    @Published public var history: [String] = [] // Song IDs ordered by recent play
    @Published public var dataVersion: UUID = UUID()
    
    private var songsById: [String: Song] = [:]
    
    public let baseDir: URL
    
    private func rebuildSongsById() {
        self.songsById = Dictionary(songs.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
    }
    
    private init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        let dir = appSupport.appendingPathComponent("music", isDirectory: true)
        let oldDir = appSupport.appendingPathComponent("Sylvakru", isDirectory: true)
        if !FileManager.default.fileExists(atPath: dir.path) {
            if FileManager.default.fileExists(atPath: oldDir.path) {
                try? FileManager.default.moveItem(at: oldDir, to: dir)
            } else {
                try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            }
        }
        self.baseDir = dir
        loadAll()
    }
    
    public func loadAll() {
        loadLibrary()
        loadHistory()
    }
    
    // MARK: - Library
    
    private func loadLibrary() {
        let url = baseDir.appendingPathComponent(libraryFileName)
        guard let data = try? Data(contentsOf: url),
              let list = try? JSONDecoder().decode([Song].self, from: data) else {
            return
        }
        self.songs = list
        rebuildSongsById()
        updateDerivedCollections()
    }
    
    public func updateDerivedCollections() {
        rebuildSongsById()
        // Invalidate any in-flight async rebuild so a synchronous rebuild always wins.
        derivedRebuildGeneration += 1
        let (albums, artists) = computeDerivedCollections(from: songs)
        applyDerivedCollections(albums: albums, artists: artists)
    }

    /// Pure, thread-safe computation of the derived album/artist collections.
    /// Runs off the main thread during syncs to avoid blocking the UI.
    private func computeDerivedCollections(from songsSnapshot: [Song]) -> (albums: [Album], artists: [Artist]) {
        var albumDict: [String: [Song]] = [:]
        var artistDict: [String: [Song]] = [:]
        var artistAlbums: [String: Set<String>] = [:]

        for song in songsSnapshot {
            let effectiveAlbumArtist = (song.albumArtist?.isEmpty == false) ? song.albumArtist! : song.artist
            let albumKey = "\(song.album)-\(effectiveAlbumArtist)"
            albumDict[albumKey, default: []].append(song)
            artistDict[song.artist, default: []].append(song)
            artistAlbums[song.artist, default: []].insert(song.album)
        }

        let albums: [Album] = albumDict.map { (key, albumSongs) in
            let first: Song = albumSongs[0]
            let orderedIds: [String] = albumSongs
                .sorted(by: { (a: Song, b: Song) -> Bool in
                    (a.trackNumber ?? 0) < (b.trackNumber ?? 0)
                })
                .map { (song: Song) -> String in song.id }
            return Album(
                id: key,
                title: first.album,
                artist: first.albumArtist ?? first.artist,
                year: first.year,
                coverUrl: first.coverUrl,
                coverId: first.coverId,
                songCount: albumSongs.count,
                songIds: orderedIds
            )
        }
        .sorted(by: { (a: Album, b: Album) -> Bool in
            a.title.localizedStandardCompare(b.title) == .orderedAscending
        })

        let artists: [Artist] = artistDict.map { (name, artistSongs) in
            Artist(
                id: name,
                name: name,
                albumCount: artistAlbums[name]?.count ?? 0,
                songCount: artistSongs.count,
                songIds: artistSongs
                    .sorted(by: { (a: Song, b: Song) -> Bool in
                        a.title.localizedStandardCompare(b.title) == .orderedAscending
                    })
                    .map { (song: Song) -> String in song.id }
            )
        }
        .sorted(by: { (a: Artist, b: Artist) -> Bool in
            a.name.localizedStandardCompare(b.name) == .orderedAscending
        })

        return (albums, artists)
    }

    private func applyDerivedCollections(albums: [Album], artists: [Artist]) {
        self.albums = albums
        self.artists = artists

        if let currentAlbum = NavigationCoordinator.shared.selectedAlbum,
           let updated = self.albums.first(where: { $0.id == currentAlbum.id }),
           updated != currentAlbum {
            NavigationCoordinator.shared.selectedAlbum = updated
        }
        if let currentArtist = NavigationCoordinator.shared.selectedArtist,
           let updated = self.artists.first(where: { $0.id == currentArtist.id }),
           updated != currentArtist {
            NavigationCoordinator.shared.selectedArtist = updated
        }
    }

    private var derivedRebuildGeneration = 0

    /// Rebuilds albums/artists off the main thread and publishes the result back on main,
    /// discarding stale results if a newer rebuild was scheduled in the meantime.
    private func scheduleDerivedCollectionsRebuild() {
        derivedRebuildGeneration += 1
        let generation = derivedRebuildGeneration
        let snapshot = songs
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let fallback: (albums: [Album], artists: [Artist]) = ([], [])
            let result = self?.computeDerivedCollections(from: snapshot) ?? fallback
            DispatchQueue.main.async { [weak self] in
                guard let self, generation == self.derivedRebuildGeneration else { return }
                self.applyDerivedCollections(albums: result.albums, artists: result.artists)
            }
        }
    }

    /// Resolves ids back into the authoritative `[Song]` values, preserving the order of `ids`.
    /// Uses cached O(1) dictionary lookups for high performance on large libraries.
    public func songs(withIds ids: [String]) -> [Song] {
        guard !ids.isEmpty else { return [] }
        return ids.compactMap { songsById[$0] }
    }
    
    public func saveLibrary(immediate: Bool = false) {
        let songsSnapshot = self.songs
        let url = baseDir.appendingPathComponent(libraryFileName)
        
        pendingSaveWorkItem?.cancel()
        if immediate {
            pendingSaveWorkItem = nil
            ioQueue.async {
                if let data = try? JSONEncoder().encode(songsSnapshot) {
                    try? data.write(to: url, options: .atomic)
                }
            }
            return
        }
        let workItem = DispatchWorkItem {
            if let data = try? JSONEncoder().encode(songsSnapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
        pendingSaveWorkItem = workItem
        ioQueue.asyncAfter(deadline: .now() + 1.0, execute: workItem)
    }
    
    public func flushPendingSaves() {
        pendingSaveWorkItem?.cancel()
        pendingSaveWorkItem = nil
        let songsSnapshot = self.songs
        let url = baseDir.appendingPathComponent(libraryFileName)
        ioQueue.sync {
            if let data = try? JSONEncoder().encode(songsSnapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
    }
    
    public func upsertSongs(_ newSongs: [Song]) {
        assert(Thread.isMainThread, "StorageManager must be mutated on the main thread")
        var dict: [String: Song] = Dictionary(minimumCapacity: songs.count + newSongs.count)
        for song in songs {
            dict[song.id] = song
        }
        for song in newSongs {
            if let existing = dict[song.id] {
                var merged = song
                if let existingLast = existing.lastPlayed, let newLast = song.lastPlayed {
                    merged.lastPlayed = max(existingLast, newLast)
                } else {
                    merged.lastPlayed = song.lastPlayed ?? existing.lastPlayed
                }
                merged.playCount = max(existing.playCount, song.playCount)
                if merged.lyrics == nil {
                    merged.lyrics = existing.lyrics
                }
                dict[song.id] = merged
            } else {
                dict[song.id] = song
            }
        }
        self.songs = Array(dict.values).sorted(by: { $0.title.localizedStandardCompare($1.title) == .orderedAscending })
        rebuildSongsById()
        self.dataVersion = UUID()
        scheduleDerivedCollectionsRebuild()
        saveLibrary()
    }
    
    public func removeSongs(where predicate: (Song) -> Bool) {
        assert(Thread.isMainThread, "StorageManager must be mutated on the main thread")
        songs.removeAll(where: predicate)
        rebuildSongsById()
        self.dataVersion = UUID()
        updateDerivedCollections()
        saveLibrary()
    }
    
    // MARK: - History & Play Count
    
    private func loadHistory() {
        let url = baseDir.appendingPathComponent(historyFileName)
        if let data = try? Data(contentsOf: url),
           let list = try? JSONDecoder().decode([String].self, from: data) {
            self.history = list
        } else {
            let sorted = songs
                .filter { $0.lastPlayed != nil }
                .sorted { ($0.lastPlayed ?? .distantPast) > ($1.lastPlayed ?? .distantPast) }
                .map { $0.id }
            if !sorted.isEmpty {
                self.history = sorted
            }
        }
    }
    
    public func recordPlayStart(song: Song) {
        assert(Thread.isMainThread, "StorageManager must be mutated on the main thread")
        history.removeAll(where: { $0 == song.id })
        history.insert(song.id, at: 0)
        if history.count > 500 {
            history.removeLast()
        }

        // Only bump lastPlayed for tracks that are already in the library;
        // playing an unknown track must not inject it into the user's library.
        if let idx = songs.firstIndex(where: { $0.id == song.id }) {
            songs[idx].lastPlayed = Date()
            songsById[song.id] = songs[idx]
        }
        
        let historySnapshot = self.history
        let url = baseDir.appendingPathComponent(historyFileName)
        ioQueue.async {
            if let data = try? JSONEncoder().encode(historySnapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
        saveLibrary()
    }
    
    public func incrementPlayCount(songId: String) {
        assert(Thread.isMainThread, "StorageManager must be mutated on the main thread")
        if let idx = songs.firstIndex(where: { $0.id == songId || ($0.remoteId != nil && $0.remoteId == songId) }) {
            songs[idx].playCount += 1
            songs[idx].lastPlayed = Date()
            let updated = songs[idx]
            songsById[updated.id] = updated
            self.dataVersion = UUID()
            
            if AudioPlayerEngine.shared.currentSong?.id == updated.id {
                AudioPlayerEngine.shared.currentSong = updated
            }
            if let qIdx = PlayQueueManager.shared.queue.firstIndex(where: { $0.id == updated.id }) {
                PlayQueueManager.shared.queue[qIdx] = updated
            }
            
            saveLibrary(immediate: true)
        }
    }
    
    public func recordPlay(song: Song) {
        recordPlayStart(song: song)
    }
}
