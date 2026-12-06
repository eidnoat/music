import SwiftUI

public struct SongContextMenu: View {
    let song: Song
    let contextSongs: [Song]
    
    @ObservedObject private var cacheManager = SongCacheManager.shared
    
    public init(song: Song, contextSongs: [Song]) {
        self.song = song
        self.contextSongs = contextSongs
    }
    
    public var body: some View {
        Button {
            AudioPlayerEngine.shared.playSong(song, in: contextSongs)
        } label: {
            Label("Play Now", systemImage: "play.fill")
        }
        
        Button {
            PlayQueueManager.shared.insertNext(song)
        } label: {
            Label("Play Next", systemImage: "text.line.first.and.arrowtriangle.forward")
        }
        
        Button {
            PlayQueueManager.shared.append(song)
        } label: {
            Label("Add to Queue", systemImage: "text.badge.plus")
        }
        
        Divider()
        
        if cacheManager.isSongCached(id: song.id) {
            Button(role: .destructive) {
                cacheManager.removeSong(id: song.id)
            } label: {
                Label("Remove from Cache", systemImage: "trash")
            }
        } else {
            Button {
                cacheManager.startAutoCache(for: song)
            } label: {
                Label("Cache Track", systemImage: "arrow.down.circle")
            }
        }
    }
}
