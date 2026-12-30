package app.zenbrowser.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookmarkEntity::class,
        HistoryEntity::class,
        SearchHistoryEntity::class,
        PasswordEntity::class,
        DownloadEntity::class,
        BrowserTabEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun passwordDao(): PasswordDao
    abstract fun downloadDao(): DownloadDao
    abstract fun browserTabDao(): BrowserTabDao

    companion object {
        internal const val DB_NAME = "browser_local.db"

        @Volatile
        private var INSTANCE: BrowserDatabase? = null

        // Placeholder array ready for future non-destructive schema migrations
        internal val MIGRATIONS = emptyArray<Migration>()

        fun getInstance(context: Context): BrowserDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BrowserDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(*MIGRATIONS)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
