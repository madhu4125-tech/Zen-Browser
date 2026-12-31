package app.zenbrowser.android

import android.app.Application
import app.zenbrowser.android.data.BrowserDatabase
import app.zenbrowser.android.data.BrowserRepository
import app.zenbrowser.android.data.PreferencesRepository
import app.zenbrowser.android.diagnostics.CrashLogManager
import app.zenbrowser.android.downloads.FileDownloadManager
import app.zenbrowser.android.downloads.HlsDownloader
import app.zenbrowser.android.downloads.VideoDownloadManager
import app.zenbrowser.android.downloads.YtDlpDownloader
import app.zenbrowser.android.passwords.EncryptionManager
import app.zenbrowser.android.passwords.PasswordRepository
import app.zenbrowser.android.privacy.TrackerBlocker
import app.zenbrowser.android.translation.TranslationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BrowserApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
    lateinit var hlsDownloader: HlsDownloader
        private set
    lateinit var ytDlpDownloader: YtDlpDownloader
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
        encryptionManager = EncryptionManager(this)
        passwordRepository = PasswordRepository(database.passwordDao(), encryptionManager)
        // Start with the small in-memory fallback set, then load the full asset list off the main thread.
        trackerBlocker = TrackerBlocker()
        appScope.launch {
            val loaded = TrackerBlocker.loadFromAssets(this@BrowserApplication)
            trackerBlocker.updateDomains(loaded)
            app.zenbrowser.android.downloads.VideoHosts.loadFromAssets(this@BrowserApplication)
            app.zenbrowser.android.updater.GitHubUpdater.cleanStaleUpdateApks(this@BrowserApplication)
        }
        translationManager = TranslationManager()
        fileDownloadManager = FileDownloadManager(this, browserRepository)
        hlsDownloader = HlsDownloader(this, browserRepository)
        // yt-dlp is initialised lazily on first use, so it adds nothing to app startup time.
        ytDlpDownloader = YtDlpDownloader(this, browserRepository)
        videoDownloadManager = VideoDownloadManager(fileDownloadManager, hlsDownloader, ytDlpDownloader)
    }

    override fun onTerminate() {
        super.onTerminate()
        translationManager.close()
    }
}
