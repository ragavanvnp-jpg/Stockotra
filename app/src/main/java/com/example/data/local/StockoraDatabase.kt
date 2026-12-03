package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [OfflineQueueEntity::class, CachedProductEntity::class],
    version = 1,
    exportSchema = false
)
abstract class StockoraDatabase : RoomDatabase() {
    abstract fun stockoraDao(): StockoraDao

    companion object {
        @Volatile
        private var INSTANCE: StockoraDatabase? = null

        fun getInstance(context: Context): StockoraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StockoraDatabase::class.java,
                    "stockora_offline.db"
                ).fallbackToDestructiveMigration(dropAllTables = false)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
