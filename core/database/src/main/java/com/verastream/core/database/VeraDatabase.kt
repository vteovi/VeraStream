package com.verastream.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.verastream.core.database.dao.CategoryDao
import com.verastream.core.database.dao.FavoriteDao
import com.verastream.core.database.dao.SearchHistoryDao
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.database.dao.WatchHistoryDao
import com.verastream.core.database.entity.CategoryEntity
import com.verastream.core.database.entity.FavoriteEntity
import com.verastream.core.database.entity.SearchHistoryEntity
import com.verastream.core.database.entity.SourceEntity
import com.verastream.core.database.entity.WatchHistoryEntity

@Database(
    entities = [
        SourceEntity::class,
        CategoryEntity::class,
        FavoriteEntity::class,
        WatchHistoryEntity::class,
        SearchHistoryEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class VeraDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun categoryDao(): CategoryDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun searchHistoryDao(): SearchHistoryDao

    companion object {
        const val NAME = "verastream.db"
    }
}
