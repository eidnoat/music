#if os(macOS)
import SwiftUI

public struct SidebarView: View {
    @Binding var selection: NavigationItem?
    
    public init(selection: Binding<NavigationItem?>) {
        self._selection = selection
    }
    
    public var body: some View {
        List(selection: $selection) {
            Section("Library") {
                Label("Tracks", systemImage: "music.note.list")
                    .tag(NavigationItem.songs)
                
                Label("Albums", systemImage: "square.stack")
                    .tag(NavigationItem.albums)
                
                Label("Artists", systemImage: "person.2")
                    .tag(NavigationItem.artists)
            }
            
            Section("Preferences") {
                Label("Settings", systemImage: "gearshape")
                    .tag(NavigationItem.settings)
            }
        }
        .listStyle(.sidebar)
        .contentMargins(.top, 6, for: .scrollContent)
    }
}
#endif
