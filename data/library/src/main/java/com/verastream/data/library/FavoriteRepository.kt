package com.verastream.data.library

import com.verastream.core.common.AppDispatchers
import com.verastream.core.database.dao.FavoriteDao
import com.verastream.core.database.toEntity
import com.verastream.core.database.toModel
import com.verastream.core.model.Favorite
import com.verastream.core.model.VodSummary
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class FavoriteRepository @Inject constructor(
    private val favoriteDao: FavoriteDao,
    private val dispatchers: AppDispatchers,
) {

    fun observeFavorites(): Flow<List<Favorite>> =
        favoriteDao.observeAll().map { list -> list.map { it.toModel() } }

    fun observeIsFavorite(sourceId: Long, vodId: String): Flow<Boolean> =
        favoriteDao.observeIsFavorite(sourceId, vodId)

    suspend fun add(vod: VodSummary) = withContext(dispatchers.io) {
        favoriteDao.insert(
            Favorite(
                sourceId = vod.sourceId,
                sourceName = vod.sourceName,
                vodId = vod.vodId,
                vodName = vod.name,
                vodPic = vod.pic,
                addedAt = System.currentTimeMillis(),
            ).toEntity(),
        )
    }

    suspend fun remove(sourceId: Long, vodId: String) = withContext(dispatchers.io) {
        favoriteDao.delete(sourceId, vodId)
    }
}
