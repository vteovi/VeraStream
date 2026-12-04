package com.verastream.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.verastream.core.database.entity.FavoriteEntity
import com.verastream.core.database.entity.SearchHistoryEntity
import com.verastream.core.database.entity.WatchHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {

    @Query("SELECT * FROM favorites ORDER BY added_at DESC")
    fun observeAll(): Flow<List<FavoriteEntity>>

    /** 导出给设备同步用。 */
    @Query("SELECT * FROM favorites ORDER BY added_at DESC")
    suspend fun getAll(): List<FavoriteEntity>

    @Query("SELECT * FROM favorites WHERE source_id = :sourceId AND vod_id = :vodId")
    suspend fun get(sourceId: Long, vodId: String): FavoriteEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE source_id = :sourceId AND vod_id = :vodId)")
    fun observeIsFavorite(sourceId: Long, vodId: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE source_id = :sourceId AND vod_id = :vodId")
    suspend fun delete(sourceId: Long, vodId: String)
}

@Dao
interface WatchHistoryDao {

    @Query("SELECT * FROM watch_history ORDER BY updated_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE source_id = :sourceId AND vod_id = :vodId")
    suspend fun get(sourceId: Long, vodId: String): WatchHistoryEntity?

    /** 导出给设备同步用。 */
    @Query("SELECT * FROM watch_history ORDER BY updated_at DESC")
    suspend fun getAll(): List<WatchHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchHistoryEntity)

    @Query("DELETE FROM watch_history WHERE source_id = :sourceId AND vod_id = :vodId")
    suspend fun delete(sourceId: Long, vodId: String)

    @Query("DELETE FROM watch_history")
    suspend fun clear()
}

@Dao
interface SearchHistoryDao {

    @Query("SELECT * FROM search_history ORDER BY last_used_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchHistoryEntity)

    @Query("DELETE FROM search_history")
    suspend fun clear()
}
