package com.verastream.core.database

import com.verastream.core.database.entity.CategoryEntity
import com.verastream.core.database.entity.FavoriteEntity
import com.verastream.core.database.entity.SearchHistoryEntity
import com.verastream.core.database.entity.SourceEntity
import com.verastream.core.database.entity.WatchHistoryEntity
import com.verastream.core.model.Category
import com.verastream.core.model.Favorite
import com.verastream.core.model.Source
import com.verastream.core.model.SourceHealth
import com.verastream.core.model.SourceType
import com.verastream.core.model.WatchHistoryEntry

fun SourceEntity.toModel(): Source = Source(
    id = id,
    name = name,
    apiUrl = apiUrl,
    enabled = enabled,
    sortOrder = sortOrder,
    subscriptionName = subscriptionName,
    health = runCatching { SourceHealth.valueOf(health) }.getOrDefault(SourceHealth.UNKNOWN),
    latencyMs = latencyMs,
    lastCheckedAt = lastCheckedAt,
    failCount = failCount,
    type = runCatching { SourceType.valueOf(type) }.getOrDefault(SourceType.CMS),
    jarUrl = jarUrl,
    ext = ext,
)

fun Source.toEntity(createdAt: Long = 0L): SourceEntity = SourceEntity(
    id = id,
    name = name,
    apiUrl = apiUrl,
    enabled = enabled,
    sortOrder = sortOrder,
    subscriptionName = subscriptionName,
    health = health.name,
    latencyMs = latencyMs,
    lastCheckedAt = lastCheckedAt,
    failCount = failCount,
    createdAt = createdAt,
    type = type.name,
    jarUrl = jarUrl,
    ext = ext,
)

fun CategoryEntity.toModel(): Category = Category(
    sourceId = sourceId,
    typeId = typeId,
    name = name,
    parentId = parentId,
    sortOrder = sortOrder,
)

fun Category.toEntity(cachedAt: Long): CategoryEntity = CategoryEntity(
    sourceId = sourceId,
    typeId = typeId,
    name = name,
    parentId = parentId,
    sortOrder = sortOrder,
    cachedAt = cachedAt,
)

fun FavoriteEntity.toModel(): Favorite = Favorite(
    sourceId = sourceId,
    sourceName = sourceName,
    vodId = vodId,
    vodName = vodName,
    vodPic = vodPic,
    addedAt = addedAt,
)

fun Favorite.toEntity(): FavoriteEntity = FavoriteEntity(
    sourceId = sourceId,
    sourceName = sourceName,
    vodId = vodId,
    vodName = vodName,
    vodPic = vodPic,
    addedAt = addedAt,
)

fun WatchHistoryEntity.toModel(): WatchHistoryEntry = WatchHistoryEntry(
    sourceId = sourceId,
    sourceName = sourceName,
    vodId = vodId,
    vodName = vodName,
    vodPic = vodPic,
    lineName = lineName,
    lineIndex = lineIndex,
    episodeIndex = episodeIndex,
    episodeName = episodeName,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
)

fun WatchHistoryEntry.toEntity(): WatchHistoryEntity = WatchHistoryEntity(
    sourceId = sourceId,
    sourceName = sourceName,
    vodId = vodId,
    vodName = vodName,
    vodPic = vodPic,
    lineName = lineName,
    lineIndex = lineIndex,
    episodeIndex = episodeIndex,
    episodeName = episodeName,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
)
