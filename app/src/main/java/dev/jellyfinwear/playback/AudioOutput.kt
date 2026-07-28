package dev.jellyfinwear.playback

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.Settings

/**
 * Where audio would actually come out right now.
 *
 * This matters far more on a watch than on a phone: many watches have no usable speaker
 * for music, and hitting play with nothing connected looks like the app is broken. We
 * detect it up front and offer to open Bluetooth settings instead.
 */
object AudioOutput {

  data class Status(
    /** Headphones — Bluetooth, BLE or wired — are connected right now. */
    val hasHeadphones: Boolean,
    val hasSpeaker: Boolean,
  )

  /**
   * Whether playback must be refused right now.
   *
   * The check has to be made at the moment of playing rather than cached: headphones come
   * and go, and a stale answer either blocks playback that would have been fine or lets
   * the watch speaker blare.
   */
  fun playbackBlocked(context: Context, requireHeadphones: Boolean): Boolean =
    requireHeadphones && !status(context).hasHeadphones

  fun status(context: Context): Status {
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT)) {
      return Status(hasHeadphones = false, hasSpeaker = false)
    }
    val audioManager = context.getSystemService(AudioManager::class.java)
    val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val headphoneTypes = setOf(
      AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
      AudioDeviceInfo.TYPE_BLE_HEADSET,
      AudioDeviceInfo.TYPE_BLE_SPEAKER,
      AudioDeviceInfo.TYPE_BLE_BROADCAST,
      AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
      AudioDeviceInfo.TYPE_WIRED_HEADSET,
    )
    return Status(
      hasHeadphones = devices.any { it.type in headphoneTypes },
      hasSpeaker = devices.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER },
    )
  }

  /**
   * Opens the watch's Bluetooth picker. The extras are the documented Wear hints that ask
   * the system to show only audio devices and close once one is connected.
   */
  fun openBluetoothSettings(context: Context) {
    val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      putExtra("EXTRA_CONNECTION_ONLY", true)
      putExtra("EXTRA_CLOSE_ON_CONNECT", true)
      putExtra("android.bluetooth.devicepicker.extra.FILTER_TYPE", 1)
    }
    runCatching { context.startActivity(intent) }
  }
}
