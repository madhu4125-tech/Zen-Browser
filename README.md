# Zen Browser

A native Kotlin + Jetpack Compose privacy-first Android browser built around a **Minimal / Zen + Editorial / Reading-first** design philosophy. All browsing data, bookmarks, history, downloads, and encrypted passwords remain strictly local on your device with zero analytics, zero ads, and zero cloud synchronization.

> **Customizable Wordmark:** You can rename the launcher label in `app/src/main/res/values/strings.xml` and adjust the home screen wordmark in `app/src/main/java/com/example/AppConfig.kt` (or directly in **Settings → Appearance**).

---

## Core Features

- **Editorial Home & Floating Navigation:** Warm ivory light theme and muted low-glare charcoal dark theme following Android system settings. Bundled local typography (`Newsreader`, `Inter`, `JetBrains Mono`). Five one-handed destinations: *Home*, *Browse*, *Tabs*, *Downloads*, *More*.
- **Android System WebView Engine:** Fast Google Search and direct URL resolution (defaults bare domains to HTTPS), compact vertical tab list (no thumbnail grid), LRU WebView pooling for low memory usage, desktop site toggle, and tab restoration.
- **Privacy & Tracker Blocking:** Blocks third-party cookies while keeping first-party sessions working. Includes a curated local tracker domain list (`app/src/main/assets/tracker_domains.txt`) using strict label-boundary hostname matching, real per-tab blocked counts, WebView Safe Browsing, release remote-debugging lock, and strict SSL certificate rejection.
- **Automatic On-Device Translation:** Uses Google ML Kit Language Identification & Translation directly on the device. Skips English pages automatically, downloads language models on demand, handles dynamic mutations, excludes scripts/code/inputs, and provides instant **View Original** restoration.
- **Reading Mode:** Distraction-free serif reading view with adjustable text size, line spacing, warm sepia paper toggle, estimated read time, and integrated translation.
- **Unified Download Manager & Video Downloader:** Uses Android `DownloadManager` with scoped storage `Downloads/` integration for files and direct videos. Includes Share & Retry actions, passive detection of accessible direct videos (MP4, WebM, 3GP, M4V, MOV, unencrypted M3U8), and a manual URL inspector with ranged-GET fallback for CDNs blocking `HEAD`. Never downloads automatically without confirmation and never bypasses DRM.
- **Biometric Password Vault:** Android Keystore AES-256-GCM encryption in Room (`allowBackup="false"` and excluded from cloud/device backup), `FLAG_SECURE` screenshot/recents protection while open, and fresh biometric verification on **every** reveal, copy, autofill, and export action. Includes a `SecureRandom` password generator, metadata-only editing, delete confirmation, active-tab "Save login" shortcut, optional system `AutofillService`, encrypted PBKDF2 backup/restore with strict parameter validation, and an RFC-4180 **Chrome CSV importer** with duplicate preview, 10 MB safety limit, and immediate memory buffer wiping.

---

## GitHub Actions & GitHub Releases Pipeline

This project distributes APKs **exclusively through GitHub Releases** (never GitHub Actions Artifacts).

### 1. Create a Release

Push your changes to GitHub, then push a semantic version tag:

```bash
git tag v1.2.0
git push origin v1.2.0
```

GitHub Actions (`.github/workflows/android-release.yml`) automatically:
1. Checks out the repository and configures JDK 21 + Android SDK.
2. Provisions `debug.keystore` for CI tests (and fallback builds if signing secrets are not yet set).
3. Runs unit tests (`./gradlew :app:testDebugUnitTest`).
4. Builds a minified, resource-shrunk, ARM-targeted signed release APK (when signing secrets are set) or a clearly labeled debug APK fallback.
5. Publishes a GitHub Release for the tag with generated release notes, file size, and SHA-256 checksum.
6. Attaches the APK directly under **Releases → v1.2.0 → Assets**.

### 2. Configure Release Signing Secrets

In your GitHub repository go to **Settings → Secrets and variables → Actions** and add:

| Secret | Description |
|---|---|
| `KEYSTORE_BASE64` | Base64-encoded contents of your `.jks` upload keystore (created with `-alias upload`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for the `upload` alias |

Never commit `.jks` files or passwords into the repository.

To generate a keystore once on any machine with JDK installed:

```bash
keytool -genkeypair -v -keystore my-upload-key.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 my-upload-key.jks
```

---

## Project Structure

```
app/src/main/
  assets/tracker_domains.txt         # Editable local tracker blocklist
  java/com/example/
    AppConfig.kt                     # Configurable brand placeholder & constants
    BrowserApplication.kt            # Manual constructor-injected dependencies
    BrowserViewModel.kt              # Unified MVVM state & lifecycle controller
    MainActivity.kt                  # FragmentActivity + edge-to-edge Compose host
    browser/                         # SearchHandler, TabManager, BrowserWebViewPool
    data/                            # Room entities, DAOs, BrowserDatabase, DataStore
    downloads/                       # FileDownloadManager, VideoDetector, VideoDownloadManager
    passwords/                       # EncryptionManager, BiometricAuthManager, PasswordRepository, ChromeCsvImporter, BrowserAutofillService, AutofillAuthActivity
    privacy/                         # TrackerBlocker, PrivacyManager
    translation/                     # TranslationManager, TranslationBridge, PageTranslator
    ui/                              # Editorial Compose screens & theme
```

---

## Security & Known Limitations

- **On-device Translation:** Cross-origin `<iframe>` elements, `<canvas>` rendering, text embedded in images, and certain heavily obfuscated dynamic web apps cannot be read or translated automatically.
- **Video Downloader:** Only accessible direct files (`MP4`, `WebM`, `3GP`, `M4V`, `MOV`) and unencrypted `M3U8` playlists are supported. `blob:` URLs, DRM-protected content (Widevine/PlayReady/FairPlay), subscription paywalls, and authenticated media cannot and will not be bypassed.
- **Privacy Reality:** No browser provides complete anonymity. First-party tracking, browser fingerprinting, website server logs, ISP metadata, and Google Search queries remain outside this app's local tracker-blocking control.
- **Clipboard Clearing:** Background clipboard clearing is best-effort due to modern Android OS clipboard access restrictions; copied passwords are marked `IS_SENSITIVE` on Android 13+.
- **Chrome CSV Import:** Exported Chrome CSV files are plaintext. Always delete the exported CSV immediately after importing into the vault.
- **AutofillService:** Must be manually enabled in Android Settings (*System → Languages & input → Autofill service*).

---

## Running Unit Tests

```bash
./gradlew :app:testDebugUnitTest
```

Unit tests cover:
- `TrackerBlockerTest`: label-boundary matching, first-party allowlisting, false-positive prevention.
- `SearchHandlerTest`: Google Search query encoding, HTTPS defaulting, unsafe scheme blocking, strict exact-origin matching.
- `ChromeCsvImporterTest`: RFC-4180 quoted fields, escaped quotes, duplicate detection, plaintext buffer wiping.
- `EncryptionAndVideoTest`: AES-256-GCM random-IV round-trip, PBKDF2 backup envelope, password generator, direct/blob/DRM video filtering.
