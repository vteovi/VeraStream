package com.verastream.core.model

/** 收藏条目，主键为 `(sourceId, vodId)`。 */
data class Favorite(
    val sourceId: Long,
    val sourceName: String,
    val vodId: String,
    val vodName: String,
    val vodPic: String? = null,
    val addedAt: Long,
)

/** 观看记录，主键为 `(sourceId, vodId)`，同一影片只保留最近一次。 */
data class WatchHistoryEntry(
    val sourceId: Long,
    val sourceName: String,
    val vodId: String,
    val vodName: String,
    val vodPic: String? = null,
    val lineName: String? = null,
    val lineIndex: Int = 0,
    val episodeIndex: Int = 0,
    val episodeName: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long,
) {
    val progress: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

/** 播放器入参，跨 feature 传递。 */
data class PlaybackTarget(
    val sourceId: Long,
    val vodId: String,
    val vodName: String,
    val vodPic: String? = null,
    val lineIndex: Int = 0,
    val episodeIndex: Int = 0,
    val positionMs: Long = 0L,
)
