package dev.jellyfinwear.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.R
import dev.jellyfinwear.playback.PlaybackState
import dev.jellyfinwear.ui.browse.formatDuration
import dev.jellyfinwear.ui.components.Artwork
import dev.jellyfinwear.ui.RotaryEvents
import dev.jellyfinwear.ui.components.CenteredMessage
import kotlinx.coroutines.delay

/**
 * How much of the track one detent of crown rotation covers.
 *
 * Proportional — about 1% of the track per notch — so the same gesture stays useful for a
 * 3-minute song and a 90-minute talk. Clamped at both ends so a short track can still be
 * placed precisely and a long one does not need winding forever.
 *
 * The upper clamp is what keeps hour-long talks usable: strict proportionality would put
 * a 90-minute talk at ~54 s per notch, leaving no way to nudge by less than a minute.
 * Spinning the crown emits detents fast enough that a smaller step still crosses the
 * whole track quickly.
 */
private fun msPerRotaryDetent(durationMs: Long): Float =
  (durationMs / 100f).coerceIn(2_000f, 30_000f)

/** Delay after the crown stops before the seek is actually issued. */
private const val SCRUB_COMMIT_DELAY_MS = 350L

/**
 * Playback position as an arc around the rim, drawn directly rather than with
 * `CircularProgressIndicator`.
 *
 * The Material3 indicator did render — thickening its stroke visibly thickened the ring —
 * but it drew only its track: the arc stayed empty at 4%, 63% and 98% alike, so the
 * `progress` lambda was clearly not being re-read on recomposition. Rather than work
 * around an alpha component, this draws the two arcs itself, which is a dozen lines and
 * behaves predictably.
 */
@Composable
private fun ProgressRing(fraction: Float, highlighted: Boolean) {
  val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
  val indicatorColor =
    if (highlighted) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)

  Canvas(modifier = Modifier.fillMaxSize().padding(3.dp)) {
    val stroke = 6.dp.toPx()
    val topLeft = Offset(stroke / 2, stroke / 2)
    val arcSize = Size(size.width - stroke, size.height - stroke)
    val style = Stroke(width = stroke, cap = StrokeCap.Round)
    // Start at twelve o'clock: Compose measures angles from three o'clock.
    drawArc(trackColor, -90f, 360f, false, topLeft, arcSize, style = style)
    if (fraction > 0f) {
      drawArc(indicatorColor, -90f, 360f * fraction, false, topLeft, arcSize, style = style)
    }
  }
}

@Composable
fun NowPlayingScreen(
  state: PlaybackState,
  onPlayPause: () -> Unit,
  onNext: () -> Unit,
  onPrevious: () -> Unit,
  onSeek: (Long) -> Unit,
) {
  ScreenScaffold {
    if (state.mediaId == null) {
      CenteredMessage("Nothing playing")
      return@ScreenScaffold
    }

    // While the crown is turning, show where it is heading rather than where playback
    // still is, and only issue the seek once it settles. Seeking on every rotary tick
    // would restart the HLS chunk load dozens of times per turn.
    var scrubTargetMs by remember(state.mediaId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(scrubTargetMs) {
      val target = scrubTargetMs ?: return@LaunchedEffect
      delay(SCRUB_COMMIT_DELAY_MS)
      onSeek(target)
      scrubTargetMs = null
    }

    val seekable = state.durationMs > 0
    val shownPositionMs = scrubTargetMs ?: state.positionMs

    // Collecting only while this screen is composed is what scopes the crown to it —
    // RotaryEvents reports no subscribers elsewhere, so the Activity leaves the event
    // alone. See RotaryEvents for why Compose's focus-based rotary modifiers are not used.
    //
    // The collector must read `state` through rememberUpdatedState. A LaunchedEffect body
    // captures its enclosing values once, and this one is deliberately not keyed on
    // position, so capturing `state` directly froze positionMs at whatever it was when
    // the screen opened — usually zero. Scrubbing then worked while the crown kept
    // turning (each notch chained off scrubTargetMs) but jumped back to the start as soon
    // as the target cleared, because it re-anchored to that stale zero.
    val currentState by rememberUpdatedState(state)
    LaunchedEffect(seekable) {
      if (!seekable) return@LaunchedEffect
      RotaryEvents.detents.collect { detents ->
        val duration = currentState.durationMs
        if (duration <= 0) return@collect
        val from = scrubTargetMs ?: currentState.positionMs
        scrubTargetMs = (from + (detents * msPerRotaryDetent(duration)).toLong())
          .coerceIn(0L, duration)
      }
    }

    Box(modifier = Modifier.fillMaxSize()) {
      if (seekable) {
        ProgressRing(
          fraction = (shownPositionMs.toFloat() / state.durationMs).coerceIn(0f, 1f),
          highlighted = scrubTargetMs != null,
        )
      }
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 16.dp, vertical = 24.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Artwork(state.artworkUri, size = 56)

      Text(
        text = state.title.orEmpty(),
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = state.artist.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      // Duration is unknown until the source is prepared; showing "0:00 / 0:00" would be
      // a lie, so the counter only appears once there is something real to show.
      if (seekable) {
        Text(
          text = "${formatDuration(shownPositionMs)} / ${formatDuration(state.durationMs)}",
          style = MaterialTheme.typography.labelSmall,
          // Highlight while scrubbing so it is obvious the number is a target, not the
          // current position.
          color = if (scrubTargetMs != null) {
            MaterialTheme.colorScheme.primary
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
        )
      }

      Spacer(Modifier.height(4.dp))

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious, enabled = state.hasPrevious) {
          Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Previous")
        }
        Spacer(Modifier.width(8.dp))
        if (state.isBuffering) {
          CircularProgressIndicator(modifier = Modifier.size(52.dp))
        } else {
          FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(52.dp)) {
            Icon(
              painter = painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
              contentDescription = if (state.isPlaying) "Pause" else "Play",
            )
          }
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onNext, enabled = state.hasNext) {
          Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Next")
        }
      }
    }
    }
  }
}
