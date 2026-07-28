package dev.jellyfinwear.ui

import android.os.Bundle
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import dev.jellyfinwear.JellyfinWearApp
import dev.jellyfinwear.data.db.DownloadState
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.playback.AudioOutput
import dev.jellyfinwear.ui.browse.AlbumScreen
import dev.jellyfinwear.ui.browse.AlbumsScreen
import dev.jellyfinwear.ui.browse.AllAlbumsScreen
import dev.jellyfinwear.ui.browse.ArtistsScreen
import dev.jellyfinwear.ui.browse.BrowseViewModel
import dev.jellyfinwear.ui.browse.HomeDestination
import dev.jellyfinwear.ui.browse.HomeScreen
import dev.jellyfinwear.ui.browse.SearchScreen
import dev.jellyfinwear.ui.components.CenteredProgress
import dev.jellyfinwear.ui.components.MediaRow
import dev.jellyfinwear.ui.downloads.DownloadQueueScreen
import dev.jellyfinwear.ui.downloads.DownloadQueueViewModel
import dev.jellyfinwear.ui.player.NowPlayingScreen
import dev.jellyfinwear.ui.settings.SettingsScreen
import dev.jellyfinwear.ui.settings.SettingsViewModel
import dev.jellyfinwear.ui.settings.StorageScreen
import dev.jellyfinwear.ui.setup.LoginScreen
import dev.jellyfinwear.ui.setup.ServerScreen
import dev.jellyfinwear.ui.setup.SetupViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent { JellyfinWearAppUi() }
  }

  /**
   * Crown rotation that no focused composable claimed.
   *
   * Scrolling screens consume it inside Compose before it reaches here, so this only sees
   * the rotation on screens that have nothing scrollable — which is exactly where
   * [RotaryEvents] subscribers want it. See that class for why Compose's focus-based
   * rotary modifiers could not be used.
   */
  override fun onGenericMotionEvent(event: MotionEvent): Boolean {
    if (event.action == MotionEvent.ACTION_SCROLL &&
      event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
    ) {
      // Passed on in detents, not pixels: the scroll factor that converts them is a
      // per-device value, and folding it in here would bake this watch's screen density
      // into every sensitivity constant downstream. Negated so positive matches the
      // direction that scrolls a list downwards.
      if (RotaryEvents.dispatch(-event.getAxisValue(MotionEvent.AXIS_SCROLL))) return true
    }
    return super.onGenericMotionEvent(event)
  }
}

@UnstableApi
@Composable
fun JellyfinWearAppUi() {
  MaterialTheme {
    // AppScaffold owns TimeText and the app-level background; ScreenScaffold owns
    // per-screen chrome. Content must be centred — on a round display the top-left
    // corner falls outside the visible circle.
    AppScaffold {
      val appViewModel: AppViewModel = viewModel(factory = AppViewModelFactory)
      val startup by appViewModel.startup.collectAsState()
      val navController = rememberSwipeDismissableNavController()

      when (val state = startup) {
        Startup.Loading -> ScreenScaffold { CenteredProgress() }
        Startup.NeedsSetup -> SetupNavHost(navController)
        is Startup.Ready -> MainNavHost(
          navController = navController,
          appViewModel = appViewModel,
          serverName = state.session.baseUrl,
        )
      }
    }
  }
}

@Composable
private fun SetupNavHost(navController: NavHostController) {
  val setupViewModel: SetupViewModel = viewModel(factory = SetupViewModelFactory)
  val state by setupViewModel.state.collectAsState()

  SwipeDismissableNavHost(navController = navController, startDestination = Nav.SETUP_SERVER) {
    composable(Nav.SETUP_SERVER) {
      ServerScreen(
        state = state,
        onServerInput = setupViewModel::setServerInput,
        onConnect = { setupViewModel.connect { navController.navigate(Nav.SETUP_LOGIN) } },
      )
    }
    composable(Nav.SETUP_LOGIN) {
      // On success the session is persisted, startup re-emits Ready and this whole graph
      // is swapped out, so there is nothing to navigate to here.
      LoginScreen(
        state = state,
        onUsername = setupViewModel::setUsername,
        onPassword = setupViewModel::setPassword,
        onSignIn = setupViewModel::signIn,
      )
    }
  }
}

