# Releasing NoteRead

A release is one push to `main` with a new `versionName`. The **Release** workflow then builds the Windows
installer and the signed Android app, creates the tag and the GitHub release, and uploads the bundle to
Google Play's internal testing track once that is set up.

Without the signing key the release has only the Windows installer. To add Android later, set the secrets below and
run the workflow on the tag: Actions > Release > Run workflow > choose the tag, for example `v1.0.0`.

## App facts

| | |
|---|---|
| Name | NoteRead on the phone, "NoteRead: Notepad & Ebooks" in the store |
| Package name | `com.redbrickdev.NoteRead` (permanent once uploaded) |
| Version | `versionCode` / `versionName` in `androidApp/build.gradle.kts` |
| Target SDK | 37 (new apps need 36 since 31 August 2026) |
| Min SDK | 24 (Android 7.0) |
| Permissions | internet, network state, foreground service (media playback), wake lock |
| Privacy policy URL | https://nikhil914.github.io/noteread/privacy/ (source: the nikhil914.github.io repository) |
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

1. Raise `versionCode` by one and set `versionName` in `androidApp/build.gradle.kts`. Set the same version as
   `packageVersion` in `desktopApp/build.gradle.kts`.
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

- Create the app in Play Console. This registers the package name to the account, so it also shows at once if
  someone else has it. Then upload the first bundle by hand. It is on the GitHub release.
- Users and permissions > the service account > App permissions: NoteRead, "Release apps to testing tracks".
- A personal developer account made after 13 November 2023 needs a closed test with 12 testers for 14 days
  before production.

## Google Play

[google-play-checklist.md](google-play-checklist.md) has every step in Play Console with the text to paste,
[google-play-app-content.md](google-play-app-content.md) the reasons for each answer, and
[google-play-testing.md](google-play-testing.md) the texts for testers and the production application.

## Microsoft Store

The Windows part of the workflow also makes the package for the Microsoft Store, as the artifact `store-windows`. It is
uploaded by hand. [microsoft-store/checklist.md](microsoft-store/checklist.md) has every step and text.

## Store images

All are PNG without transparency, except the icon, which has to be 32-bit.

| Image | Size |
|---|---|
| Icon | 512 x 512 |
| Feature graphic | 1024 x 500 |
| Phone screenshots (8) | 1080 x 1920 |

Tablet screenshots are optional.
