import SwiftUI
#if os(macOS)
import AppKit
#endif

public struct SongListView: View {
    public let title: String
    public let songs: [Song]
    public let allowSorting: Bool
    
    private static let columnStorageKey = "music.songtable.customization.v5"
    private static let sortStorageKey = "music.songtable.sortOrder.v1"
    
    private struct SavedSort: Codable, Equatable {
        let key: String
        let order: SortOrder
    }
    
    private static func encodeSortOrder(_ comparators: [KeyPathComparator<Song>]) -> [SavedSort] {
        return comparators.compactMap { comparator in
            if comparator.keyPath == \Song.title {
                return SavedSort(key: "title", order: comparator.order)
            } else if comparator.keyPath == \Song.artist {
                return SavedSort(key: "artist", order: comparator.order)
            } else if comparator.keyPath == \Song.album {
                return SavedSort(key: "album", order: comparator.order)
            } else if comparator.keyPath == \Song.duration {
                return SavedSort(key: "duration", order: comparator.order)
            } else if comparator.keyPath == \Song.playCount {
                return SavedSort(key: "playCount", order: comparator.order)
            } else if comparator.keyPath == \Song.lastPlayedComparable {
                return SavedSort(key: "lastPlayed", order: comparator.order)
            } else if comparator.keyPath == \Song.dateAddedComparable {
                return SavedSort(key: "dateAdded", order: comparator.order)
            }
            return nil
        }
    }
    
    private static func decodeSortOrder(_ savedList: [SavedSort]) -> [KeyPathComparator<Song>] {
        return savedList.compactMap { item in
            switch item.key {
            case "title":
                return KeyPathComparator(\Song.title, order: item.order)
            case "artist":
                return KeyPathComparator(\Song.artist, order: item.order)
            case "album":
                return KeyPathComparator(\Song.album, order: item.order)
            case "duration":
                return KeyPathComparator(\Song.duration, order: item.order)
            case "playCount":
                return KeyPathComparator(\Song.playCount, order: item.order)
            case "lastPlayed":
                return KeyPathComparator(\Song.lastPlayedComparable, order: item.order)
            case "dateAdded":
                return KeyPathComparator(\Song.dateAddedComparable, order: item.order)
            default:
                return nil
            }
        }
    }
    
    private static func loadSavedSortOrder() -> [KeyPathComparator<Song>]? {
        let storedData = UserDefaults.standard.data(forKey: sortStorageKey)
            ?? UserDefaults.standard.data(forKey: "sylvakru.songtable.sortOrder.v1")
        guard let data = storedData,
              let savedList = try? JSONDecoder().decode([SavedSort].self, from: data) else {
            return nil
        }
        return decodeSortOrder(savedList)
    }
    
    @ObservedObject private var nav = NavigationCoordinator.shared
    @State private var sortOrder: [KeyPathComparator<Song>]
    @State private var selectedSongId: Song.ID?
    @State private var columnCustomization: TableColumnCustomization<Song> = {
        let storedData = UserDefaults.standard.data(forKey: columnStorageKey)
            ?? UserDefaults.standard.data(forKey: "sylvakru.songtable.customization.v5")
        if let data = storedData,
           let decoded = try? JSONDecoder().decode(TableColumnCustomization<Song>.self, from: data) {
            return decoded
        }
        return TableColumnCustomization<Song>()
    }()
    
    // Decoupled playback observation: avoid re-rendering body on high-frequency player ticks!
    @State private var currentPlayingSongId: Song.ID? = AudioPlayerEngine.shared.currentSong?.id
    @State private var isAudioPlaying: Bool = (AudioPlayerEngine.shared.status == .playing)
    
    private let player = AudioPlayerEngine.shared
    private let queue = PlayQueueManager.shared
    @ObservedObject private var storage = StorageManager.shared
    @ObservedObject private var cacheManager = SongCacheManager.shared
    
    @State private var displayedSongs: [Song]
    @State private var songIndexMap: [String: Int] = [:]
    
