package com.waleed.vaulta.android.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.waleed.vaulta.android.data.model.MoneyRecapEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MoneyRecapDao {

    @Query("SELECT * FROM money_recaps WHERE userId = :userId ORDER BY updatedAt DESC")
    fun getMoneyRecapsForUser(userId: String): Flow<List<MoneyRecapEntity>>

    @Query("SELECT * FROM money_recaps WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getMoneyRecapsListForUser(userId: String): List<MoneyRecapEntity>

    @Query("SELECT * FROM money_recaps WHERE id = :id LIMIT 1")
    suspend fun getMoneyRecapById(id: String): MoneyRecapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMoneyRecap(recap: MoneyRecapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMoneyRecaps(recaps: List<MoneyRecapEntity>)

    @Query("UPDATE money_recaps SET userId = :targetUserId WHERE userId = 'guest'")
    suspend fun claimGuestMoneyRecaps(targetUserId: String)

    @Query("DELETE FROM money_recaps WHERE userId = :userId")
    suspend fun deleteMoneyRecapsForUser(userId: String)

    @Query("DELETE FROM money_recaps")
    suspend fun clearAll()

    @Query("SELECT * FROM money_recaps WHERE isSynced = 0 AND userId = :userId")
    suspend fun getUnsyncedMoneyRecaps(userId: String): List<MoneyRecapEntity>

    @Query("UPDATE money_recaps SET isSynced = 1 WHERE id = :id")
    suspend fun markMoneyRecapSynced(id: String)
}
