package com.waleed.vaulta.android.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.waleed.vaulta.android.data.model.CreditOweEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CreditOweDao {

    @Query("""
        SELECT * FROM credit_owe 
        WHERE user_id = :userId 
           OR counterparty_id = :userId 
           OR (:email != '' AND LOWER(counterparty_contact) = LOWER(:email))
           OR (:phoneLast10 != '' AND (counterparty_contact = :phoneLast10 OR counterparty_contact LIKE '%' || :phoneLast10))
        ORDER BY created_at DESC
    """)
    fun getCreditOweForUser(userId: String, email: String, phoneLast10: String = ""): Flow<List<CreditOweEntity>>

    @Query("SELECT * FROM credit_owe WHERE user_id = :userId ORDER BY created_at DESC")
    suspend fun getCreditOweCreatedByUser(userId: String): List<CreditOweEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCreditOwe(entry: CreditOweEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCreditOweList(entries: List<CreditOweEntity>)

    @Update
    suspend fun updateCreditOwe(entry: CreditOweEntity)

    @Query("SELECT * FROM credit_owe WHERE id = :id LIMIT 1")
    suspend fun getCreditOweById(id: String): CreditOweEntity?

    @Query("UPDATE credit_owe SET status = :status, settled_at = :settledAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, settledAt: Long?)

    @Query("DELETE FROM credit_owe WHERE id = :id")
    suspend fun deleteCreditOweById(id: String)

    @Query("DELETE FROM credit_owe WHERE user_id = :userId OR counterparty_id = :userId")
    suspend fun deleteCreditOweForUser(userId: String)

    @Query("DELETE FROM credit_owe")
    suspend fun clearAll()

    @Query("SELECT * FROM credit_owe WHERE is_synced = 0")
    suspend fun getUnsyncedCreditOwe(): List<CreditOweEntity>

    @Query("UPDATE credit_owe SET is_synced = 1 WHERE id = :id")
    suspend fun markCreditOweSynced(id: String)

    @Query("UPDATE credit_owe SET status = :status, settled_at = :settledAt, is_synced = :isSynced WHERE id = :id")
    suspend fun updateStatusWithSyncFlag(id: String, status: String, settledAt: Long?, isSynced: Boolean)

    @Query("SELECT * FROM credit_owe WHERE user_id = :userId OR counterparty_id = :userId")
    suspend fun getAllCreditOweForSync(userId: String): List<CreditOweEntity>
}

