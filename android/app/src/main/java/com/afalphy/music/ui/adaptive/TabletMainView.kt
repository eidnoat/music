package com.afalphy.music.ui.adaptive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Square
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.afalphy.music.MusicApplication
import com.afalphy.music.data.api.NavidromeArtist
import com.afalphy.music.model.Album
import com.afalphy.music.model.Artist
import com.afalphy.music.model.Song
import com.afalphy.music.model.SongSortOption
import com.afalphy.music.ui.components.ArtistDetailHeader
import com.afalphy.music.ui.components.TrackCoverView
import com.afalphy.music.ui.library.AlbumGridView
import com.afalphy.music.ui.library.ArtistListView
import com.afalphy.music.ui.library.SongListView
import com.afalphy.music.ui.player.NowPlayingSheet
import com.afalphy.music.ui.player.SyncedLyricsView
import com.afalphy.music.ui.player.TabletPlayerBar
import com.afalphy.music.ui.settings.SettingsView
import com.afalphy.music.ui.theme.AppleMusicRed
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabletMainView(
    modifier: Modifier = Modifier
) {
    val app = MusicApplication.instance
    val player = app.playerController
    val database = app.database

    val songsFromDb by database.songDao().getAllSongs().collectAsState(initial = emptyList())
    val allSongs = remember(songsFromDb) { songsFromDb.map { it.toSong() } }

    var selectedItem by remember { mutableIntStateOf(0) } // 0: Tracks, 1: Albums, 2: Artists, 3: Settings
    var searchQuery by remember { mutableStateOf("") }

    var selectedAlbum by remember { mutableStateOf<Album?>(null) }
    var selectedArtist by remember { mutableStateOf<Artist?>(null) }

    val scope = rememberCoroutineScope()
    val songSortOption by app.preferences.songSortOptionEnum.collectAsState(initial = SongSortOption.TITLE)
    val sortAscending by app.preferences.songSortAsc.collectAsState(initial = true)
    var showSortMenu by remember { mutableStateOf(false) }

    var isShowingNowPlayingModal by remember { mutableStateOf(false) }

    var serverArtists by remember { mutableStateOf<Map<String, NavidromeArtist>>(emptyMap()) }

    LaunchedEffect(Unit) {
        if (app.navidromeClient.config.hasValidCredentials) {
            val result = app.navidromeClient.getArtists()
            if (result.isSuccess) {
                serverArtists = result.getOrThrow().associateBy { it.name.lowercase() }
            }
        }
    }

    val filteredSongs = remember(allSongs, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) allSongs
        else allSongs.filter {
            it.title.lowercase().contains(q) ||
            it.artist.lowercase().contains(q) ||
            it.album.lowercase().contains(q)
        }
    }

    val sortedSongs = remember(filteredSongs, songSortOption, sortAscending) {
        val comparator = when (songSortOption) {
            SongSortOption.TITLE -> compareBy<Song> { it.title.lowercase() }
            SongSortOption.ARTIST -> compareBy<Song> { it.artist.lowercase() }
            SongSortOption.ALBUM -> compareBy<Song> { it.album.lowercase() }
            SongSortOption.DATE_ADDED -> compareBy<Song> { it.dateAdded ?: 0L }
            SongSortOption.DURATION -> compareBy<Song> { it.duration }
            SongSortOption.PLAY_COUNT -> compareBy<Song> { it.playCount }
        }
        if (sortAscending) filteredSongs.sortedWith(comparator) else filteredSongs.sortedWith(comparator).reversed()
    }

    val albums = remember(filteredSongs) {
        filteredSongs.groupBy { it.album to it.artist }.map { (key, songList) ->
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

    val artists = remember(filteredSongs, serverArtists) {
        filteredSongs.groupBy { it.artist }.map { (artistName, songList) ->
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

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Navigation Rail on Left
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            header = {
                Column(
                    modifier = Modifier.statusBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AppleMusicRed,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 12.dp)
                            .size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = "Logo",
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            },
            modifier = Modifier
                .fillMaxHeight()
                .navigationBarsPadding()
        ) {
            NavigationRailItem(
                selected = selectedItem == 0,
                onClick = {
                    selectedItem = 0
                    selectedAlbum = null
                    selectedArtist = null
                },
                icon = { Icon(Icons.Default.MusicNote, contentDescription = "Tracks") },
                label = { Text("Tracks") },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = AppleMusicRed,
                    selectedTextColor = AppleMusicRed,
                    indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                )
            )

            NavigationRailItem(
                selected = selectedItem == 1,
                onClick = {
                    selectedItem = 1
                    selectedAlbum = null
                    selectedArtist = null
                },
                icon = { Icon(Icons.Default.Square, contentDescription = "Albums") },
                label = { Text("Albums") },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = AppleMusicRed,
                    selectedTextColor = AppleMusicRed,
                    indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                )
            )

            NavigationRailItem(
                selected = selectedItem == 2,
                onClick = {
                    selectedItem = 2
                    selectedAlbum = null
                    selectedArtist = null
                },
                icon = { Icon(Icons.Default.Person, contentDescription = "Artists") },
                label = { Text("Artists") },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = AppleMusicRed,
                    selectedTextColor = AppleMusicRed,
                    indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                )
            )

            Spacer(modifier = Modifier.weight(1f))

            NavigationRailItem(
                selected = selectedItem == 3,
                onClick = { selectedItem = 3 },
                icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                label = { Text("Settings") },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = AppleMusicRed,
                    selectedTextColor = AppleMusicRed,
                    indicatorColor = AppleMusicRed.copy(alpha = 0.12f)
                )
            )
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Center / Main Content + Wide Bottom Player Bar
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Top App Bar with Search
            TopAppBar(
                title = {
                    if (selectedAlbum != null) {
                        Text(selectedAlbum!!.name, fontWeight = FontWeight.Bold)
                    } else if (selectedArtist != null) {
                        Text(selectedArtist!!.name, fontWeight = FontWeight.Bold)
                    } else {
                        val title = when (selectedItem) {
                            0 -> "Tracks"
                            1 -> "Albums"
                            2 -> "Artists"
                            else -> "Settings"
                        }
                        Text(title, fontWeight = FontWeight.Bold)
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
                    if (selectedItem != 3 && selectedAlbum == null && selectedArtist == null) {
                        Box(
                            modifier = Modifier
                                .widthIn(min = 180.dp, max = 240.dp)
                                .height(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp)
                                .padding(end = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "Search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search Library",
                                            fontSize = 13.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                            maxLines = 1
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            fontSize = 13.5.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(AppleMusicRed),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (searchQuery.isNotEmpty()) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = "Clear",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (selectedItem == 0) {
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
                                            fontSize = 13.sp,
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
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )

            // Main Content Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
            ) {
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
                    when (selectedItem) {
                        0 -> SongListView(
                            songs = sortedSongs,
                            onSongClick = { song -> player.playSong(song, sortedSongs) }
                        )
                        1 -> AlbumGridView(
                            albums = albums,
                            onAlbumClick = { album -> selectedAlbum = album },
                            minColumnWidth = 180
                        )
                        2 -> ArtistListView(
                            artists = artists,
                            onArtistClick = { artist -> selectedArtist = artist }
                        )
                        3 -> SettingsView()
                    }
                }
            }

            // Pinned Wide Player Bar
            TabletPlayerBar(
                onExpandNowPlaying = { isShowingNowPlayingModal = true },
                modifier = Modifier.navigationBarsPadding()
            )
        }
    }

    // Large Screen Modal Dialog for Now Playing
    if (isShowingNowPlayingModal) {
        Dialog(
            onDismissRequest = { isShowingNowPlayingModal = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxHeight(0.92f)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .shadow(elevation = 24.dp, shape = RoundedCornerShape(24.dp)),
                color = MaterialTheme.colorScheme.surface
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    NowPlayingSheet(
                        onDismiss = { isShowingNowPlayingModal = false }
                    )
                    IconButton(
                        onClick = { isShowingNowPlayingModal = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
