package com.afalphy.music.ui.adaptive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afalphy.music.MusicApplication
import com.afalphy.music.data.api.NavidromeArtist
import com.afalphy.music.model.Album
import com.afalphy.music.model.Artist
import com.afalphy.music.model.Song
import com.afalphy.music.model.SongSortOption
import com.afalphy.music.ui.components.ArtistDetailHeader
import com.afalphy.music.ui.components.MiniPlayerBar
import com.afalphy.music.ui.library.AlbumGridView
import com.afalphy.music.ui.library.ArtistListView
import com.afalphy.music.ui.library.SongListView
import com.afalphy.music.ui.player.NowPlayingSheet
import com.afalphy.music.ui.search.SearchView
import com.afalphy.music.ui.settings.SettingsView
import com.afalphy.music.ui.theme.AppleMusicRed
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneMainView(
    modifier: Modifier = Modifier
) {
    val app = MusicApplication.instance
    val player = app.playerController
    val database = app.database

    val songsFromDb by database.songDao().getAllSongs().collectAsState(initial = emptyList())
    val allSongs = remember(songsFromDb) { songsFromDb.map { it.toSong() } }

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Library, 1: Search, 2: Settings
    var librarySegment by remember { mutableIntStateOf(0) } // 0: Songs, 1: Albums, 2: Artists

    var selectedAlbum by remember { mutableStateOf<Album?>(null) }
    var selectedArtist by remember { mutableStateOf<Artist?>(null) }

    val scope = rememberCoroutineScope()
    val songSortOption by app.preferences.songSortOptionEnum.collectAsState(initial = SongSortOption.TITLE)
    val sortAscending by app.preferences.songSortAsc.collectAsState(initial = true)
    var showSortMenu by remember { mutableStateOf(false) }

    var isShowingNowPlaying by remember { mutableStateOf(false) }

    var serverArtists by remember { mutableStateOf<Map<String, NavidromeArtist>>(emptyMap()) }

    LaunchedEffect(Unit) {
        if (app.navidromeClient.config.hasValidCredentials) {
            val result = app.navidromeClient.getArtists()
            if (result.isSuccess) {
                serverArtists = result.getOrThrow().associateBy { it.name.lowercase() }
            }
        }
    }

    // Derived Albums & Artists
    val albums = remember(allSongs) {
        allSongs.groupBy { it.album to it.artist }.map { (key, songList) ->
            Album(
                name = key.first,
                artist = key.second,
                songCount = songList.size,
                duration = songList.sumOf { it.duration },
                coverArtId = songList.firstOrNull { it.coverArt != null }?.coverArt,
                year = songList.mapNotNull { it.year }.firstOrNull()
            )
        }.sortedBy { it.name.lowercase() }
    }

    val artists = remember(allSongs, serverArtists) {
        allSongs.groupBy { it.artist }.map { (artistName, songList) ->
            val albumCount = songList.map { it.album }.distinct().size
            val sArtist = serverArtists[artistName.lowercase()]
            val artistId = sArtist?.id ?: songList.firstOrNull { !it.artistId.isNullOrEmpty() }?.artistId
            val coverArtId = sArtist?.coverArt ?: artistId
            val artistImageUrl = sArtist?.artistImageUrl
            val fallbackCover = songList.firstOrNull { !it.coverArt.isNullOrEmpty() }?.coverArt

            Artist(
                id = artistId,
                name = artistName,
                albumCount = if (sArtist != null && sArtist.albumCount > 0) sArtist.albumCount else albumCount,
                songCount = songList.size,
                coverArtId = coverArtId,
                artistImageUrl = artistImageUrl,
                fallbackCoverArtId = fallbackCover
            )
        }.sortedBy { it.name.lowercase() }
    }

    // Sorted Songs
    val sortedSongs = remember(allSongs, songSortOption, sortAscending) {
        val comparator = when (songSortOption) {
            SongSortOption.TITLE -> compareBy<Song> { it.title.lowercase() }
            SongSortOption.ARTIST -> compareBy<Song> { it.artist.lowercase() }
            SongSortOption.ALBUM -> compareBy<Song> { it.album.lowercase() }
            SongSortOption.DATE_ADDED -> compareBy<Song> { it.dateAdded ?: 0L }
            SongSortOption.DURATION -> compareBy<Song> { it.duration }
            SongSortOption.PLAY_COUNT -> compareBy<Song> { it.playCount }
        }
        if (sortAscending) allSongs.sortedWith(comparator) else allSongs.sortedWith(comparator).reversed()
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                if (selectedTab == 0) {
                    TopAppBar(
                        title = {
                            if (selectedAlbum != null) {
                                Text(selectedAlbum!!.name, maxLines = 1)
                            } else if (selectedArtist != null) {
                                Text(selectedArtist!!.name, maxLines = 1)
                            } else {
                                Text("Library", fontWeight = FontWeight.Bold)
                            }
                        },
                        navigationIcon = {
                            if (selectedAlbum != null || selectedArtist != null) {
                                IconButton(onClick = {
                                    selectedAlbum = null
                                    selectedArtist = null
                                }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back"
                                    )
                                }
                            }
                        },
                        actions = {
                            if (selectedAlbum == null && selectedArtist == null && librarySegment == 0) {
                                Box(modifier = Modifier.padding(end = 8.dp)) {
                                    Surface(
                                        onClick = { showSortMenu = true },
                                        shape = RoundedCornerShape(16.dp),
                                        color = AppleMusicRed.copy(alpha = 0.1f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Sort,
                                                contentDescription = "Sort",
                                                tint = AppleMusicRed,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = songSortOption.title,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = AppleMusicRed
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Icon(
                                                imageVector = if (sortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                                contentDescription = null,
                                                tint = AppleMusicRed,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false }
                                    ) {
                                        Text(
                                            text = "Sort By",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                        SongSortOption.entries.forEach { option ->
                                            val isSelected = option == songSortOption
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = option.title,
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = if (isSelected) AppleMusicRed else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                trailingIcon = if (isSelected) {
                                                    {
                                                        Icon(
                                                            imageVector = Icons.Default.Check,
                                                            contentDescription = "Selected",
                                                            tint = AppleMusicRed,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                } else null,
                                                onClick = {
                                                    if (option != songSortOption) {
                                                        val newAscending = if (option == SongSortOption.DATE_ADDED || option == SongSortOption.PLAY_COUNT) {
                                                            false
                                                        } else if (songSortOption == SongSortOption.DATE_ADDED || songSortOption == SongSortOption.PLAY_COUNT) {
                                                            true
                                                        } else {
                                                            sortAscending
                                                        }
                                                        scope.launch {
                                                            app.preferences.setSongSort(option, newAscending)
                                                        }
                                                    }
                                                    showSortMenu = false
                                                }
                                            )
                                        }

                                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                                        Text(
                                            text = "Order",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "Ascending",
                                                    fontWeight = if (sortAscending) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (sortAscending) AppleMusicRed else MaterialTheme.colorScheme.onSurface
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.ArrowUpward,
                                                    contentDescription = null,
                                                    tint = if (sortAscending) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            trailingIcon = if (sortAscending) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Selected",
                                                        tint = AppleMusicRed,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                if (!sortAscending) {
                                                    scope.launch {
                                                        app.preferences.setSongSort(songSortOption, true)
                                                    }
                                                }
                                                showSortMenu = false
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "Descending",
                                                    fontWeight = if (!sortAscending) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (!sortAscending) AppleMusicRed else MaterialTheme.colorScheme.onSurface
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.ArrowDownward,
                                                    contentDescription = null,
                                                    tint = if (!sortAscending) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            trailingIcon = if (!sortAscending) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Selected",
                                                        tint = AppleMusicRed,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                if (sortAscending) {
                                                    scope.launch {
                                                        app.preferences.setSongSort(songSortOption, false)
                                                    }
                                                }
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                } else if (selectedTab == 1) {
                    TopAppBar(
                        title = { Text("Search", fontWeight = FontWeight.Bold) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                    )
                } else {
                    TopAppBar(
                        title = { Text("Settings", fontWeight = FontWeight.Bold) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                    )
                }
            },
            bottomBar = {
                Column {
                    // Docked MiniPlayer directly above navigation bar
                    MiniPlayerBar(
                        onClick = { isShowingNowPlaying = true },
                        modifier = Modifier.fillMaxWidth()
                    )

                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 8.dp
                    ) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = {
                                selectedTab = 0
                                selectedAlbum = null
                                selectedArtist = null
                            },
                            icon = { Icon(Icons.Default.MusicNote, contentDescription = "Library") },
                            label = { Text("Library") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AppleMusicRed,
                                selectedTextColor = AppleMusicRed,
                                indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                            )
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                            label = { Text("Search") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AppleMusicRed,
                                selectedTextColor = AppleMusicRed,
                                indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                            )
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                            label = { Text("Settings") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AppleMusicRed,
                                selectedTextColor = AppleMusicRed,
                                indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> {
                        // Library Tab
                        if (selectedAlbum != null) {
                            val albumSongs = allSongs.filter { it.album == selectedAlbum!!.name && it.artist == selectedAlbum!!.artist }
                            SongListView(
                                songs = albumSongs,
                                onSongClick = { song -> player.playSong(song, albumSongs) }
                            )
                        } else if (selectedArtist != null) {
                            val artistSongs = allSongs.filter { it.artist == selectedArtist!!.name }
                            Column(modifier = Modifier.fillMaxSize()) {
                                ArtistDetailHeader(
                                    artist = selectedArtist!!,
                                    songCount = artistSongs.size,
                                    onPlayAll = {
                                        if (artistSongs.isNotEmpty()) {
                                            player.playSong(artistSongs.first(), artistSongs)
                                        }
                                    }
                                )
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                )
                                SongListView(
                                    songs = artistSongs,
                                    onSongClick = { song -> player.playSong(song, artistSongs) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(3.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        listOf("Tracks", "Albums", "Artists").forEachIndexed { index, title ->
                                            val isSelected = librarySegment == index
                                            Surface(
                                                onClick = { librarySegment = index },
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                                shadowElevation = if (isSelected) 2.dp else 0.dp,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(32.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = title,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                when (librarySegment) {
                                    0 -> SongListView(
                                        songs = sortedSongs,
                                        onSongClick = { song -> player.playSong(song, sortedSongs) }
                                    )
                                    1 -> AlbumGridView(
                                        albums = albums,
                                        onAlbumClick = { album -> selectedAlbum = album }
                                    )
                                    2 -> ArtistListView(
                                        artists = artists,
                                        onArtistClick = { artist -> selectedArtist = artist }
                                    )
                                }
                            }
                        }
                    }
                    1 -> {
                        // Search Tab
                        SearchView(
                            allSongs = allSongs,
                            onSongClick = { song -> player.playSong(song, allSongs) }
                        )
                    }
                    2 -> {
                        // Settings Tab
                        SettingsView()
                    }
                }
            }
        }

        // Full Screen Now Playing Sheet Overlay
        AnimatedVisibility(
            visible = isShowingNowPlaying,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            NowPlayingSheet(
                onDismiss = { isShowingNowPlaying = false }
            )
        }
    }
}
