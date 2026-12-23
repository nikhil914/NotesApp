# Releasing Notepad

A release is one push to `main` with a new `versionName`. The **Android release** workflow then builds the
signed app, creates the tag and the GitHub release (APK, bundle and R8 mapping), and uploads the bundle to
Google Play's internal testing track once that is set up.

## App facts

| | |
|---|---|
| Package name | `dev.nikhil.notepad` (permanent once uploaded) |
| Version | `versionCode` / `versionName` in `androidApp/build.gradle.kts` |
| Target SDK | 37 |
| Min SDK | 24 (Android 7.0) |
| Permissions | internet, foreground service (media playback), wake lock |
| Privacy policy URL | https://nikhil914.github.io/notepad/privacy/ (source: the nikhil914.github.io repository) |
| Store listing | `fastlane/metadata/android/en-US/` |

## Signing key

```
keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
```

Keep `upload.jks` and its password out of the repository, and back them up. The APK on GitHub is signed with
this key, so if it is lost, people who installed that APK can not update. Google Play signs with its own key,
and there the upload key can be reset.

Add four repository secrets (Settings > Secrets and variables > Actions):

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | `base64 -w0 upload.jks` (macOS: `base64 -i upload.jks`) |
| `RELEASE_KEYSTORE_PASSWORD` | keystore password |
| `RELEASE_KEY_ALIAS` | key alias, e.g. `upload` |
| `RELEASE_KEY_PASSWORD` | key password |

To sign locally, put the same values in `~/.gradle/gradle.properties` as `notepad.keystore` (a path),
`notepad.keystore_password`, `notepad.key_alias` and `notepad.key_password`, and run
`./gradlew :androidApp:bundleRelease`.

## Making a release

1. Raise `versionCode` by one and set `versionName` in `androidApp/build.gradle.kts`.
2. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, 500 characters at most.
3. Merge to `main`. Merges that keep the version skip the build.

Someone who installed the APK from GitHub has to uninstall it before installing from Google Play, and the
other way round, because the two are signed with different keys. Uninstalling deletes unsaved text.

## Google Play upload

The upload signs in with Workload Identity Federation, so no key file is stored. It uses the shared Google
Cloud setup: project `micromind-516917` (number `874414672628`), pool `github`, service account
`play-upload@micromind-516917.iam.gserviceaccount.com`, and a provider for this repository.

| Repository variable | Value |
|---|---|
| `GCP_WORKLOAD_IDENTITY_PROVIDER` | `projects/874414672628/locations/global/workloadIdentityPools/github/providers/<provider>` |
| `PLAY_SERVICE_ACCOUNT` | `play-upload@micromind-516917.iam.gserviceaccount.com` |
| `PLAY_RELEASE_STATUS` | `draft` until the app has been rolled out on any track, then remove it |

Without the first two the workflow skips Google Play. Also needed:

- Create the app in Play Console and upload the first bundle by hand. It is on the GitHub release.
- Users and permissions > the service account > App permissions: Notepad, "Release apps to testing tracks".
- A personal developer account made after 13 November 2023 needs a closed test with 12 testers for 14 days
  before production.

## Play Console answers

**Data safety.** The developer receives no data. With their own key, a user can have ElevenLabs read a text,
which sends that text to ElevenLabs.

- Collects or shares required data types: **Yes**
- Files and docs: collected, not shared (the user starts it), optional, purpose App functionality
- Encrypted in transit: **Yes**
- Way to ask for deletion: **No** (the developer holds nothing)

**Foreground service.** Type media playback. The app reads a book or note aloud, and the sound goes on with the
screen off, with controls in the notification. The user starts and stops it. Play asks for a link to a short video of this.

**Content rating.** Category: all other app types. Every question: **No**.

**Other declarations.** Ads: no. App access: everything works without an account. Target audience: 13 and older.
News, government, financial, health: no. Category: Productivity.
