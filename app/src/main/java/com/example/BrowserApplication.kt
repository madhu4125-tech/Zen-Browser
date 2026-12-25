package com.example

import android.app.Application
import com.example.data.BrowserDatabase
import com.example.data.BrowserRepository
import com.example.data.PreferencesRepository
import com.example.diagnostics.CrashLogManager
import com.example.downloads.FileDownloadManager
import com.example.downloads.VideoDownloadManager
import com.example.passwords.EncryptionManager
import com.example.passwords.PasswordRepository
import com.example.privacy.TrackerBlocker
import com.example.translation.TranslationManager

class BrowserApplication : Application() {

    lateinit var database: BrowserDatabase
        private set
    lateinit var preferencesRepository: PreferencesRepository
        private set
    lateinit var browserRepository: BrowserRepository
        private set
    lateinit var encryptionManager: EncryptionManager
        private set
    lateinit var passwordRepository: PasswordRepository
        private set
    lateinit var trackerBlocker: TrackerBlocker
        private set
    lateinit var translationManager: TranslationManager
        private set
    lateinit var fileDownloadManager: FileDownloadManager
        private set
    lateinit var videoDownloadManager: VideoDownloadManager
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogManager.install(this)
        database = BrowserDatabase.getInstance(this)
        preferencesRepository = PreferencesRepository(this)
        browserRepository = BrowserRepository(
            bookmarkDao = database.bookmarkDao(),
            historyDao = database.historyDao(),
            searchHistoryDao = database.searchHistoryDao(),
            downloadDao = database.downloadDao(),
            browserTabDao = database.browserTabDao()
        )
        encryptionManager = EncryptionManager()
        passwordRepository = PasswordRepository(database.passwordDao(), encryptionManager)
        trackerBlocker = TrackerBlocker.fromAssets(this)
        translationManager = TranslationManager()
        fileDownloadManager = FileDownloadManager(this, browserRepository)
        videoDownloadManager = VideoDownloadManager(fileDownloadManager)
    }

    override fun onTerminate() {
        super.onTerminate()
        translationManager.close()
    }
}
