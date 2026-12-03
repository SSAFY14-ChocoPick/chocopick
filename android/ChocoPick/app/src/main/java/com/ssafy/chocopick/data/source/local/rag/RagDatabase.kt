package com.ssafy.chocopick.data.source.local.rag

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ProductDocEntity::class], version = 1, exportSchema = false)
abstract class RagDatabase : RoomDatabase() {

    abstract fun productDocDao(): ProductDocDao

    companion object {
        @Volatile private var instance: RagDatabase? = null

        fun get(context: Context): RagDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RagDatabase::class.java,
                    "rag.db"
                )
                    // 벡터는 언제든 다시 계산할 수 있는 캐시라서 스키마가 바뀌면 지우고 다시 만든다
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}
