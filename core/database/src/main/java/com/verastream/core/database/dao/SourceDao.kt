package com.verastream.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.verastream.core.database.entity.SourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {

    @Query("SELECT * FROM sources ORDER BY sort_order ASC, id ASC")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY sort_order ASC, id ASC")
    suspend fun getAll(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE enabled = 1 AND health != 'DEAD' ORDER BY sort_order ASC, id ASC")
    suspend fun getUsable(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun getById(id: Long): SourceEntity?

    @Query("SELECT * FROM sources WHERE api_url = :apiUrl LIMIT 1")
    suspend fun getByApiUrl(apiUrl: String): SourceEntity?

    /** 同类型、同接口、同 jar 视为同一个源（不同 jar 可以共用 `csp_Xxx` 类名）。 */
    @Query("SELECT * FROM sources WHERE type = :type AND api_url = :apiUrl AND IFNULL(jar_url, '') = IFNULL(:jarUrl, '') LIMIT 1")
    suspend fun getByKey(type: String, apiUrl: String, jarUrl: String?): SourceEntity?

    @Query("SELECT COUNT(*) FROM sources")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: SourceEntity): Long

    @Update
    suspend fun update(entity: SourceEntity)

    @Query(
        "UPDATE sources SET name = :name, api_url = :apiUrl, enabled = :enabled, " +
            "sort_order = :sortOrder WHERE id = :id",
    )
    suspend fun updateMeta(id: Long, name: String, apiUrl: String, enabled: Boolean, sortOrder: Int)

    @Query("UPDATE sources SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    /**
     * 体检收尾时按结果统一回写开关：可用就开，不稳定 / 不可用就关，未检测的不动。
     * 单条检测里也会写一次，这里再按本次检测的整批结果落一遍，避免个别源中途异常漏写。
     */
    @Query(
        "UPDATE sources SET enabled = CASE WHEN health = 'OK' THEN 1 ELSE 0 END " +
            "WHERE id IN (:ids) AND health != 'UNKNOWN'",
    )
    suspend fun syncEnabledFor(ids: List<Long>): Int

    @Query("UPDATE sources SET sort_order = :sortOrder WHERE id = :id")
    suspend fun setSortOrder(id: Long, sortOrder: Int)

    /** 修正在旧版本里存成相对路径的爬虫 jar 地址。 */
    @Query("UPDATE sources SET jar_url = :jarUrl, ext = :ext WHERE id = :id")
    suspend fun updateJar(id: Long, jarUrl: String?, ext: String?)

    /** 同步导入时整体修正源类型与爬虫配置（旧版本同步只传了接口地址）。 */
    @Query("UPDATE sources SET type = :type, jar_url = :jarUrl, ext = :ext WHERE id = :id")
    suspend fun updateTypeAndJar(id: Long, type: String, jarUrl: String?, ext: String?)

    @Query(
        "UPDATE sources SET health = :health, latency_ms = :latencyMs, " +
            "last_checked_at = :checkedAt, fail_count = :failCount WHERE id = :id",
    )
    suspend fun updateHealth(id: Long, health: String, latencyMs: Long?, checkedAt: Long, failCount: Int)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 检测不可用的源（DEAD），用于"一键清除不可用"；不稳定的源不在此列。 */
    @Query("SELECT id FROM sources WHERE health = 'DEAD'")
    suspend fun getUnhealthyIds(): List<Long>

    /** 检测不稳定（DEGRADED）的源，用于"一键清除不稳定的源"。 */
    @Query("SELECT id FROM sources WHERE health = 'DEGRADED'")
    suspend fun getDegradedIds(): List<Long>

    /** 开关处于关闭状态的源，用于"一键清除已关闭的源"。 */
    @Query("SELECT id FROM sources WHERE enabled = 0")
    suspend fun getDisabledIds(): List<Long>

    @Query("DELETE FROM sources WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}
