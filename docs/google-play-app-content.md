# Google Play: App content answers

For version 1.1.2 (versionCode 4). Each answer names the file or library that proves it. The forms are under
Play Console > Policy and programs > App content. Google can reword a form; then the reason column still holds.

## Data safety

What leaves the device, and when:

| Data | When | Goes to | Proof |
|---|---|---|---|
| Text being read aloud, and the user's own key | only after the user saves a key and picks such a voice | ElevenLabs | `feature/narrator/.../ElevenLabs.kt`, asked for in `VoicesDialog.kt` (`OnlineKey`) |
| Device model, app version, speed, errors, languages, an installation ID | from the first time Translate is opened | Google | ML Kit `translate` and `language-id`, started by `MlKitEngine.start()`; [Google's list](https://developers.google.com/ml-kit/android-data-disclosure) |
| A page address the user enters or shares | when the page is opened | that website | `feature/reader/.../UrlWebSource.kt` |
| Nothing but the download request | when voices or a language are downloaded | GitHub, Google | `SupertonicPack.kt`, ML Kit |

Translated text stays on the device. The developer receives nothing: the app has no server, and no library for
analytics, ads or crash reports (`gradle/libs.versions.toml`).

| Question | Answer | Why |
|---|---|---|
| Does your app collect or share any of the required user data types? | **Yes** | Google counts data sent by libraries, and "collect" means leaving the device |
| Is all of the user data collected by your app encrypted in transit? | **Yes** | `ElevenLabs.kt` uses `https://`, ML Kit states HTTPS, and Android blocks unencrypted traffic for apps with this target SDK |
| Account creation | **My app does not allow users to create an account** | there is no sign-in code |
| Do you provide a way for users to request that their data is deleted? | **No** | the developer holds nothing to delete |

Data types to tick, each one **Collected**, not shared, **not** processed ephemerally, and **optional** ("Users can choose"):

| Data type | Purpose | Source |
|---|---|---|
| Files and docs > Files and docs | App functionality | online voices: a book is a document |
| App activity > Other user-generated content | App functionality | online voices: a note is Google's own example of this type |
| App info and performance > Diagnostics | Analytics | ML Kit |
| Device or other IDs > Device or other IDs | Analytics | ML Kit |

Not ticked, with the reason:

- **Shared**: the user starts the online voice by saving a key under a notice that says what is sent, which Google
  exempts from "sharing". ML Kit says it does not pass its data to third parties.
- **Web browsing history**: the app asks the website the user named and nobody else. It does not report addresses.
- **Crash logs, location, contacts, personal info, photos, audio, financial data**: no such code or permission.

### With sync

The answers above are for versions without sync. The first version that is built with a [sync server](sync-setup.md) needs these changes:

| Question | Answer | Why |
|---|---|---|
| Account creation | **OAuth** | "Sign in with Google" in `SyncAccountDialog` makes an account on the server |
| Link for deleting the account | the address of the Amplify site | `server/web/index.html`. In the app: File > Sync account > Delete account |
| Do you provide a way for users to request that their data is deleted? | **Yes** | the same page |
| Data types | also **Personal info > User IDs** (App functionality, Account management) | the server stores the number of the Google account. The email address is only shown on the device |
| Data types | nothing more for the synced notes and books | they are end-to-end encrypted, which Google does not count as collected. Proof: `SyncCipher.kt` |
| App access | **All functionality is available**, with a note that sync needs any Google account. Once `DEVELOPER_CODE` is set: **some parts are restricted**, with the way to developer mode and a code for the reviewers | `DeveloperMode.kt`. Nothing else is behind the sign-in |
| Account deletion | applies, see above | |

"The developer receives nothing" is then no longer true: your server gets the account number and encrypted notes. Change "No account" in the store text to "No account needed".

## Other forms

| Form | Answer | Proof |
|---|---|---|
| Privacy policy | `https://nikhil914.github.io/noteread/privacy/` | also in the app: View > About (`AboutDialog.kt`) |
| Ads | **No, my app does not contain ads** | no ad library in `gradle/libs.versions.toml` |
| App access | **All functionality in my app is available without any access restrictions** | no account, payment or region check. The optional online voices use an account the user already has elsewhere |
| Advertising ID | **No** | the merged manifest has no `AD_ID` permission |
| Target audience | **13-15, 16-17, 18 and over**. Appeals to children: **No** | a general tool. Ages under 13 would bring in the Families rules, which the ML Kit identifiers would complicate |
| News | **No** | the app publishes no news |
| Government | **No** | not made for a government |
| Financial features | **My app doesn't provide any financial features** | no such code |
| Health | **My app doesn't provide any health features** | no such code |
| Account deletion | does not apply | the app has no accounts |
| Photo, video, SMS, call log, location, all files, exact alarm permissions | no form appears | the manifest asks for none of them |

## Content rating

Category: **Utility, productivity, communication, or other**.

| Topic | Answer | Proof |
|---|---|---|
| Violence, fear, sexual content, gambling, bad language, drugs | **No** | the app ships no content of its own |
| Do users interact or exchange content in the app? | **No** | there is no chat, feed or profile. Share hands a file to another app |
| Does the app share the user's location? | **No** | no location permission |
| Can users buy digital goods? | **No** | no billing library |
| Is the app a web browser or search engine? | **No** | it turns one address the user gives into a text to read. It has no search, no links to browse and no web view |

## Foreground service

Permission `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, used by `NarrationService.kt`. The form appears after the first bundle is
uploaded. The text to paste is in the [checklist](google-play-checklist.md).

## Permissions

| Permission | Why | Where |
|---|---|---|
| `INTERNET` | voices, languages, web pages, online voices | the files above |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | reading aloud with the screen off | `NarrationService.kt` |
| `WAKE_LOCK` | keeps the reading going with the screen off | `NarrationService.kt` |
| `ACCESS_NETWORK_STATE` | added by ML Kit to see if there is a connection | merged manifest |

The merged manifest of the bundle has nothing else: no `AD_ID`, no storage, no notifications, and it is not debuggable.

Google's rules used here, read on 24 December 2026:
[target API level](https://support.google.com/googleplay/android-developer/answer/11926878),
[Data safety](https://support.google.com/googleplay/android-developer/answer/10787469),
[User Data](https://support.google.com/googleplay/android-developer/answer/10144311),
[foreground services](https://support.google.com/googleplay/android-developer/answer/13392821),
[health](https://support.google.com/googleplay/android-developer/answer/14738291),
[financial features](https://support.google.com/googleplay/android-developer/answer/13849271),
[testing for new accounts](https://support.google.com/googleplay/android-developer/answer/14151465),
[staged rollouts](https://support.google.com/googleplay/android-developer/answer/6346149),
[Google Translate attribution](https://docs.cloud.google.com/translate/attribution).
