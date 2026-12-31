package com.atcmanager.app.registry

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [DeviceEntity::class], version = 4, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao

    companion object {
        private val ADD_DEVICE_INFO = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (column in listOf("hardwareRevision", "firmwareRevision", "softwareRevision", "runningFirmware")) {
                    db.execSQL("ALTER TABLE devices ADD COLUMN $column TEXT")
                }
                db.execSQL("ALTER TABLE devices ADD COLUMN infoReadEpochMs INTEGER")
            }
        }

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "atc-manager.db")
                .addMigrations(ADD_DEVICE_INFO)
                // Newer versions hold the names the user gave the sensors: those need a real migration.
                .fallbackToDestructiveMigrationFrom(1, 2)
                .build().also { instance = it }
        }
    }
}
