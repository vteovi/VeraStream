package com.verastream.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.verastream.core.database.entity.CategoryEntity

@Dao
abstract class CategoryDao {

    @Query("SELECT * FROM categories WHERE source_id = :sourceId ORDER BY sort_order ASC, type_id ASC")
    abstract suspend fun getBySource(sourceId: Long): List<CategoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAll(entities: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE source_id = :sourceId")
    abstract suspend fun deleteBySource(sourceId: Long)

    @Query("SELECT MAX(cached_at) FROM categories WHERE source_id = :sourceId")
    abstract suspend fun latestCachedAt(sourceId: Long): Long?

    @Transaction
    open suspend fun replaceForSource(sourceId: Long, entities: List<CategoryEntity>) {
        deleteBySource(sourceId)
        insertAll(entities)
    }
}
