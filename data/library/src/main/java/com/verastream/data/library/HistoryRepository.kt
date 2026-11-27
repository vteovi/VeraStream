package com.verastream.data.library

import com.verastream.core.common.AppDispatchers
import com.verastream.core.database.dao.SearchHistoryDao
import com.verastream.core.database.dao.WatchHistoryDao
import com.verastream.core.database.entity.SearchHistoryEntity
import com.verastream.core.database.toEntity
import com.verastream.core.database.toModel
import com.verastream.core.model.WatchHistoryEntry
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class HistoryRepository @Inject constructor(
    private val watchHistoryDao: WatchHistoryDao,
    private val dispatchers: AppDispatchers,
) {

    fun observeRecent(limit: Int = 60): Flow<List<WatchHistoryEntry>> =
        watchHistoryDao.observeRecent(limit).map { list -> list.map { it.toModel() } }

    suspend fun get(sourceId: Long, vodId: String): WatchHistoryEntry? = withContext(dispatchers.io) {
        watchHistoryDao.get(sourceId, vodId)?.toModel()
    }

    suspend fun save(entry: WatchHistoryEntry) = withContext(dispatchers.io) {
        watchHistoryDao.upsert(entry.toEntity())
    }

    suspend fun delete(sourceId: Long, vodId: String) = withContext(dispatchers.io) {
        watchHistoryDao.delete(sourceId, vodId)
    }

    suspend fun clear() = withContext(dispatchers.io) {
        watchHistoryDao.clear()
    }
}

@Singleton
class SearchHistoryRepository @Inject constructor(
    private val searchHistoryDao: SearchHistoryDao,
    private val dispatchers: AppDispatchers,
) {

    fun observeRecent(limit: Int = 10): Flow<List<String>> =
        searchHistoryDao.observeRecent(limit).map { list -> list.map { it.keyword } }

    suspend fun record(keyword: String) = withContext(dispatchers.io) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@withContext
        searchHistoryDao.upsert(SearchHistoryEntity(trimmed, System.currentTimeMillis()))
    }

    suspend fun clear() = withContext(dispatchers.io) {
        searchHistoryDao.clear()
    }
}
