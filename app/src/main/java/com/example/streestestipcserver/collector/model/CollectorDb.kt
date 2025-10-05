package com.example.streestestipcserver.collector.model


//import android.content.Context
//import androidx.room.Database
//import androidx.room.Room
//import androidx.room.RoomDatabase
//
//@Database(
//    entities = [PendingEntity::class],
//    version = 1,
//    exportSchema = false
//)
//abstract class CollectorDb : RoomDatabase() {
//    abstract fun pendingDao(): PendingDao
//
//    companion object {
//        fun open(ctx: Context): CollectorDb =
//            Room.databaseBuilder(ctx.applicationContext, CollectorDb::class.java, "collector_backlog.db")
//                // Backlog is transient; destructive migration is acceptable so the app never crashes on schema drift.
//                .fallbackToDestructiveMigration()
//                .build()
//    }
//}