    private var sourceSongs: [Song] {
        if title == "Tracks" || title == "All Songs" {
            return storage.songs
        }
        return songs
    }
    
    public init(
        title: String = "Tracks",
        songs: [Song],
        allowSorting: Bool = true,
        initialSortOrder: [KeyPathComparator<Song>]? = nil
    ) {
        self.title = title
        self.songs = songs
        self.allowSorting = allowSorting
        let defaultSort: [KeyPathComparator<Song>]
        if let custom = initialSortOrder {
            defaultSort = custom
        } else if allowSorting && (title == "Tracks" || title == "All Songs") {
            if let saved = Self.loadSavedSortOrder(), !saved.isEmpty {
                defaultSort = saved
            } else {
                defaultSort = [KeyPathComparator(\Song.title)]
            }
        } else {
            defaultSort = [] // Preserve natural chronological (Recently Played) order
        }
        self._sortOrder = State(initialValue: defaultSort)
        
        let query = NavigationCoordinator.shared.searchText.trimmingCharacters(in: .whitespaces).lowercased()
        let base: [Song] = query.isEmpty ? songs : songs.filter {
            $0.title.localizedCaseInsensitiveContains(query) ||
            $0.artist.localizedCaseInsensitiveContains(query) ||
            $0.album.localizedCaseInsensitiveContains(query)
        }
        let initialList: [Song]
        if allowSorting && !defaultSort.isEmpty {
            initialList = base.sorted(using: defaultSort)
        } else {
            initialList = base
        }
        self._displayedSongs = State(initialValue: initialList)
        
        var initialMap: [String: Int] = [:]
        initialMap.reserveCapacity(initialList.count)
        for (i, song) in initialList.enumerated() {
            initialMap[song.id] = i + 1
        }
        self._songIndexMap = State(initialValue: initialMap)
        
        // Clean up legacy storage keys
        UserDefaults.standard.removeObject(forKey: "sylvakru.songtable.columns")
        UserDefaults.standard.removeObject(forKey: "sylvakru.songtable.v2.columns")
        UserDefaults.standard.removeObject(forKey: "sylvakru.songtable.customization.v3")
        UserDefaults.standard.removeObject(forKey: "sylvakru.songtable.customization.v4")
        UserDefaults.standard.removeObject(forKey: "sylvakru.songtable.sortOrder.v1")
    }
    
