package com.example.inboxzero.data.local.rules

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RuleDao {

    @Query("SELECT * FROM intercept_rules ORDER BY createdAt DESC, id DESC")
    fun getAllRulesFlow(): Flow<List<InterceptRuleEntity>>

    @Query("SELECT * FROM intercept_rules WHERE isEnabled = 1 ORDER BY createdAt DESC, id DESC")
    suspend fun getEnabledRulesSnapshot(): List<InterceptRuleEntity>

    @Query("SELECT * FROM intercept_rules ORDER BY id ASC")
    suspend fun getAllRulesSnapshot(): List<InterceptRuleEntity>

    @Query("SELECT COUNT(*) FROM intercept_rules WHERE isEnabled = 1")
    fun getEnabledRuleCountFlow(): Flow<Int>

    @Query(
        """
        SELECT * FROM intercept_rules
        WHERE targetType = :targetType AND normalizedMatchKey = :normalizedKey
        LIMIT 1
        """
    )
    suspend fun findRuleByTargetAndKey(
        targetType: Int,
        normalizedKey: String
    ): InterceptRuleEntity?

    @Query(
        """
        SELECT * FROM intercept_rules
        WHERE targetType = :targetType
          AND LOWER(TRIM(COALESCE(scopePackageName, ''))) = :normalizedScopePkg
        ORDER BY id ASC
        """
    )
    suspend fun findRulesByTargetAndScope(
        targetType: Int,
        normalizedScopePkg: String
    ): List<InterceptRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: InterceptRuleEntity): Long

    @Query("UPDATE intercept_rules SET isEnabled = :enabled WHERE id = :ruleId")
    suspend fun setRuleEnabled(ruleId: Long, enabled: Boolean)

    @Query("DELETE FROM intercept_rules WHERE id = :ruleId")
    suspend fun deleteRuleById(ruleId: Long)

    @Query("DELETE FROM intercept_rules WHERE targetType = :targetType AND normalizedMatchKey = :normalizedKey")
    suspend fun deleteRuleByTargetAndKey(targetType: Int, normalizedKey: String)

    @Query("DELETE FROM intercept_rules")
    suspend fun clearAllRules()
}
