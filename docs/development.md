# Testing the Android client

Build the development APK with JDK 21, the Android 35 SDK and the Gradle wrapper. Run `./gradlew testDebugUnitTest assembleDebug`. Debug keys are local to the build machine. An APK signed by a different key cannot update an existing installation. Uninstalling clears private local data.

A fresh installation opens a local profile. Use Connect to enter a trusted HTTPS origin and a personal account. For registration enter the invitation, save the enrollment key in an authenticator and submit the current TOTP code. See [server setup](https://github.com/yrmuq/hina-server/blob/dev/docs/development.md). Local and remote profiles remain separate. Switching to local does not revoke the server session.

The current data adapter uses Kotlin and SQLite. Android Keystore protects the encrypted profile payload. A background worker periodically synchronizes the active remote account. Timing is subject to Android scheduling, including reminders. This build has no Firebase or UnifiedPush registration or continuous background socket.

The ICS action previews VTODO imports by UID. Import covers dates, text, URL, completion and simple daily repetition. Times and alarms are omitted. Use small files. If a task conflicts, its local draft is saved separately. Use Save private copy to retain it as a new task. Unrelated tasks continue syncing. Images from the picker or camera preview are uploaded immediately on a remote profile, so an active connection is required. Attach only to the intended project. External links are displayed without automatic network requests.