    private func updateDisplayedSongs(reSort: Bool = true) {
        let currentSource = sourceSongs
        let query = nav.searchText.trimmingCharacters(in: .whitespaces)
        
        // In-place metadata update when not re-sorting (e.g. playback lastPlayed/playCount updates)
        if !reSort {
            let dict = Dictionary(currentSource.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            var updated = displayedSongs
            for i in 0..<updated.count {
                if let newSong = dict[updated[i].id] {
                    updated[i] = newSong
                }
            }
            self.displayedSongs = updated
            return
        }
        
        let base: [Song]
        if query.isEmpty {
            base = currentSource
        } else {
            let lowerQuery = query.lowercased()
            base = currentSource.filter {
                $0.title.localizedCaseInsensitiveContains(lowerQuery) ||
                $0.artist.localizedCaseInsensitiveContains(lowerQuery) ||
                $0.album.localizedCaseInsensitiveContains(lowerQuery)
            }
        }
        let result: [Song]
        if allowSorting && !sortOrder.isEmpty {
            result = base.sorted(using: sortOrder)
        } else {
            result = base
        }
        self.displayedSongs = result
        
        var map: [String: Int] = [:]
        map.reserveCapacity(result.count)
        for (i, song) in result.enumerated() {
            map[song.id] = i + 1
        }
        self.songIndexMap = map
    }
    
    public var body: some View {
        VStack(spacing: 0) {
            if displayedSongs.isEmpty {
                VStack(spacing: 12) {
                    Spacer()
                    Image(systemName: "music.note")
                        .font(.system(size: 40))
                        .foregroundColor(.secondary.opacity(0.4))
                    Text(songs.isEmpty ? "Library is empty. Connect to a Subsonic server in Settings, then sync your library." : "No matching tracks found")
                        .font(.subheadline)
                        .foregroundColor(.secondary)
                    Spacer()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                #if os(macOS)
                if allowSorting {
                    sortableTable
                } else {
                    nonSortableTable
                }
                #elseif os(iOS)
                mobileSongList
                #endif
            }
        }
        .onChange(of: columnCustomization) { _, newValue in
            if let data = try? JSONEncoder().encode(newValue) {
                UserDefaults.standard.set(data, forKey: Self.columnStorageKey)
            }
        }
        .onChange(of: nav.searchText) { _, _ in
            updateDisplayedSongs(reSort: true)
        }
        .onChange(of: songs) { oldSongs, newSongs in
            let countUnchanged = (oldSongs.count == newSongs.count)
            updateDisplayedSongs(reSort: !countUnchanged)
        }
        .onChange(of: sortOrder) { _, newSort in
            updateDisplayedSongs(reSort: true)
            if allowSorting && (title == "Tracks" || title == "All Songs") {
                let savedList = Self.encodeSortOrder(newSort)
                if let data = try? JSONEncoder().encode(savedList) {
                    UserDefaults.standard.set(data, forKey: Self.sortStorageKey)
                }
            }
        }
        .onReceive(player.$currentSong) { newSong in
            if currentPlayingSongId != newSong?.id {
                currentPlayingSongId = newSong?.id
            }
        }
        .onReceive(player.$status) { newStatus in
            let playing = (newStatus == .playing)
            if isAudioPlaying != playing {
                isAudioPlaying = playing
            }
        }
        .onReceive(storage.$dataVersion) { _ in
            updateDisplayedSongs(reSort: true)
        }
        .onReceive(storage.$songs) { _ in
            if title == "Tracks" || title == "All Songs" {
                updateDisplayedSongs(reSort: false)
            }
        }
        .onAppear {
            currentPlayingSongId = player.currentSong?.id
            isAudioPlaying = (player.status == .playing)
            if displayedSongs.isEmpty && !sourceSongs.isEmpty {
                updateDisplayedSongs(reSort: true)
            }
        }
        #if os(iOS)
        .toolbar {
            if allowSorting {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Picker("Sort By", selection: Binding(
                            get: { currentSortField },
                            set: { updateSort(field: $0, ascending: isSortAscending) }
                        )) {
                            ForEach(SongListSortField.allCases) { field in
                                Text(field.rawValue).tag(field)
                            }
                        }
                        
                        Picker("Order", selection: Binding(
                            get: { isSortAscending },
                            set: { updateSort(field: currentSortField, ascending: $0) }
                        )) {
                            Text("Ascending").tag(true)
                            Text("Descending").tag(false)
                        }
                    } label: {
                        Image(systemName: "arrow.up.arrow.down.circle")
                            .foregroundColor(.appleMusicRed)
                    }
                }
            }
        }
        #endif
    }
    
    #if os(iOS)
    private enum SongListSortField: String, CaseIterable, Identifiable {
        case title = "Title"
        case artist = "Artist"
        case album = "Album"
        case duration = "Duration"
        case playCount = "Plays"
        case dateAdded = "Date Added"
        case lastPlayed = "Last Played"
        
        var id: String { rawValue }
    }
    
    private var currentSortField: SongListSortField {
        guard let kp = sortOrder.first?.keyPath else { return .title }
        if kp == \Song.title { return .title }
        if kp == \Song.artist { return .artist }
        if kp == \Song.album { return .album }
        if kp == \Song.duration { return .duration }
        if kp == \Song.playCount { return .playCount }
        if kp == \Song.dateAddedComparable { return .dateAdded }
        if kp == \Song.lastPlayedComparable { return .lastPlayed }
        return .title
    }
    
    private var isSortAscending: Bool {
        sortOrder.first?.order == .forward
    }
    
