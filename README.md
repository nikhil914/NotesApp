# Notepad

A text editor for Android, iOS and desktop. It opens as simply as Windows Notepad and keeps the
tools of Notepad++ in its menus. One Kotlin code base, built with Compose Multiplatform.

![Desktop](docs/screenshots/desktop.png)

<img src="docs/screenshots/phone.png" alt="Phone" width="300">

## Features

- Tabs, open, save, save as, recent files, and "Open with" from other apps
- Unsaved text and open tabs come back after a restart or a crash
- UTF-8, UTF-16, Windows-1252, Windows-1251, ISO-8859-1 and ISO-8859-15, with or without BOM
- Windows, Unix and classic Mac line endings, kept as they were in the file
- Find and replace with case, whole word and regular expressions, and search across open files
- Undo and redo, line numbers, word wrap, zoom, three fonts, light and dark theme
- Several carets, column selection, line tools, change case, bookmarks, go to line
- Syntax colors, matching brackets, visible spaces and tabs
- Macros, split view, compare two files, distraction-free view, HTML export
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
| `feature/reader` | Interfaces for the ebook reader |
| `feature/narrator` | Interfaces for read-aloud, and a player that works through a text |
| `androidApp`, `desktopApp`, `iosApp` | Thin hosts for each platform |

`core` knows nothing about Compose. `editor` depends on `core/text`, and `shared` on both.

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

## Adding to it

- **A language:** add an entry to `Languages.all`, with a `LineLexer` if it needs one.
- **An editing command:** add it to `EditorAction`, handle it in `EditorCommands`, and list it in `AppMenus`.
- **An ebook format:** implement `BookFormat` in `feature/reader`. Readers get chapters of plain text
  with styles, and store the position through `ReadingProgressStore`.
- **A voice:** implement `SpeechProvider` in `feature/narrator`. Start with the voices of the platform
  (`TextToSpeech` on Android, `AVSpeechSynthesizer` on iOS). A cloud voice such as ElevenLabs fits the
  same interface. `Narrator` handles play, pause, skip and speed for all of them.

The app id is `dev.nikhil.notepad`. Change it in `androidApp/build.gradle.kts`,
`iosApp/Configuration/Config.xcconfig` and `desktopApp/build.gradle.kts` before the first release if you
want another one.
