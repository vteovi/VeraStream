package com.verastream.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    version = 2,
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

        /**
         * v2：源多了类型（CMS / JAR 爬虫）与 jar、ext 字段。
         * `api_url` 不再唯一——不同 jar 里可能有同名的 `csp_Xxx` 爬虫。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sources ADD COLUMN type TEXT NOT NULL DEFAULT 'CMS'")
                db.execSQL("ALTER TABLE sources ADD COLUMN jar_url TEXT")
                db.execSQL("ALTER TABLE sources ADD COLUMN ext TEXT")
                db.execSQL("DROP INDEX IF EXISTS index_sources_api_url")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sources_api_url ON sources (api_url)")
            }
        }
    }
}
