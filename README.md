# NoteRead

A text editor for Android, iOS and desktop. It opens as simply as Windows Notepad and keeps the
tools of Notepad++ in its menus. One Kotlin code base, built with Compose Multiplatform.

![Desktop](docs/screenshots/desktop.png)

<img src="docs/screenshots/phone.png" alt="Phone" width="300">
<img src="docs/screenshots/reader.png" alt="A book being read aloud" width="300">

## Features

- Tabs, open, save, save as, recent files, and "Open with" from other apps
- Opens `.txt` files from file managers, and can be set as the default app for them
- Unsaved text and open tabs come back after a restart or a crash
- UTF-8, UTF-16, Windows-1252, Windows-1251, ISO-8859-1 and ISO-8859-15, with or without BOM
- Windows, Unix and classic Mac line endings, kept as they were in the file
- Find and replace with case, whole word and regular expressions, and search across open files
- Undo and redo, line numbers, word wrap, zoom, three fonts, light and dark theme
- Several carets, column selection, line tools, change case, bookmarks, go to line
- Syntax colors, matching brackets, visible spaces and tabs
- Macros, split view, compare two files, distraction-free view, HTML export
- Ebooks: EPUB, PDF and Kindle books without copy protection (MOBI, AZW3), and any text file as a book, with chapters, bookmarks, progress and four page themes
- In books: select text to copy it, highlight it in four colors, add a note, or read aloud from there
- Fix or rewrite a paragraph of a book. The file stays as it is, the original text can be brought back, and the changed book can be saved as an EPUB copy
- Search a whole book, see all highlights, notes and bookmarks in one list, and save them as a Markdown file
- Web pages as books: paste a link, or use Share in the browser on Android. Ads, menus and comments are left out, and the page stays readable offline
- PDF files as text that fits the screen, or as the original pages with zoom
- Read aloud: a selection, a document or a whole book, with the sentence highlighted, speed, skip and a sleep timer
- Voices that sound like a person and work offline, the device's own voices, or your ElevenLabs voices
- Translate (Android): a selection, a document or a whole book between 59 languages, on the device. Google Translate makes the translations, through ML Kit
- Sync (Android and desktop): notes that are not saved as a file, and places, bookmarks, highlights and edits in books, on all devices of a Google account. End-to-end encrypted with a passphrase. Optional, and only in builds that have a [server](docs/sync-setup.md)
- Files up to 100 MB. Highlighting turns off above 10 million characters.

## Run it

You need JDK 17 or newer and Android Studio with API 37. iOS also needs a Mac with Xcode.

| Target  | How |
| ------- | --- |
| Android | Run `androidApp` in Android Studio, or `./gradlew :androidApp:assembleDebug` |
| Desktop | `./gradlew :desktopApp:run` |
| iOS     | Open `iosApp/iosApp.xcodeproj` and run. For a device, set `TEAM_ID` in `iosApp/Configuration/Config.xcconfig` |
| Installer | `./gradlew :desktopApp:packageDistributionForCurrentOS` |
| Tests   | `./gradlew jvmTest` |

## Modules

| Module | Holds |
| ------ | ----- |
| `core/text` | The text engine: rope, undo, carets, search, encodings, highlighting, diff, macros. Plain Kotlin. |
| `core/data` | Settings, session, backups, recent files and macros as JSON files |
| `editor` | The Compose editor view. It draws only the lines on screen. |
| `shared` | App state and screens |
| `feature/reader` | Turns EPUB, PDF, Kindle and text files, and web pages, into chapters of plain text with styles |
| `feature/narrator` | Reads a text aloud sentence by sentence, with the voices of each platform |
| `feature/translate` | Translates text line by line, with the engine of each platform |
| `feature/sync` | Signs in with Google and keeps items the same on all devices |
| `server` | The sync server, for AWS Amplify: a function and a table |
| `androidApp`, `desktopApp`, `iosApp` | Thin hosts for each platform |

`core` and `feature` know nothing about Compose. `editor` depends on `core/text`, and `shared` on all of them.

## How it works

**State.** The interface sends an `AppIntent` to `NotepadStore`, which updates one `AppState`.
Text lives in a `TextDocument` for each tab.

**Large files.** Text is an immutable rope, so an edit copies a few small pieces and never the file.
Saving, searching and comparing work on a snapshot in the background while you type.

