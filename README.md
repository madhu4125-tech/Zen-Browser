# Zen Browser

A native Kotlin + Jetpack Compose Android browser (`app.zenbrowser.android`) built around a **Minimal / Zen + Editorial / Reading-first** design philosophy. Browsing data, bookmarks, history, downloads, and encrypted passwords are stored locally on your device with no ads and no cloud account synchronization.

> **Customizable Wordmark:** You can rename the launcher label in `app/src/main/res/values/strings.xml` and adjust the home screen wordmark in `app/src/main/java/app/zenbrowser/android/AppConfig.kt` (or directly in **Settings → Appearance**).

> **Upgrade Note (`applicationId` Change):** The package ID was finalized to `app.zenbrowser.android`. If you are upgrading from an earlier preview install (`com.aistudio.zenbrowser.kvrqmx`), Android treats them as separate apps—export an encrypted vault backup first, install the new release, and restore your backup.

---

## Core Features

- **Editorial Home & Floating Navigation:** Warm ivory light theme and muted low-glare charcoal dark theme following Android system settings. Bundled local typography (`Newsreader`, `Inter`, `JetBrains Mono`). Five one-handed destinations: *Home*, *Browse*, *Tabs*, *Downloads*, *More*.
- **Android System WebView Engine:** Uses OkHttp `HttpUrl` parsing for safe URL resolution, supports `localhost`, handles backslash normalization correctly, and avoids treating bare filenames (such as `file.txt` or `node.js`) as domains. Selectable search engine in **Settings → Search** (DuckDuckGo, Brave, Startpage, Google). Includes LRU WebView pooling with `saveState`/`restoreState` history preservation and `MutableContextWrapper` context swapping to prevent Activity leaks.
- **Private (Incognito) Tabs:** Separate non-persisted tab list with no history or search-history writes, third-party cookies and WebView cache disabled, `FLAG_SECURE` enabled while active, and automatic cookie/storage/cache clearing when the last private tab closes.
- **Privacy & Tracker Blocking:** Blocks third-party cookies while keeping first-party sessions working. Loads an expanded local tracker domain list (`app/src/main/assets/tracker_domains.txt`) asynchronously off the main thread using strict label-boundary hostname matching, WebView Safe Browsing, release remote-debugging lock, and strict SSL certificate rejection.
- **Web Uploads, Fullscreen Video & Permissions:** Supports `<input type="file">` via system pickers (zero broad storage permissions) and fullscreen HTML5 video playback (`onShowCustomView`/`onHideCustomView`). Web permission requests (camera/microphone/DRM) are denied by default.
- **Automatic On-Device Translation & Reading Mode:** Uses Google ML Kit Language Identification & Translation with an origin-validated `WebViewCompat.addWebMessageListener` bridge (no `@JavascriptInterface`) and per-tab translation jobs. Reading Mode offers adjustable serif typography, line spacing, warm sepia paper toggle, and integrated translation.
- **Unified Download Manager & HLS Video Downloader:** Uses Android `DownloadManager` with `Cookie` (disabled for private tabs) and `Referer` header forwarding, scoped storage `Downloads/` integration, and strict `content://` URI enforcement when opening or sharing files (never falls back to `file://`). YouTube video pages are resolved on-device with a bundled yt-dlp engine (quality choice or MP3 audio, saved to `Downloads/` and listed in the Downloads screen). Direct videos (MP4, WebM, 3GP, M4V, MOV) download directly; unencrypted HLS (`.m3u8`) playlists are downloaded segment-by-segment and merged locally (up to 1000 segments / 500 MB), while encrypted HLS (`#EXT-X-KEY`), `blob:` URLs, and DRM streams are refused.
- **Hardware-Backed Biometric Password Vault:** Uses a Keystore-protected AES-256-GCM key (`setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`, StrongBox when available) and `BIOMETRIC_STRONG` with `BiometricPrompt.CryptoObject` on every reveal, copy, autofill, save, import, or export. Enforces duplicate `(origin, username)` checks, preserves `createdAt` on updates, derives `origin` from sanitized URLs during backup restore, and restricts `AutofillService` `webDomain` handling to an allowlist of known browsers. Includes an RFC-4180 **Chrome CSV importer** with duplicate preview and 10 MB safety limit.
- **Local Crash Logs:** Uncaught exceptions are saved strictly on-device (up to 20 reports) and are never uploaded automatically. URLs and email addresses found in exception messages or stack traces are redacted before writing or sharing.

---

## Network & Privacy Disclosures

While this app contains no advertising SDKs, no third-party analytics SDKs, and no cloud account sync, several features do make network calls:
- **Selected Search Engine:** Queries typed in the address bar are sent directly to your chosen engine (DuckDuckGo, Brave, Startpage, or Google).
- **Google ML Kit:** Downloading on-device translation models and ML Kit's built-in diagnostics make network requests to Google services.
- **Safe Browsing:** When enabled in Android System WebView, Safe Browsing checks URLs against threat lists.
- **Websites You Visit:** First-party tracking, browser fingerprinting, server logs, and ISP visibility remain outside local tracker-blocking control.

---

## GitHub Actions & GitHub Releases Pipeline

This project distributes APKs **exclusively through GitHub Releases** (never GitHub Actions Artifacts).

