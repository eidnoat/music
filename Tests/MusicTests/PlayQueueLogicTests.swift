import XCTest
@testable import music

final class PlayQueueLogicTests: XCTestCase {
    func testQueueNextPreviousNavigation() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        let song3 = Song(id: "3", title: "Song 3", artist: "Artist 3", album: "Album 3")
        
        queueManager.playMode = .sequence
        queueManager.setQueue([song1, song2, song3], startAt: 0)
        
        XCTAssertEqual(queueManager.currentSong?.id, "1")
        
        let next1 = queueManager.nextSong()
        XCTAssertEqual(next1?.id, "2")
        
        let next2 = queueManager.nextSong()
        XCTAssertEqual(next2?.id, "3")
        
        let next3 = queueManager.nextSong() // End of sequence
        XCTAssertNil(next3)
        
        let prev = queueManager.previousSong()
        XCTAssertEqual(prev?.id, "2")
    }
    
    func testQueueInsertNext() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        let song3 = Song(id: "3", title: "Song 3", artist: "Artist 3", album: "Album 3")
        
        queueManager.setQueue([song1, song2], startAt: 0)
        queueManager.insertNext(song3)
        
        XCTAssertEqual(queueManager.queue.count, 3)
        XCTAssertEqual(queueManager.queue[1].id, "3")
    }
    
    func testQueueMoveMaintainsCurrentSongIndex() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        let song3 = Song(id: "3", title: "Song 3", artist: "Artist 3", album: "Album 3")
        
        queueManager.setQueue([song1, song2, song3], startAt: 1)
        XCTAssertEqual(queueManager.currentIndex, 1)
        XCTAssertEqual(queueManager.currentSong?.id, "2")
        
        // Move song 2 from index 1 to index 0
        queueManager.move(from: IndexSet(integer: 1), to: 0)
        XCTAssertEqual(queueManager.queue[0].id, "2")
        XCTAssertEqual(queueManager.currentIndex, 0)
        XCTAssertEqual(queueManager.currentSong?.id, "2")
        
        // Move song 2 from index 0 to index 3 (end)
        queueManager.move(from: IndexSet(integer: 0), to: 3)
        XCTAssertEqual(queueManager.queue[2].id, "2")
        XCTAssertEqual(queueManager.currentIndex, 2)
        XCTAssertEqual(queueManager.currentSong?.id, "2")
    }
    
    func testCycleRepeatModeDoesNotOverwriteQueue() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        let song3 = Song(id: "3", title: "Song 3", artist: "Artist 3", album: "Album 3")
        
        queueManager.playMode = .sequence
        queueManager.setQueue([song1, song2], startAt: 0)
        queueManager.append(song3)
        XCTAssertEqual(queueManager.queue.count, 3)
        
        // Cycle repeat mode: sequence -> repeatAll
        queueManager.cycleRepeatMode()
        XCTAssertEqual(queueManager.playMode, .repeatAll)
        XCTAssertEqual(queueManager.queue.count, 3)
        XCTAssertEqual(queueManager.queue.map { $0.id }, ["1", "2", "3"])
        
        // Cycle repeat mode: repeatAll -> repeatOne
        queueManager.cycleRepeatMode()
        XCTAssertEqual(queueManager.playMode, .repeatOne)
        XCTAssertEqual(queueManager.queue.count, 3)
        XCTAssertEqual(queueManager.queue.map { $0.id }, ["1", "2", "3"])
        
        // Reset to sequence
        queueManager.playMode = .sequence
    }
    
    func testRepeatOneManualNavigation() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        
        queueManager.playMode = .repeatOne
        queueManager.setQueue([song1, song2], startAt: 0)
        XCTAssertEqual(queueManager.currentSong?.id, "1")
        
        // Manually skipping to next should advance to next song in queue
        let next = queueManager.nextSong()
        XCTAssertEqual(next?.id, "2")
        
        // Manually skipping to previous should go back
        let prev = queueManager.previousSong()
        XCTAssertEqual(prev?.id, "1")
        
        queueManager.playMode = .sequence
    }
    
    func testClearQueueResetsCurrentIndex() {
        let queueManager = PlayQueueManager.shared
        let song1 = Song(id: "1", title: "Song 1", artist: "Artist 1", album: "Album 1")
        let song2 = Song(id: "2", title: "Song 2", artist: "Artist 2", album: "Album 2")
        
        queueManager.setQueue([song1, song2], startAt: 0)
        XCTAssertEqual(queueManager.currentIndex, 0)
        XCTAssertEqual(queueManager.queue.count, 2)
        
        queueManager.clear()
        XCTAssertEqual(queueManager.currentIndex, -1)
        XCTAssertTrue(queueManager.queue.isEmpty)
        XCTAssertNil(queueManager.currentSong)
        
        // Appending to an emptied queue should properly activate index 0
        queueManager.append(song1)
        XCTAssertEqual(queueManager.currentIndex, 0)
        XCTAssertEqual(queueManager.currentSong?.id, "1")
        
        queueManager.clear()
    }
}
