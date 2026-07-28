package dev.jellyfinwear.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import coil3.compose.AsyncImage

/** Square album art with a neutral placeholder so rows don't jump as images load. */
@Composable
fun Artwork(url: String?, size: Int = 40, modifier: Modifier = Modifier) {
  val shape = RoundedCornerShape(6.dp)
  Box(
    modifier
      .size(size.dp)
      .clip(shape)
      .background(MaterialTheme.colorScheme.surfaceContainerHigh),
  ) {
    if (url != null) {
      AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

/**
 * One row in a browse list: optional artwork, a title, and an optional subtitle.
 * Titles are clipped to two lines — long album names are common and wrapping forever
 * wrecks the list rhythm on a small screen.
 */
@Composable
fun MediaRow(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  artworkUrl: String? = null,
  showArtwork: Boolean = true,
  trailing: (@Composable () -> Unit)? = null,
  onClick: () -> Unit,
) {
  Button(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    colors = ButtonDefaults.filledTonalButtonColors(),
    label = {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        if (showArtwork) {
          Artwork(artworkUrl)
          Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.weight(1f)) {
          androidx.compose.foundation.layout.Column {
            Text(
              text = title,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
            )
            if (subtitle != null) {
              Text(
                text = subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        if (trailing != null) {
          Spacer(Modifier.width(4.dp))
          trailing()
        }
      }
    },
  )
}

/** Centred message for empty/error states. */
@Composable
fun CenteredMessage(text: String, modifier: Modifier = Modifier) {
  Box(modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
    Text(
      text = text,
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun CenteredProgress(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/**
 * Standard scrollable list screen: a header, then rows, wired to the rotary crown and the
 * scroll indicator via [ScreenScaffold].
 */
@Composable
fun <T> ListScreen(
  header: String,
  items: List<T>,
  emptyMessage: String,
  loading: Boolean = false,
  key: (T) -> Any,
  leading: (@Composable () -> Unit)? = null,
  itemContent: @Composable (T) -> Unit,
) {
  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    when {
      items.isEmpty() && loading -> CenteredProgress()
      items.isEmpty() && leading == null -> CenteredMessage(emptyMessage)
      else -> TransformingLazyColumn(
        state = state,
        contentPadding = contentPadding,
        modifier = Modifier.fillMaxSize(),
      ) {
        item { ListHeader { Text(header, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        if (leading != null) item { leading() }
        if (items.isEmpty()) {
          item { Text(emptyMessage, style = MaterialTheme.typography.bodySmall) }
        }
        items(count = items.size, key = { key(items[it]) }) { index ->
          itemContent(items[index])
        }
      }
    }
  }
}