All GitHub Actions in `.github/workflows/android-release.yml` are pinned by full commit SHA and include a Gradle wrapper validation step.

- **Tag pushes (`v*`):** Fail loudly if `KEYSTORE_BASE64`, `STORE_PASSWORD`, or `KEY_PASSWORD` secrets are missing.
- **Manual dispatch without secrets:** Publishes with `--prerelease` and a prominent warning in the release notes.

### Create a Release

```bash
git tag v1.2.0
git push origin v1.2.0
```

### Configure Release Signing Secrets

In **Settings → Secrets and variables → Actions**, add:

| Secret | Description |
|---|---|
| `KEYSTORE_BASE64` | Base64-encoded contents of your `.jks` upload keystore (`-alias upload`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for the `upload` alias |

Never commit `.jks`, `.keystore`, `keystore.properties`, or `debug.keystore.base64` files into the repository (all are excluded via `.gitignore`).

---

## Project Structure

```
app/src/main/
  assets/tracker_domains.txt         # Expanded local tracker blocklist (loaded off main thread)
  java/app/zenbrowser/android/
    AppConfig.kt                     # Brand wordmark, SearchEngine enum, constants
    BrowserApplication.kt            # Manual constructor-injected dependencies
    BrowserViewModel.kt              # Slim coordinator ViewModel
    MainActivity.kt                  # FragmentActivity + edge-to-edge Compose host
    browser/                         # SearchHandler (OkHttp HttpUrl), TabManager, BrowserWebViewPool
    controllers/                     # TabsController, TranslationController, DownloadsController, VaultController
    data/                            # Room entities, DAOs, BrowserDatabase (exportSchema=true), DataStore
    diagnostics/                     # CrashLogManager (URL/email redaction)
    downloads/                       # FileDownloadManager, HlsDownloader, YtDlpDownloader, VideoDetector, PlatformVideoSupport, VideoDownloadManager
    passwords/                       # EncryptionManager, BiometricAuthManager, PasswordRepository, ChromeCsvImporter, BrowserAutofillService, AutofillAuthActivity
    privacy/                         # TrackerBlocker, PrivacyManager
    translation/                     # TranslationManager, TranslationBridge (WebMessageListener), PageTranslator
    ui/                              # Editorial Compose screens & theme
```

---

## Known Limitations

- **On-device Translation:** Cross-origin `<iframe>` elements, `<canvas>` rendering, text embedded in images, and certain dynamic apps cannot be translated automatically.
- **HLS & Video Downloader:** YouTube single-video links (via yt-dlp; may break when YouTube changes, the engine updates itself once and retries), direct files (`MP4`, `WebM`, `3GP`, `M4V`, `MOV`) and unencrypted `M3U8` playlists are supported. Only download content you own or are authorized to save. Encrypted HLS (`#EXT-X-KEY`), `blob:` URLs, DRM-protected streams, and paywalls are never bypassed.
- **Vault Biometric Invalidation:** Because `setInvalidatedByBiometricEnrollment(true)` is enabled, adding or removing a biometric credential in Android Settings invalidates the Keystore key. Keep an encrypted backup passphrase file in a safe place.
- **Clipboard Clearing:** Background clipboard clearing is best-effort due to Android OS restrictions; copied passwords are marked `IS_SENSITIVE` on Android 13+.
- **Chrome CSV Import:** Exported Chrome CSV files are plaintext. Delete the exported CSV immediately after importing into the vault.
- **AutofillService:** Must be manually enabled in Android Settings (*System → Languages & input → Autofill service*).

---

## Running Unit Tests

```bash
./gradlew :app:testDebugUnitTest
```

Unit tests cover:
- `BrowserAutofillParserTest`: HTML `type=password`, `autofillHints`, masked `InputType` detection, first-match-wins semantics, browser package allowlist.
- `SearchHandlerTest`: OkHttp `HttpUrl` parsing, `https://evil.com\@google.com/` backslash handling, `localhost`, filename-extension rejection (`file.txt`, `node.js`), selectable search engines, scheme blocking, exact-origin matching.
- `TrackerBlockerTest`: label-boundary matching, first-party allowlisting, subdomain spoofing, and `https://evil.com\@google.com/`.
- `PasswordRepositoryTest`: duplicate `(origin, username)` conflict rejection, `createdAt` preservation on updates, backup restore ignoring JSON `origin` field.
- `FileDownloadManagerTest`: filename sanitization and path traversal neutralization.
- `TabManagerTest`: standard/incognito separation, non-persistence of private tabs, callback on last private tab close.
- `HlsPlaylistParserTest`: media/master playlist parsing, relative URL resolution, refusal of `#EXT-X-KEY` encrypted streams.
- `CrashLogRedactionTest`: redaction of HTTP(S) URLs and email addresses from messages and stack traces.
- `DatabaseMigrationTest`: Room schema export verification scaffold.
- `ChromeCsvImporterTest`: RFC-4180 quoted fields, duplicate detection, and buffer clearing.
- `EncryptionAndVideoTest`: PBKDF2 backup envelope, password generator, direct/blob/DRM/HLS video filtering.
- `PlatformVideoSupportTest`: YouTube URL canonicalization and rejection rules, yt-dlp progress-size parsing, quality presets.
