# Google Play: your steps

In order. Text in code boxes is ready to paste. `[FILL IN]` needs you.

> **Before the first upload:** the package name `com.redbrickdev.NoteRead` can never be changed or used again once a bundle with
> it is uploaded, and it is visible in the store address. Do not upload the bundle of version 1.1.0, which still has the
> old name. Version 1.1.1 can crash on Android 14 and older; replace it with 1.1.2.

## A. Before Play Console

1. **Make the upload key.** On your computer (Windows PowerShell, with Android Studio installed):

   ```
   & "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\upload.jks")) | Set-Clipboard
   ```

   Keep `upload.jks` and its password somewhere safe, with a backup. Never put them in the repository or a chat.
2. **Add four secrets** at https://github.com/nikhil914/NotesApp/settings/secrets/actions:
   `RELEASE_KEYSTORE_BASE64` (paste the clipboard), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` (`upload`) and
   `RELEASE_KEY_PASSWORD` (the same password, unless you chose another).
3. **Merge the pull request.** This publishes version 1.1.2 on GitHub. A few minutes later
   https://github.com/nikhil914/NotesApp/releases has `noteread-v1.1.2.aab` for step 7.

## B. Create the app

4. Play Console > **Create app**.
   - App name: `NoteRead: Notepad & Ebooks`
   - Default language: English (United States). App. Free. (A free app can not be made paid later.)
   - Accept the declarations.
5. **Store settings.**
   - Category: `Productivity`. Google lists notepads there.
   - Tags, up to five, if Play offers them: `Notepad`, `Text editor`, `Ebook reader`, `Text to speech`, `Document reader`
   - Email: `[FILL IN: an address the public may see]`. Phone: leave empty. Website: `https://nikhil914.github.io/`
6. **App content.** Fill in each form. The reasons are in [google-play-app-content.md](google-play-app-content.md).
   - Privacy policy: `https://nikhil914.github.io/noteread/privacy/`
   - Ads: No
   - App access: All functionality is available without any access restrictions
   - Content rating: category "Utility, productivity, communication, or other", your email, then **No** to every question
   - Target audience: 13-15, 16-17, 18 and over. Appeals to children: No
   - Data safety: Yes, collects data. Encrypted: Yes. Accounts: none. Deletion request: No. Then tick these four, each
     as Collected, not ephemeral, users can choose:
     Files and docs (App functionality), Other user-generated content (App functionality),
     Diagnostics (Analytics), Device or other IDs (Analytics)
   - Advertising ID: No
   - Government apps: No
   - Financial features: My app doesn't provide any financial features
   - Health: My app doesn't provide any health features
   - News: No, if it is asked

## C. First upload, internal testing

7. Test and release > Testing > **Internal testing** > Create release. Accept Play App Signing. Upload
   `noteread-v1.1.2.aab`. Release name: `1.1.2`. Release notes:

   ```
   <en-US>
   • Fixes a crash on Android 14 and older when opening some web pages as books.
   </en-US>
   ```
8. **Foreground service form.** Play asks for it after the upload (App content > Foreground service permissions).
   - Type: Media playback. Use case: Media Playback
   - Description:

     ```
     Reads the user's own note or ebook aloud. The user starts it with the Read aloud button. It goes on with the screen off or in another app, with pause, skip and stop in the notification, and ends when the user stops it or the text ends.
     ```
   - If the task is deferred:

     ```
     Reading does not start when the user asks for it.
     ```
   - If the task is interrupted:

     ```
     The voice stops in the middle of a sentence, and the user has to open the app to go on.
     ```
   - Video: put `reading-aloud-in-background.mp4` on YouTube as unlisted and paste the link: `[FILL IN]`
9. Testers tab: add yourself, save, roll out to internal testing, open the opt-in link on your phone and install. If the
   APK from GitHub is on the phone, uninstall it first, because it is signed with another key. **Try it on your real
   phone before going on**; the app has only run on emulators so far.

## D. Store listing

