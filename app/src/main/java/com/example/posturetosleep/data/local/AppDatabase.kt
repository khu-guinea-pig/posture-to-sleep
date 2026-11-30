package com.example.posturetosleep.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * 폰 안의 로컬 DB. 스키마를 바꾸면 version을 올리고 마이그레이션을 추가한다
 * (`app/schemas/`의 스키마 JSON을 함께 커밋). 파괴적 마이그레이션 대체(fallback)는 쓰지 않는다.
 */
@Database(
    entities = [
        SensorSampleEntity::class,
        EventEntity::class,
        SessionEntity::class,
        PhaseCacheEntity::class,
        SelectedTargetEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sensorSampleDao(): SensorSampleDao
    abstract fun eventDao(): EventDao
    abstract fun sessionDao(): SessionDao
    abstract fun phaseCacheDao(): PhaseCacheDao
    abstract fun selectedTargetDao(): SelectedTargetDao

    companion object {
        const val NAME = "posture_to_sleep.db"

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, NAME)
                // 마이그레이션이 생기면 여기에 .addMigrations(...)를 추가한다.
                .build()

        @Volatile
        private var instance: AppDatabase? = null

        /** 앱 전체에서 하나의 인스턴스를 공유한다(서비스, 화면, 수신기가 같은 DB를 쓴다). */
        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) { instance ?: create(context).also { instance = it } }
    }
}