**Typing.** Compose's own text field lays out all of its text, which is too slow for large files.
The editor therefore draws the text itself. A small invisible field near the caret talks to the
keyboard, so autocorrect, swipe typing and composed input still work. See `TextInputBridge`.

**Files.** `DocumentFiles` hides the platform's file access. The app keeps a lasting permission for
each file, which is how recent files work on Android and iOS.

**Books.** A book is loaded one chapter at a time. A position is a chapter and a character in its text, so
bookmarks and the narrator agree on it and it survives a new font size.

Changed paragraphs are kept beside the book and put into a chapter when it loads. `Chapter.place` then finds every
saved position again.

**Web pages.** `WebBooks` turns a page into an EPUB file with its text and pictures, so everything that works with a
book works with it. `ArticleFinder` finds the main text the way the reading views of browsers do. Pages that build
their text with scripts or need an account can not be read, and only encrypted connections are used.

**Reading aloud.** `Narrator` splits the text into sentences, prepares the next ones while one is heard, and sets
the pauses. The natural voices are the [Supertonic 3](https://huggingface.co/Supertone/supertonic-3) model, run on
the device by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx). Users download it once, about 129 MB, under
its own OpenRAIL-M licence. On Android `NarrationService` keeps the sound going with the screen off.

| | Natural voices | Device voices | ElevenLabs |
| --- | --- | --- | --- |
| Android | yes | yes | yes |
| Desktop | yes | no | yes |
| iOS | not yet | yes | yes |

An ElevenLabs key is stored on the device only, and left out of backups. Text goes to ElevenLabs only while one of
its voices is chosen.

**Translating.** `LineTranslator` hands sentences to a `TranslationEngine` and keeps blank lines, indents and bullets.
On Android the engine is Google's [ML Kit](https://developers.google.com/ml-kit/language/translation), which loads about
30 MB for each language and then works offline. Texts stay on the device, but ML Kit sends usage figures to Google. It is
started by the first translation, not with the app. Desktop and iOS have no engine yet, so they do not offer translation.
Positions in a translated book are still those of the original, so bookmarks and reading aloud keep working.

**Sync.** `SyncEngine` keeps every synced item with the version it had on the server last, so it can tell who changed what.
It sends changes with that version, and the server refuses one that is not based on its latest. Two versions of a note
then both stay, one as a copy. Two versions of the notes in a book are merged. An edit wins over a deletion. The server
checks the Google token, and stores the number of the Google account but no name or address.

Items are end-to-end encrypted. Each account has a random key, which stays on the devices. The server keeps a copy that is
locked with the user's passphrase (PBKDF2 with 600,000 rounds, then AES-256-GCM), so a new device can get it. `SyncCipher`
encrypts every item with AES-256-GCM and replaces its name by a hash with the key, because the name of a book would tell
which book it is. The server still sees how many items there are, their sizes, when they change, and whether one is a
note or a book. It could also send an old version of an item. On the device itself, notes and the key are ordinary
private files of the app, like the notes always were. Nobody can reset a passphrase, but a device that syncs can set a new one.

Run its tests with `npm test` in `server`, with DynamoDB Local on port 8000. iOS has no sign-in yet, so it offers no sync.

## Adding to it

- **A language:** add an entry to `Languages.all`, with a `LineLexer` if it needs one.
- **An editing command:** add it to `EditorAction`, handle it in `EditorCommands`, and list it in `AppMenus`.
- **An ebook format:** implement `BookFormat` in `feature/reader`, and list it in `AppPlatform.createStore`.
- **An action for selected text in books:** add a `SelectionAction` to `selectionActions` in `SelectionMenu.kt`.
- **A voice:** implement `SpeechProvider` in `feature/narrator`. An engine that returns
  sound instead of playing it implements `SpeechSynthesizer`, as `ElevenLabs` does. List it in the platform's
  `SpeechSupport`. `Narrator` handles play, pause, skip and speed for all of them.
- **Something else to sync:** give it a kind in `SyncedData`, with the way two versions become one.
- **A translator:** implement `TranslationEngine`, and pass it to the platform's `AppPlatform`.

## Release

[docs/play-store-release.md](docs/play-store-release.md) describes the signing key, the release workflow and the
store listing. [docs/microsoft-store/checklist.md](docs/microsoft-store/checklist.md) has the steps for the Microsoft
Store. The privacy policy is at https://nikhil914.github.io/noteread/privacy/.

The Android app id is `com.redbrickdev.NoteRead`. It can not change after the first release.
