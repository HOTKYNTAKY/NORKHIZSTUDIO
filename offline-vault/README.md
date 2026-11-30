# گالری مخفی — independent Android prototype

An original Persian RTL local vault (Android 8+) with no INTERNET, biometric, store, analytics or storage permissions. Data is local AES-256-GCM encrypted with a per-vault key. New vaults use four-digit PIN plus device-bound Android Keystore secret; old password vaults remain readable using their original password. Screenshot blocking and disabled backup are enabled. **Not audited; never use as the only copy of irreplaceable media.**

## 0.5 features

- Separate photo and video tabs; multi-select JPEG and MP4 via Android document picker; up to 20 MB/image and 500 MB/video. Imports do not remove originals. Encrypted video files are streamed to private storage.
- Create named albums (album names are encrypted), browse each album's photos/videos, move selected media between albums. Existing 0.1–0.3 files stay at the root, under “همهٔ فایل‌ها”. This label means the root folder, **not an aggregate view** of all albums.
- Three-column photo grid and encrypted video preview frames generated during import when the source provider supports seeking. Full-screen MP4 playback with seek bar, play/pause and ±10-second jumps. Video playback uses Android's VideoView; codec support depends on the phone.
- Explicit unencrypted image/video export and permanent per-item/group deletion. The app locks on background, except for a short document picker session.

## Privacy and limitations

Android video playback requires seeking and cannot play a GCM CipherInputStream directly. A **plaintext temporary MP4** is written to the app's private no-backup directory while preparing/playing and deleted on leaving the screen, backgrounding, locking or restarting. If Android/device crashes, it remains until the app is next launched; forensic/device-level access may recover it. Export also uses a short-lived private plaintext temp file. Original media selected through the system picker remains in its original location, and export destinations are unencrypted. No PNG, album rename/delete, recycle bin, recovery, backup, or independent security/device testing. Album names cannot be restored without the vault key.

A four-digit PIN remains weak against a compromised device. Uninstalling or clearing app data destroys the vault/Keystore secret. Keep external backups; do **not uninstall** to install a new version.

## Signing / upgrades

Android in-place updates require the same application ID, a higher versionCode **and the same signing key**. CI debug signing keys from earlier builds were ephemeral and not retained, so this build CANNOT update 0.3/0.3.1 in place. Configure durable private release signing credentials and preserve them before promising future upgrades. Do not commit signing private keys. Debug APKs are test builds, not production releases.
