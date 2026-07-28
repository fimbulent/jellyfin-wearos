package dev.jellyfinwear.data.download

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.storage.StorageManager
import java.io.File
import java.util.UUID

data class StorageInfo(
  /** Bytes occupied by this app's downloaded music. */
  val downloadsBytes: Long,
  /** Bytes the system would actually let this app claim. */
  val availableBytes: Long,
  val totalBytes: Long,
) {
  val usedFraction: Float
    get() = if (totalBytes <= 0) 0f else ((totalBytes - availableBytes).toFloat() / totalBytes)
}

/**
 * Storage figures for the Settings screen.
 *
 * Uses [StorageManager.getAllocatableBytes] rather than `File.usableSpace`: the former
 * accounts for cached data the system is willing to evict on our behalf, so it reflects
 * what a download can realistically claim. The downloads figure is measured from the
 * files themselves rather than summed from the database, so it stays honest if a row and
 * its file ever disagree.
 */
class StorageStats(private val context: Context) {

  fun read(): StorageInfo {
    val storageManager = context.getSystemService(StorageManager::class.java)
    val storageStatsManager = context.getSystemService(StorageStatsManager::class.java)
    val uuid: UUID = StorageManager.UUID_DEFAULT

    // Total/free live on StorageStatsManager; only getAllocatableBytes is on StorageManager.
    val total = runCatching { storageStatsManager.getTotalBytes(uuid) }.getOrDefault(0L)
    val allocatable = runCatching { storageManager.getAllocatableBytes(uuid) }
      .getOrElse { runCatching { storageStatsManager.getFreeBytes(uuid) }.getOrDefault(0L) }

    return StorageInfo(
      downloadsBytes = downloadsDirectorySize(),
      availableBytes = allocatable,
      totalBytes = total,
    )
  }

  private fun downloadsDirectorySize(): Long {
    val directory = File(context.filesDir, "downloads")
    if (!directory.exists()) return 0
    return directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
  }
}

/** Human-readable byte count, e.g. "3.2 GB". Decimal units, matching what watches show. */
fun formatBytes(bytes: Long): String {
  if (bytes < 1000) return "$bytes B"
  val units = listOf("kB", "MB", "GB", "TB")
  var value = bytes.toDouble() / 1000
  var index = 0
  while (value >= 1000 && index < units.lastIndex) {
    value /= 1000
    index++
  }
  return if (value >= 100) "%.0f %s".format(value, units[index]) else "%.1f %s".format(value, units[index])
}
