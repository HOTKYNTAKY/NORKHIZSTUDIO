# گالری مخفی — original Android prototype

A small, independent Java Android app inspired by the idea of a private photo vault. **No third-party gallery source code is included here.** No Internet, biometric, billing, ad, analytics, cloud, or storage permissions are requested. Requires Android 8.0+.

## Implemented in 0.3

- Persian RTL dark glass/neon UI with higher-contrast login fields, 4-digit numeric PIN entry and confirmation for **new vaults**, settings, two accent colors, encrypted photo grid and incremental paging.
- Encrypted multi-JPEG import through Android's document picker, full-image viewing, single export (unencrypted), individual and long-press multi-selection deletion. Original files are never deleted by import.
- AES-256-GCM per image with unique random IVs and PBKDF2-HMAC-SHA256. New PIN vaults additionally use a random device-bound Android Keystore secret (pepper), making copied vault data alone insufficient to guess a 4-digit PIN. The app itself imposes increasing delays after five failed PINs. **A four-digit PIN is weak** against someone who controls an unlocked/compromised device; these measures are not a security guarantee.
- Existing v0.1/v0.2 password vaults still use their original long password; the app does **not** silently convert them to a weak PIN or re-encrypt their images.
- Screenshot blocking, disabled Android backup and automatic lock when leaving the app, except while the system document picker is open (a picker session older than two minutes is locked when returning).

## Important limitations

**Experimental: do not put irreplaceable media into this app.** No video playback/import, PNG, albums, encrypted backups, forgotten-PIN recovery, or security audit. Video is explicitly marked unavailable. The viewer reads at most 20 MB of decrypted JPEG into memory and does not write previews to disk. Exports through the Android document picker are **unencrypted**. Keep original photos until import and export work on your phone. Removing/reinstalling the app destroys the device Keystore key; new PIN vaults become unreadable. In particular, CI-generated debug APKs can be signed with a *different debug key on each build*, so installing an update over a previous test APK can fail. Export your test photos before uninstalling; never rely on a test APK as a backup.

## Build

With Android SDK platform 35, JDK 17 and access to Google Maven / Gradle: `./gradlew :app:assembleDebug` in this directory. Output: `app/build/outputs/apk/debug/app-debug.apk`. The CI artifact is a debug-signed test build, not a production release. The earlier third-party-based prototype in `../android-gallery` is unrelated and not used by this app.

### Update signing

Android updates require the SAME application ID AND the SAME signing certificate, plus a higher version code. The CI debug signing key used for 0.3 was ephemeral and its private key was not retained: **0.3.1 cannot update 0.3 in place**. Do not uninstall an existing vault just to install a new test build. To distribute updatable builds, configure a durable, privately backed-up release keystore and CI secrets (never commit a private signing key); until this is done, the test APK must not be presented as an in-place update. The Keystore PIN secret itself is only lost on uninstall/app-data removal, not on a correctly signed in-place update.
