package com.example.streestestipcserver.collector.model
//
//
//import androidx.room.*
//
//@Dao
//interface PendingDao {
//
//    @Insert
//    suspend fun insert(row: PendingEntity): Long
//
//    @Query("SELECT _id, ts, data FROM pending ORDER BY _id ASC LIMIT :limit")
//    suspend fun fetchBatch(limit: Int): List<PendingEntity>
//
//    @Query("DELETE FROM pending WHERE _id IN (:ids)")
//    suspend fun deleteByIds(ids: List<Long>): Int
//
//    @Query("DELETE FROM pending WHERE ts < :cutoff")
//    suspend fun deleteOlderThan(cutoff: Long): Int
//
//    @Query("SELECT IFNULL(SUM(LENGTH(data)),0) FROM pending")
//    suspend fun totalBytes(): Long
//
//    // delete N oldest rows; supported by SQLite on Android 13+
//    @Query("""
//     DELETE FROM pending
//     WHERE _id IN (
//       SELECT _id FROM pending ORDER BY _id ASC LIMIT :limit
//     )
//  """)
//    suspend fun deleteOldest(limit: Int): Int
//
//    @Query("SELECT COUNT(*) AS count, IFNULL(SUM(LENGTH(data)),0) AS bytes FROM pending")
//    suspend fun countAndSize(): CountSize
//}
