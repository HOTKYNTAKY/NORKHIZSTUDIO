# گالری مخفی — original offline Android MVP

A small, independent Java Android app inspired by the idea of a private photo vault. **No third-party gallery source code is included here.** No Internet, biometric, billing, ad, analytics, cloud, or storage permissions are requested. Requires Android 8.0+.

Features: Persian UI with a brief `@CACTUSNETT` welcome, password-only access, JPEG import through Android's document picker, AES-256-GCM encrypted local storage, full-image view, explicit unencrypted export and permanent deletion. Each photo uses a random GCM nonce; the vault key is derived using PBKDF2-HMAC-SHA256 with a random per-vault salt. The app disables Android backup and screenshots.

Build using Android SDK platform 35, JDK 17 and network access to Google Maven / Gradle distribution: `./gradlew :app:assembleDebug` in this directory. Output is `app/build/outputs/apk/debug/app-debug.apk`. Debug APK is signed with the build machine's debug key, not suitable as a production release.

**Early prototype; do not put irreplaceable photos in it.** It does not support videos, PNG, bulk import, albums, thumbnails, vault migration or recovery of a lost password. The viewer reads up to 20 MB of decrypted JPEG into memory; it never writes decrypted previews to disk. The Android document picker and export destination are separate system components; exported images are unencrypted. A malicious/inaccessible provider can fail during import. Do not delete the original JPEG until import AND export have been tested on your device. No device testing or independent security audit has been completed. The previous third-party based prototype in `../android-gallery` is a separate project and is not used by this app.