10. Grow users > Store presence > **Main store listing**.
    - App name: `NoteRead: Notepad & Ebooks`
    - Short description:

      ```
      A simple notepad with tabs and power tools. Reads ebooks aloud. No ads.
      ```
    - Full description:

      ```
      Open it and type. NoteRead starts as a plain page, and keeps the bigger tools in its menus until you want them.

      No ads. No account. No in-app purchases. The app sends nothing to its developer.

      WRITE
      • Several files open in tabs
      • Unsaved text and open tabs come back after you close the app
      • Line numbers, word wrap, zoom, three fonts, light and dark theme
      • Opens .txt files straight from your file manager
      • UTF-8, UTF-16 and older encodings, with CRLF, LF or CR line endings

      EDIT
      • Find and replace, with whole words and regular expressions
      • Search across all open files
      • Several carets and column selection
      • Sort lines, remove duplicates, change case, move and join lines
      • Record a macro and play it again
      • Syntax colours and matching brackets for code
      • Split view, compare two files, export as HTML
      • Files up to 100 MB

      READ
      • Opens EPUB, PDF, MOBI and AZW3 books without copy protection, and any text file as a book
      • PDF as text that fits your screen, or as the original pages
      • Chapters, bookmarks, reading progress and four page themes
      • Highlight text in four colours, add notes, and search the whole book
      • Fix or rewrite a paragraph, and save the changed book as an EPUB copy
      • Share a link from your browser to read the web page as a book, also offline later. Some sites do not allow it

      LISTEN
      • Have a selection, a note or a whole book read aloud, with the sentence highlighted
      • Natural voices in 31 languages. Download them once (129 MB) and they work offline
      • Speed, skip and a sleep timer. Reading goes on with the screen off
      • Or use your phone's own voices, or an online voice account of your own

      TRANSLATE
      • Translate a selection, a note or a whole book between 59 languages, with the original text beside it if you like
      • Works offline once a language is downloaded (about 30 MB each)
      • Translations are powered by Google Translate (https://cloud.google.com/translate)

      PRIVATE
      Your files stay on your device, and the app only opens what you choose. It goes online only to download voices and languages, to open web pages you choose, or to use your own online voice account if you add its key. If you translate, the translation library sends usage figures to its maker, but not your text.

      Scanned PDFs can be viewed but not read aloud. Books with copy protection and PDFs with a password do not open.
      ```
    - Graphics, from `fastlane/metadata/android/en-US/images/`: `icon.png`, `featureGraphic.png`, and
      `phoneScreenshots/1.png` to `8.png` in that order.

## E. Closed test and production

11. If the Dashboard asks for a closed test: Testing > **Closed testing** > create a track, add the testers' addresses as
    an email list, choose countries, put your form link in the feedback field, and promote the release from internal
    testing. Send the invite from [google-play-testing.md](google-play-testing.md). Google reviews this release first.
12. Wait until 12 or more testers have been opted in for 14 days in a row. Fix what they find; each upload needs a
    higher versionCode.
13. Dashboard > **Apply for production**, with the answers from [google-play-testing.md](google-play-testing.md).
14. Production > choose countries > promote the release. Google does not offer a staged rollout for the first production
    release, so everyone gets it. Limit the risk by starting with a few countries.
15. For every update after that, roll out to 10 to 20% first, watch Android vitals for two or three days, then raise it.

## Not tested, or likely to raise questions

Not tested:

- **A real phone.** Everything ran on Android emulators: versions 15 and 17 in full, and a shorter check of
  notes, books, web pages and rotation on 9, 14 and 16.
- **Phone calls and unplugged headphones** while reading aloud, an online voice with a real key, and talking screen readers.
- **Android 7, 8 and 10 to 13**, and 32-bit phones. The app declares support for them.
- With the largest text on a very small phone (320 dp wide), the field in "Edit text" is hidden while the keyboard is
  open, and the search button of the editor is off the screen. Find is also in the Edit menu.

Warnings that Play Console may keep showing, and that need no change:

- **"Edge-to-edge may not display for all users"** and **"deprecated APIs or parameters for edge-to-edge"**. The app
  calls `enableEdgeToEdge()`, as Google asks, and keeps its content clear of the bars and the notch. The deprecated
  calls are inside Google's own androidx libraries, mostly behind that function.

Could raise questions in review:

- **The word "Notepad" in the title.** It is a common word, but others use it too.
- **"Google Translate" in the description.** The listing names no other brand. Google's own rules require this one line for
  apps that show its translations, so it stays.
- **Foreground service.** Google's list says "media playback" and does not name reading aloud. The video has to show the
  user starting it.
- **Opening web pages.** The app fetches a page the user names and shows its text without the site's ads. Google bans blocking ads
  in *other* apps, which this does not do, so the listing does not advertise it. Some sites refuse the app.
- **Books.** Users open their own files and the app opens no protected ones. The screenshots show Moby-Dick, which is in the public domain.
- **Data safety.** The answers follow Google's definitions as read on 24 December 2026, but you sign them.