@UnstableApi
@Composable
private fun MainNavHost(
  navController: NavHostController,
  appViewModel: AppViewModel,
  serverName: String,
) {
  val browseViewModel: BrowseViewModel = viewModel(factory = BrowseViewModelFactory)
  val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModelFactory)
  val playbackState by appViewModel.playbackState.collectAsState()
  val context = LocalContext.current
  val container = (context.applicationContext as JellyfinWearApp).container
  val scope = rememberCoroutineScope()

  LaunchedEffect(Unit) { appViewModel.connectPlayback() }

  val requireHeadphones by settingsViewModel.requireHeadphones.collectAsState()

  /**
   * [HeadphoneGatePlayer] already refuses to start without headphones, but silently — it
   * runs in the service with no way to put anything on screen. Catching it here as well,
   * where an Activity is in the foreground and can legally launch one, is what turns
   * "nothing happened" into the Bluetooth picker.
   */
  fun startPlayback(start: () -> Unit) {
    if (AudioOutput.playbackBlocked(context, requireHeadphones)) {
      AudioOutput.openBluetoothSettings(context)
    } else {
      start()
    }
  }

  fun play(tracks: List<TrackEntity>, index: Int) = startPlayback {
    appViewModel.playback.play(tracks.map { it.id }, index)
    navController.navigate(Nav.NOW_PLAYING)
  }

  SwipeDismissableNavHost(navController = navController, startDestination = Nav.HOME) {

    composable(Nav.HOME) {
      HomeScreen(nowPlayingTitle = playbackState.title) { destination ->
        when (destination) {
          HomeDestination.ALBUM_ARTISTS -> navController.navigate(Nav.artists(Nav.LIBRARY))
          HomeDestination.ALBUMS -> navController.navigate(Nav.albums(Nav.LIBRARY))
          HomeDestination.SEARCH -> navController.navigate(Nav.SEARCH)
          HomeDestination.DOWNLOADS -> navController.navigate(Nav.artists(Nav.DOWNLOADS))
          HomeDestination.QUEUE -> navController.navigate(Nav.DOWNLOAD_QUEUE)
          HomeDestination.NOW_PLAYING -> navController.navigate(Nav.NOW_PLAYING)
          HomeDestination.SETTINGS -> navController.navigate(Nav.SETTINGS)
        }
      }
    }

    composable(Nav.ARTISTS, arguments = listOf(navArgument("scope") { type = NavType.StringType })) { entry ->
      val scope0 = entry.arguments?.getString("scope")
      ArtistsScreen(browseViewModel, Nav.scopeIsDownloads(scope0)) { artist ->
        navController.navigate(Nav.artist(scope0 ?: Nav.LIBRARY, artist.id, artist.name))
      }
    }

    composable(Nav.ALBUMS, arguments = listOf(navArgument("scope") { type = NavType.StringType })) { entry ->
      val scope0 = entry.arguments?.getString("scope")
      AllAlbumsScreen(browseViewModel, Nav.scopeIsDownloads(scope0)) { album ->
        navController.navigate(Nav.album(scope0 ?: Nav.LIBRARY, album.id, album.name))
      }
    }

    composable(
      Nav.ARTIST,
      arguments = listOf(
        navArgument("scope") { type = NavType.StringType },
        navArgument("artistId") { type = NavType.StringType },
        navArgument("artistName") { type = NavType.StringType },
      ),
    ) { entry ->
      val scope0 = entry.arguments?.getString("scope") ?: Nav.LIBRARY
      val artistId = entry.arguments?.getString("artistId").orEmpty()
      val artistName = entry.arguments?.getString("artistName").orEmpty()
      AlbumsScreen(
        viewModel = browseViewModel,
        artistId = artistId,
        artistName = artistName,
        downloadsOnly = Nav.scopeIsDownloads(scope0),
        onAlbum = { album -> navController.navigate(Nav.album(scope0, album.id, album.name)) },
        actions = {
          if (!Nav.scopeIsDownloads(scope0)) {
            MediaRow(
              title = "Download artist",
              subtitle = "Every album",
              showArtwork = false,
              onClick = { scope.launch { container.downloads.downloadArtist(artistId) } },
            )
          }
        },
      )
    }

    composable(
      Nav.ALBUM,
      arguments = listOf(
        navArgument("scope") { type = NavType.StringType },
        navArgument("albumId") { type = NavType.StringType },
        navArgument("albumName") { type = NavType.StringType },
      ),
    ) { entry ->
      val scope0 = entry.arguments?.getString("scope") ?: Nav.LIBRARY
      val albumId = entry.arguments?.getString("albumId").orEmpty()
      val albumName = entry.arguments?.getString("albumName").orEmpty()
      val downloadsOnly = Nav.scopeIsDownloads(scope0)

      AlbumScreen(
        viewModel = browseViewModel,
        albumId = albumId,
        albumName = albumName,
        downloadsOnly = downloadsOnly,
        onPlay = ::play,
        onDownloadTrack = { track -> scope.launch { container.downloads.downloadTracks(listOf(track.id)) } },
        onDeleteTrack = { track -> scope.launch { container.downloads.delete(listOf(track.id)) } },
      ) { tracks ->
        AlbumActions(
          tracks = tracks,
          downloadsOnly = downloadsOnly,
          onPlayAll = { if (tracks.isNotEmpty()) play(tracks, 0) },
          onDownload = { scope.launch { container.downloads.downloadAlbum(albumId) } },
          onDelete = { scope.launch { container.downloads.deleteAlbum(albumId) } },
        )
      }
    }

    composable(Nav.SEARCH) {
      SearchScreen(
        viewModel = browseViewModel,
        onAlbum = { album -> navController.navigate(Nav.album(Nav.LIBRARY, album.id, album.name)) },
        onPlayTrack = ::play,
      )
    }

    composable(Nav.NOW_PLAYING) {
      NowPlayingScreen(
        state = playbackState,
        // Pausing is always allowed; only resuming has to clear the gate.
        onPlayPause = {
          if (playbackState.isPlaying) {
            appViewModel.playback.togglePlayPause()
          } else {
            startPlayback { appViewModel.playback.togglePlayPause() }
          }
        },
        onNext = { appViewModel.playback.next() },
        onPrevious = { appViewModel.playback.previous() },
        onSeek = { appViewModel.playback.seekTo(it) },
      )
    }

    composable(Nav.SETTINGS) {
      SettingsScreen(
        viewModel = settingsViewModel,
        serverName = serverName,
        onStorage = { navController.navigate(Nav.STORAGE) },
        onQueue = { navController.navigate(Nav.DOWNLOAD_QUEUE) },
        onSignOut = appViewModel::signOut,
      )
    }

    composable(Nav.DOWNLOAD_QUEUE) {
      val queueViewModel: DownloadQueueViewModel = viewModel(factory = DownloadQueueViewModelFactory)
      DownloadQueueScreen(
        viewModel = queueViewModel,
        onCancelAll = { scope.launch { container.downloads.cancelAll() } },
      )
    }

    composable(Nav.STORAGE) {
      StorageScreen(
        viewModel = settingsViewModel,
        onDeleteAll = settingsViewModel::deleteAllDownloads,
      )
    }
  }
}

/**
 * Action row at the top of an album. Playing goes through `startPlayback`, which handles
 * the no-headphones case for every play entry point rather than just this one.
 */
@Composable
private fun AlbumActions(
  tracks: List<TrackEntity>,
  downloadsOnly: Boolean,
  onPlayAll: () -> Unit,
  onDownload: () -> Unit,
  onDelete: () -> Unit,
) {
  val allDownloaded = tracks.isNotEmpty() && tracks.all { it.downloadState == DownloadState.COMPLETE }

  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    MediaRow(
      title = "Play all",
      subtitle = "${tracks.size} tracks",
      showArtwork = false,
      onClick = onPlayAll,
    )
    if (!downloadsOnly) {
      MediaRow(
        title = if (allDownloaded) "Downloaded" else "Download album",
        showArtwork = false,
        onClick = { if (!allDownloaded) onDownload() },
      )
    }
    if (allDownloaded || downloadsOnly) {
      MediaRow(title = "Remove download", showArtwork = false, onClick = onDelete)
    }
  }
}
