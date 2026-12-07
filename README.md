# DHIVA SPECTRA — Ultimate Network & Radio Intelligence

Native Android app (Kotlin, Jetpack Compose, Material 3, Room, DataStore). Offline-first, no account, no ads, no analytics.
Everything shown comes from real Android APIs or from lookups you explicitly allow. There is no demo or mock data.

> **Build status (honest):** this source was written without access to an Android SDK or the internet, so it has **not been compiled or run yet**.
> The first GitHub Actions run is the real test; expect to fix a few compile errors. See `docs/NOT_IMPLEMENTED.md` for what this version does not do.

## Build with GitHub Actions
1. Create a repository and push this folder to `main` (do not commit keystores).
2. Open **Actions → Android Build**. It runs on every push to `main`, every pull request, and manually via **Run workflow**.
3. It runs `lintDebug`, `testDebugUnitTest`, then `assembleDebug`, and uploads **dhiva-spectra-debug-apk**.
4. Download: open the finished run → **Artifacts** → `dhiva-spectra-debug-apk` → unzip → install `app-debug.apk` (allow "install unknown apps").
The workflow provisions Gradle 8.9 itself, so no `gradle-wrapper.jar` is required. (Optional: run `gradle wrapper` locally to add one for Android Studio.)

## Signed release APK (optional)
1. Make a keystore: `keytool -genkeypair -v -keystore release.jks -alias dhiva -keyalg RSA -keysize 2048 -validity 10000`
2. Encode it: `base64 -w0 release.jks` (macOS: `base64 -i release.jks`).
3. Repository **Settings → Secrets and variables → Actions**, add: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
4. Without these secrets the signed-release steps are skipped and the build still succeeds. Keep the keystore backed up safely; losing it means you cannot update the app.

## Create a GitHub Release
Push a version tag: `git tag v1.0.0 && git push origin v1.0.0`. The **Release** workflow tests, builds a signed APK and attaches `DHIVA-SPECTRA-v1.0.0.apk` to a GitHub Release. If signing secrets are missing, it warns and attaches nothing.
Update `versionName`/`versionCode` in `app/build.gradle.kts` before tagging.

## Local build
Android Studio (Koala or newer) → open this folder → Run. Or `gradle assembleDebug` with JDK 17 and the Android SDK (platform 34).

## Layout
Single Gradle module with separated packages (simpler and more stable than 15 modules):
`core` (models, parsing, analysis, permissions), `data` (Room, DataStore, repositories, report writer), `ui` (Compose screens and view models).
Tests: `app/src/test` (parsing, calculations, security rules, report export).

See also: `PRIVACY.md`, `docs/COMPATIBILITY.md`, `docs/NOT_IMPLEMENTED.md`.

## Development log
- v1.0.0: base app (unverified by me).
- Group 1: Wi-Fi QR scanner/generator, Wi-Fi heatmap, Room schema v2 (migration 1→2). New dependencies: CameraX 1.3.4, ML Kit barcode-scanning 17.3.0 (bundled, offline), ZXing core 3.5.3.
