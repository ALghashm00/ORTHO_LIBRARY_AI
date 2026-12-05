package com.ortho.library.ai.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.ortho.library.ai.model.ModelDao
import com.ortho.library.ai.model.ModelEntity

@Database(
    entities = [
        BookEntity::class,
        ImportJobEntity::class,
        CollectionEntity::class,
        TagEntity::class,
        BookTagEntity::class,
        ChunkEntity::class,
        ChunkFtsEntity::class,
        ModelEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class OrthoDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun importJobDao(): ImportJobDao
    abstract fun chunkDao(): ChunkDao
    abstract fun modelDao(): ModelDao
    abstract fun libraryDao(): LibraryDao

    companion object {
        @Volatile
        private var INSTANCE: OrthoDatabase? = null

        fun get(context: Context): OrthoDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room
                    .databaseBuilder(context.applicationContext, OrthoDatabase::class.java, "ortho_library.db")
                    .addMigrations(*DatabaseMigrations.ALL_MIGRATIONS.toTypedArray())
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