    private func updateSort(field: SongListSortField, ascending: Bool) {
        let order: SortOrder = ascending ? .forward : .reverse
        switch field {
        case .title: self.sortOrder = [KeyPathComparator(\Song.title, order: order)]
        case .artist: self.sortOrder = [KeyPathComparator(\Song.artist, order: order)]
        case .album: self.sortOrder = [KeyPathComparator(\Song.album, order: order)]
        case .duration: self.sortOrder = [KeyPathComparator(\Song.duration, order: order)]
        case .playCount: self.sortOrder = [KeyPathComparator(\Song.playCount, order: order)]
        case .dateAdded: self.sortOrder = [KeyPathComparator(\Song.dateAddedComparable, order: order)]
        case .lastPlayed: self.sortOrder = [KeyPathComparator(\Song.lastPlayedComparable, order: order)]
        }
    }
    
    @ViewBuilder
    private var mobileSongList: some View {
        List {
            ForEach(displayedSongs) { song in
                let isCurrent = currentPlayingSongId == song.id
                let isCached = cacheManager.isSongCached(id: song.id)
                let isPlaying = isCurrent && isAudioPlaying
                
                Button {
                    KeyboardHelper.dismiss()
                    player.playSong(song, in: displayedSongs)
                } label: {
                    HStack(spacing: 14) {
                        // 1. Stable Fixed Cover (50x50)
                        TrackCoverView(song: song, size: 50, cornerRadius: 8)
                        
                        // 2. Stable Title & Artist
                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 6) {
                                Text(song.title)
                                    .font(.system(size: 16, weight: isCurrent ? .semibold : .medium))
                                    .foregroundColor(isCurrent ? .appleMusicRed : .primary)
                                    .lineLimit(1)
                                
                                if isCached {
                                    Image(systemName: "arrow.down.circle.fill")
                                        .font(.system(size: 12))
                                        .foregroundColor(.secondary)
                                } else if cacheManager.downloadingIds.contains(song.id) {
                                    DownloadProgressRingView(
                                        progress: cacheManager.downloadProgress[song.id],
                                        size: 13,
                                        lineWidth: 1.6
                                    )
                                }
                            }
                            
                            HStack(spacing: 6) {
                                Text("\(song.artist) · \(song.album)")
                                    .font(.system(size: 13))
                                    .foregroundColor(.secondary)
                                    .lineLimit(1)
                                
                                if song.playCount > 0 {
                                    Text("· \(song.playCount) plays")
                                        .font(.system(size: 11))
                                        .foregroundColor(.secondary.opacity(0.8))
                                        .fixedSize(horizontal: true, vertical: false)
                                        .layoutPriority(1)
                                }
                            }
                        }
                        
                        Spacer()
                        
                        // 3. Stable Fixed Trailing Area (width 52) - Mutually Exclusive
                        ZStack(alignment: .trailing) {
                            if isCurrent && AudioPlayerEngine.shared.status == .loading {
                                ProgressView()
                                    .progressViewStyle(CircularProgressViewStyle())
                                    .scaleEffect(0.85)
                            } else if isPlaying {
                                Image(systemName: "speaker.wave.2.fill")
                                    .foregroundColor(.appleMusicRed)
                                    .font(.system(size: 14))
                            } else {
                                Text(song.formattedDuration)
                                    .font(.system(size: 13, design: .monospaced))
                                    .foregroundColor(.secondary)
                            }
                        }
                        .frame(width: 52, alignment: .trailing)
                    }
                    .padding(.vertical, 4)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .frame(maxWidth: .infinity, alignment: .leading)
                .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                .transaction { $0.animation = nil }
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    if isCached {
                        Button(role: .destructive) {
                            cacheManager.removeSong(id: song.id)
                        } label: {
                            Label("Remove", systemImage: "trash")
                        }
                    } else {
                        Button {
                            cacheManager.downloadSong(song)
                        } label: {
                            Label("Download", systemImage: "arrow.down.circle")
                        }
                        .tint(.appleMusicRed)
                    }
                }
                .contextMenu {
                    Button {
                        player.playSong(song, in: displayedSongs)
                    } label: {
                        Label("Play", systemImage: "play.fill")
                    }
                    
                    Button {
                        queue.insertNext(song)
                    } label: {
                        Label("Play Next", systemImage: "text.line.first.and.arrowtriangle.forward")
                    }
                    
                    Button {
                        queue.append(song)
                    } label: {
                        Label("Add to Queue", systemImage: "text.badge.plus")
                    }
                    
                    Divider()
                    
                    if isCached {
                        Button(role: .destructive) {
                            cacheManager.removeSong(id: song.id)
                        } label: {
                            Label("Remove from Cache", systemImage: "trash")
                        }
                    } else {
                        Button {
                            cacheManager.startAutoCache(for: song)
                        } label: {
                            Label("Download to Cache", systemImage: "arrow.down.circle")
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .scrollDismissesKeyboard(.immediately)
    }
    #endif
    
    // MARK: - Tables
    
    @ViewBuilder
    private var sortableTable: some View {
        Table(
            displayedSongs,
            selection: $selectedSongId,
            sortOrder: $sortOrder,
            columnCustomization: $columnCustomization
        ) {
            // Column 1: # — fixed, always visible, cannot reorder or hide
            TableColumn("#") { song in
                indexCell(for: song)
            }
            .width(ideal: 45)
            .customizationID("index")
            .disabledCustomizationBehavior([.reorder, .visibility])
            
            // Column 2: Title — fixed, always visible, cannot reorder or hide
            TableColumn("Title", value: \.title) { song in
                titleCell(for: song)
            }
            .width(ideal: 240)
            .customizationID("title")
            .disabledCustomizationBehavior([.reorder, .visibility])
            
            // Column 3: Artist — fixed position, can show/hide
            TableColumn("Artist", value: \.artist) { song in
                artistCell(for: song)
            }
            .width(ideal: 160)
            .customizationID("artist")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 4: Album — fixed position, can show/hide
            TableColumn("Album", value: \.album) { song in
                albumCell(for: song)
            }
            .width(ideal: 160)
            .customizationID("album")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 5: Duration — fixed position, can show/hide
            TableColumn("Duration", value: \.duration) { song in
                durationCell(for: song)
            }
            .width(ideal: 65)
            .customizationID("duration")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 6: Plays — fixed position, can show/hide
            TableColumn("Plays", value: \.playCount) { song in
                playsCell(for: song)
            }
            .width(ideal: 80)
            .customizationID("playCount")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 7: Last Played — fixed position, can show/hide
            TableColumn("Last Played", value: \.lastPlayedComparable) { song in
                lastPlayedCell(for: song)
            }
            .width(ideal: 100)
            .customizationID("lastPlayed")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 8: Date Added — fixed position, can show/hide
            TableColumn("Date Added", value: \.dateAddedComparable) { song in
                dateAddedCell(for: song)
            }
            .width(ideal: 95)
            .customizationID("dateAdded")
            .disabledCustomizationBehavior(.reorder)
        }
        .contextMenu(forSelectionType: Song.ID.self) { items in
            songContextMenu(items: items)
        } primaryAction: { items in
            handlePrimaryAction(items: items)
        }
    }
    
    @ViewBuilder
    private var nonSortableTable: some View {
        Table(
            displayedSongs,
            selection: $selectedSongId,
            columnCustomization: $columnCustomization
        ) {
            // Column 1: # — fixed, always visible, cannot reorder or hide
            TableColumn("#") { song in
                indexCell(for: song)
            }
            .width(ideal: 45)
            .customizationID("index")
            .disabledCustomizationBehavior([.reorder, .visibility])
            
            // Column 2: Title — fixed, always visible, non-sortable
            TableColumn("Title") { song in
                titleCell(for: song)
            }
            .width(ideal: 240)
            .customizationID("title")
            .disabledCustomizationBehavior([.reorder, .visibility])
            
            // Column 3: Artist — fixed position, non-sortable, can show/hide
            TableColumn("Artist") { song in
                artistCell(for: song)
            }
            .width(ideal: 160)
            .customizationID("artist")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 4: Album — fixed position, non-sortable, can show/hide
            TableColumn("Album") { song in
                albumCell(for: song)
            }
            .width(ideal: 160)
            .customizationID("album")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 5: Duration — fixed position, non-sortable, can show/hide
            TableColumn("Duration") { song in
                durationCell(for: song)
            }
            .width(ideal: 65)
            .customizationID("duration")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 6: Plays — fixed position, non-sortable, can show/hide
            TableColumn("Plays") { song in
                playsCell(for: song)
            }
            .width(ideal: 80)
            .customizationID("playCount")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 7: Last Played — fixed position, non-sortable, can show/hide
            TableColumn("Last Played") { song in
                lastPlayedCell(for: song)
            }
            .width(ideal: 100)
            .customizationID("lastPlayed")
            .disabledCustomizationBehavior(.reorder)
            
            // Column 8: Date Added — fixed position, non-sortable, can show/hide
            TableColumn("Date Added") { song in
                dateAddedCell(for: song)
            }
            .width(ideal: 95)
            .customizationID("dateAdded")
            .disabledCustomizationBehavior(.reorder)
        }
        .contextMenu(forSelectionType: Song.ID.self) { items in
            songContextMenu(items: items)
        } primaryAction: { items in
            handlePrimaryAction(items: items)
        }
    }
    
    // MARK: - Cells
    
    @ViewBuilder
    private func indexCell(for song: Song) -> some View {
        if currentPlayingSongId == song.id {
            Image(systemName: isAudioPlaying ? "speaker.wave.2.fill" : "speaker.fill")
                .foregroundColor(.appleMusicRed)
                .font(.system(size: 11))
        } else if let idx = songIndexMap[song.id] {
            Text("\(idx)")
                .foregroundColor(.secondary)
                .font(.system(size: 11, design: .monospaced))
        } else {
            Text("-")
                .foregroundColor(.secondary.opacity(0.5))
                .font(.system(size: 11))
        }
    }
    
    @ViewBuilder
    private func titleCell(for song: Song) -> some View {
        SongTitleCellView(
            song: song,
            isPlaying: currentPlayingSongId == song.id
        )
    }
    
    @ViewBuilder
    private func artistCell(for song: Song) -> some View {
        ClickableTableCell(text: song.artist) {
            NavigationCoordinator.shared.navigateToArtist(named: song.artist)
        }
    }
    
    @ViewBuilder
    private func albumCell(for song: Song) -> some View {
        ClickableTableCell(text: song.album) {
            NavigationCoordinator.shared.navigateToAlbum(title: song.album, artist: song.artist)
        }
    }
    
    @ViewBuilder
    private func durationCell(for song: Song) -> some View {
        Text(song.formattedDuration)
            .font(.system(size: 11, design: .monospaced))
            .foregroundColor(.secondary)
    }
    
    @ViewBuilder
    private func playsCell(for song: Song) -> some View {
        Text(song.playCount > 0 ? "\(song.playCount)" : "-")
            .font(.system(size: 11, design: .monospaced))
            .foregroundColor(.secondary)
    }
    
    private static let lastPlayedRelativeFormatter: RelativeDateTimeFormatter = {
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .short
        return formatter
    }()
    
    @ViewBuilder
    private func lastPlayedCell(for song: Song) -> some View {
        if let date = song.lastPlayed {
            let interval = Date().timeIntervalSince(date)
            if interval >= 0 && interval < 7 * 86400 {
                Text(Self.lastPlayedRelativeFormatter.localizedString(for: date, relativeTo: Date()))
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(.secondary)
            } else {
                Text(Self.dateFormatter.string(from: date))
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(.secondary)
            }
        } else {
            Text("-")
                .foregroundColor(.secondary.opacity(0.5))
                .font(.system(size: 11))
        }
    }
    
    private static let dateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter
    }()
    
    @ViewBuilder
    private func dateAddedCell(for song: Song) -> some View {
        if let date = song.dateAdded {
            Text(Self.dateFormatter.string(from: date))
                .font(.system(size: 11, design: .monospaced))
                .foregroundColor(.secondary)
        } else {
            Text("-")
                .foregroundColor(.secondary.opacity(0.5))
                .font(.system(size: 11))
        }
    }
    
    // MARK: - Actions
    
    @ViewBuilder
    private func songContextMenu(items: Set<Song.ID>) -> some View {
        let selectedSongs = songs.filter { items.contains($0.id) }
        if !selectedSongs.isEmpty {
            if selectedSongs.count == 1, let song = selectedSongs.first {
                Button("Play Now") {
                    player.playSong(song, in: displayedSongs)
                }
                Button("Play Next") {
                    queue.insertNext(song)
                }
                Button("Add to Queue") {
                    queue.append(song)
                }
                Divider()
                if SongCacheManager.shared.isSongCached(id: song.id) {
                    Button("Remove from Cache") {
                        SongCacheManager.shared.removeSong(id: song.id)
                    }
                    #if os(macOS)
                    if let cachedUrl = SongCacheManager.shared.getCachedFileUrl(for: song) {
                        Button("Show Cached File in Finder") {
                            NSWorkspace.shared.selectFile(cachedUrl.path, inFileViewerRootedAtPath: "")
                        }
                    }
                    #endif
                } else {
                    Button("Cache Track") {
                        SongCacheManager.shared.startAutoCache(for: song)
                    }
                }
            } else {
                Button("Play First Selected") {
                    if let first = selectedSongs.first {
                        player.playSong(first, in: displayedSongs)
                    }
                }
                Button("Add All to Queue") {
                    for s in selectedSongs {
                        queue.append(s)
                    }
                }
                if !selectedSongs.isEmpty {
                    Divider()
                    Button("Cache Selected Tracks (\(selectedSongs.count))") {
                        for s in selectedSongs {
                            SongCacheManager.shared.startAutoCache(for: s)
                        }
                    }
                    Button("Remove Selected from Cache") {
                        for s in selectedSongs {
                            SongCacheManager.shared.removeSong(id: s.id)
                        }
                    }
                }
            }
        }
    }
    
    private func handlePrimaryAction(items: Set<Song.ID>) {
        if let firstId = items.first, let song = songs.first(where: { $0.id == firstId }) {
            player.playSong(song, in: displayedSongs)
        }
    }
}

private struct ClickableTableCell: View {
    let text: String
    let action: () -> Void
    @State private var isHovered = false
    
    var body: some View {
        Button(action: action) {
            Text(text)
                .font(.system(size: 12))
                .foregroundColor(isHovered ? .appleMusicRed : .secondary)
                .underline(isHovered)
                .lineLimit(1)
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            isHovered = hovering
        }
    }
}

private struct SongTitleCellView: View {
    let song: Song
    let isPlaying: Bool
    
    @ObservedObject private var cacheManager = SongCacheManager.shared
    
    var body: some View {
        let isCached = cacheManager.cachedIds.contains(song.id)
        let isDownloading = cacheManager.downloadingIds.contains(song.id)
        
        HStack(spacing: 6) {
            Text(song.title)
                .font(.system(size: 12, weight: isPlaying ? .bold : .regular))
                .foregroundColor(.primary)
                .lineLimit(1)
            
            if isDownloading {
                DownloadProgressRingView(
                    progress: cacheManager.downloadProgress[song.id],
                    size: 12,
                    lineWidth: 1.5,
                    color: .appleMusicRed
                )
                .help("Caching audio...")
            } else if isCached {
                Image(systemName: "arrow.down.circle.fill")
                    .font(.system(size: 10))
                    .foregroundColor(.secondary)
                    .help("Cached locally")
            }
        }
    }
}
