package com.waleed.vaulta.android.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SharedSplitDao {

    @Query("SELECT * FROM shared_splits ORDER BY timestamp DESC")
    fun getAllSharedSplits(): Flow<List<SharedSplitEntity>>

    @Query("""
        SELECT * FROM shared_splits 
        WHERE creatorId = :userKey 
           OR counterpartyId = :userKey 
           OR (:email != '' AND (LOWER(creatorContact) = LOWER(:email) OR LOWER(counterpartyContact) = LOWER(:email)))
           OR (:phoneLast10 != '' AND (
               creatorContact = :phoneLast10 OR creatorContact LIKE '%' || :phoneLast10 OR
               counterpartyContact = :phoneLast10 OR counterpartyContact LIKE '%' || :phoneLast10
           ))
        ORDER BY timestamp DESC
    """)
    fun getSharedSplitsForUser(userKey: String, email: String = "", phoneLast10: String = ""): Flow<List<SharedSplitEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSharedSplit(split: SharedSplitEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSharedSplits(splits: List<SharedSplitEntity>)

    @Update
    suspend fun updateSharedSplit(split: SharedSplitEntity)

    @Delete
    suspend fun deleteSharedSplit(split: SharedSplitEntity)

    @Query("DELETE FROM shared_splits WHERE id = :id")
    suspend fun deleteSharedSplitById(id: String)

    @Query("UPDATE shared_splits SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("DELETE FROM shared_splits WHERE creatorId = :userKey OR counterpartyId = :userKey")
    suspend fun deleteSharedSplitsForUser(userKey: String)

    @Query("DELETE FROM shared_splits")
    suspend fun clearAll()

    @Query("SELECT * FROM shared_splits WHERE creatorId = :userKey")
    suspend fun getSplitsCreatedByUser(userKey: String): List<SharedSplitEntity>

    @Query("SELECT * FROM shared_splits WHERE id = :id LIMIT 1")
    suspend fun getSharedSplitById(id: String): SharedSplitEntity?

    @Query("SELECT * FROM shared_splits WHERE isSynced = 0")
    suspend fun getUnsyncedSharedSplits(): List<SharedSplitEntity>

    @Query("UPDATE shared_splits SET isSynced = 1 WHERE id = :id")
    suspend fun markSharedSplitSynced(id: String)

    @Query("UPDATE shared_splits SET status = :status, isSynced = :isSynced WHERE id = :id")
    suspend fun updateStatusWithSyncFlag(id: String, status: String, isSynced: Boolean)

    @Query("SELECT * FROM shared_splits WHERE creatorId = :userKey OR counterpartyId = :userKey")
    suspend fun getAllSharedSplitsForSync(userKey: String): List<SharedSplitEntity>
}
