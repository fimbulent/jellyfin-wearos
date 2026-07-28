package dev.jellyfinwear.ui.browse

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.ui.components.MediaRow

enum class HomeDestination(val label: String) {
  ALBUM_ARTISTS("Album artists"),
  ALBUMS("Albums"),
  SEARCH("Search"),
  DOWNLOADS("Downloads"),
  QUEUE("Download queue"),
  NOW_PLAYING("Now playing"),
  SETTINGS("Settings"),
}

@Composable
fun HomeScreen(
  nowPlayingTitle: String?,
  onSelect: (HomeDestination) -> Unit,
) {
  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    TransformingLazyColumn(
      state = state,
      contentPadding = contentPadding,
      modifier = Modifier.fillMaxSize(),
    ) {
      item { ListHeader { Text("Jellyfin") } }
      items(count = HomeDestination.entries.size, key = { HomeDestination.entries[it].name }) { index ->
        val destination = HomeDestination.entries[index]
        MediaRow(
          title = destination.label,
          // Surface what's playing on the entry that leads to it, so the user doesn't
          // have to navigate in to find out.
          subtitle = if (destination == HomeDestination.NOW_PLAYING) nowPlayingTitle else null,
          showArtwork = false,
          onClick = { onSelect(destination) },
        )
      }
    }
  }
}
