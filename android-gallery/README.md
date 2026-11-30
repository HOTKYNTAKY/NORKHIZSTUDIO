# گالری مخفی — Android source (work in progress)

This directory is an independent Android application variant based on Photok, upstream commit `cc9f687807aec3040211ed9d39c9b7748437a5e0`. Build the **foss** distribution only (for example `./gradlew :app:assembleFossDebug`). The `play` flavor remains in source for now and must not be distributed as this product.

Current changes: distinct application ID `net.cactusnett.hidden.gallery`; Persian launcher label; a separate brief launcher credit screen; INTERNET permission removed from the merged manifest via `tools:node="remove"`. The launcher credit is not displayed for share intents or the stealth launcher. No permissions are requested by the credit activity.

**Not complete / not validated:** This is not yet a fully Persian translation, and biometric options and networking/telemetry code still exist in upstream. Removing the INTERNET permission prevents the app itself from opening network connections through Android's normal socket APIs, but network-dependent screens and services still need removal or safe offline handling. No APK has been built or tested on a device; do not use this version for irreplaceable media. A clean Android SDK, JDK, Gradle dependency access, a build, instrumentation checks and device testing are needed before release.

Upstream code remains under Apache License 2.0; keep `LICENSE` and original source notices. Modifications are not endorsed by upstream. Do not remove the legal notices from a distribution.
