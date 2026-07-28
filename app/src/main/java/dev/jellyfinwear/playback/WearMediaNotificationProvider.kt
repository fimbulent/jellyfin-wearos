package dev.jellyfinwear.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.google.common.collect.ImmutableList
import dev.jellyfinwear.R
import dev.jellyfinwear.ui.MainActivity

private const val CHANNEL_ID = "playback"
private const val NOTIFICATION_ID = 1001

/**
 * Builds the playback notification ourselves rather than using
 * `DefaultMediaNotificationProvider`, so we can attach an [OngoingActivity].
 *
 * That is what puts the little media chip on the Wear OS watch face — without it the user
 * has no way back into the player once they leave the app, which on a watch is constantly.
 */
@UnstableApi
class WearMediaNotificationProvider(private val context: Context) : MediaNotification.Provider {

  init {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(CHANNEL_ID) == null) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
          setShowBadge(false)
        },
      )
    }
  }

  override fun createNotification(
    mediaSession: MediaSession,
    customLayout: ImmutableList<CommandButton>,
    actionFactory: MediaNotification.ActionFactory,
    onNotificationChangedCallback: MediaNotification.Provider.Callback,
  ): MediaNotification {
    val player = mediaSession.player
    val metadata = player.mediaMetadata
    val title = metadata.title?.toString().orEmpty().ifBlank { "Jellyfin" }
    val artist = metadata.artist?.toString().orEmpty()

    val openApp = PendingIntent.getActivity(
      context,
      0,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_music_note)
      .setContentTitle(title)
      .setContentText(artist)
      .setContentIntent(openApp)
      .setOngoing(player.isPlaying)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setStyle(MediaStyleNotificationHelper.MediaStyle(mediaSession))

    builder.addAction(
      actionFactory.createMediaAction(
        mediaSession,
        androidx.core.graphics.drawable.IconCompat.createWithResource(context, R.drawable.ic_skip_previous),
        "Previous",
        Player.COMMAND_SEEK_TO_PREVIOUS,
      ),
    )
    builder.addAction(
      if (player.isPlaying) {
        actionFactory.createMediaAction(
          mediaSession,
          androidx.core.graphics.drawable.IconCompat.createWithResource(context, R.drawable.ic_pause),
          "Pause",
          Player.COMMAND_PLAY_PAUSE,
        )
      } else {
        actionFactory.createMediaAction(
          mediaSession,
          androidx.core.graphics.drawable.IconCompat.createWithResource(context, R.drawable.ic_play),
          "Play",
          Player.COMMAND_PLAY_PAUSE,
        )
      },
    )
    builder.addAction(
      actionFactory.createMediaAction(
        mediaSession,
        androidx.core.graphics.drawable.IconCompat.createWithResource(context, R.drawable.ic_skip_next),
        "Next",
        Player.COMMAND_SEEK_TO_NEXT,
      ),
    )

    // The watch-face chip. Status text is what shows when the user taps through.
    OngoingActivity.Builder(context, NOTIFICATION_ID, builder)
      .setStaticIcon(R.drawable.ic_music_note)
      .setTouchIntent(openApp)
      .setStatus(Status.Builder().addTemplate(title).build())
      .build()
      .apply(context)

    return MediaNotification(NOTIFICATION_ID, builder.build())
  }

  override fun handleCustomCommand(session: MediaSession, action: String, extras: android.os.Bundle) = false

  override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
    MediaNotification.Provider.NotificationChannelInfo(CHANNEL_ID, "Playback")
}
