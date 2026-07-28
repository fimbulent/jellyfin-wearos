package dev.jellyfinwear.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
  @TypeConverter
  fun toDownloadState(value: String?): DownloadState =
    value?.let { runCatching { DownloadState.valueOf(it) }.getOrNull() } ?: DownloadState.NONE

  @TypeConverter
  fun fromDownloadState(value: DownloadState): String = value.name
}

@Database(
  entities = [ArtistEntity::class, AlbumEntity::class, TrackEntity::class, AlbumArtistRef::class],
  version = 2,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LibraryDatabase : RoomDatabase() {

  abstract fun libraryDao(): LibraryDao

  companion object {
    fun create(context: Context): LibraryDatabase =
      Room.databaseBuilder(context, LibraryDatabase::class.java, "library.db")
        // The library tables are a cache that can always be refetched; downloads are
        // tracked by rows we would rather not lose, but a schema break is developer
        // error and a destructive migration keeps the shipping path simple.
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
  }
}
