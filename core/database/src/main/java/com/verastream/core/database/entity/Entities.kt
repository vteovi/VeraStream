package com.verastream.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sources",
    indices = [Index(value = ["api_url"])],
)
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "api_url") val apiUrl: String,
    @ColumnInfo(name = "enabled") val enabled: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "subscription_name") val subscriptionName: String? = null,
    @ColumnInfo(name = "health") val health: String = "UNKNOWN",
    @ColumnInfo(name = "latency_ms") val latencyMs: Long? = null,
    @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long? = null,
    @ColumnInfo(name = "fail_count") val failCount: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "type") val type: String = "CMS",
    @ColumnInfo(name = "jar_url") val jarUrl: String? = null,
    @ColumnInfo(name = "ext") val ext: String? = null,
)

@Entity(
    tableName = "categories",
    primaryKeys = ["source_id", "type_id"],
)
data class CategoryEntity(
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "type_id") val typeId: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "cached_at") val cachedAt: Long = 0L,
)

@Entity(
    tableName = "favorites",
    primaryKeys = ["source_id", "vod_id"],
)
data class FavoriteEntity(
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "vod_id") val vodId: String,
    @ColumnInfo(name = "vod_name") val vodName: String,
    @ColumnInfo(name = "vod_pic") val vodPic: String? = null,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

@Entity(
    tableName = "watch_history",
    primaryKeys = ["source_id", "vod_id"],
)
data class WatchHistoryEntity(
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "vod_id") val vodId: String,
    @ColumnInfo(name = "vod_name") val vodName: String,
    @ColumnInfo(name = "vod_pic") val vodPic: String? = null,
    @ColumnInfo(name = "line_name") val lineName: String? = null,
    @ColumnInfo(name = "line_index") val lineIndex: Int = 0,
    @ColumnInfo(name = "episode_index") val episodeIndex: Int = 0,
    @ColumnInfo(name = "episode_name") val episodeName: String? = null,
    @ColumnInfo(name = "position_ms") val positionMs: Long = 0L,
    @ColumnInfo(name = "duration_ms") val durationMs: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey @ColumnInfo(name = "keyword") val keyword: String,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
)
