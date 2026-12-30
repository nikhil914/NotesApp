# Microsoft Store: your steps

In order. Text in code boxes is ready to paste. `[FILL IN]` needs you.

The Store gets an `.msix` package, not the `.msi` installer. Microsoft signs an `.msix` itself, for free. An `.msi`
would need a code signing certificate that you buy, and is only for people who download from GitHub.

> **Before the first submission:** the version for the Store has sync, so the privacy policy, home and terms pages on
> the website must describe sync first. Certification reads the privacy policy.

## A. Account and name

1. **Make a developer account** at https://storedeveloper.microsoft.com: **Get started for free** > **Individual
   developer**. It is free, and needs a personal Microsoft account, an official ID and a selfie. Skip this if you have one.
   The publisher display name is public and shown on the store page.
2. **Reserve the name.** Open https://aka.ms/submitwindowsapp > **New product** > **MSIX or PWA app** > `NoteRead`.
   The Store wants the plain name there, without words like "Notepad & Ebooks" (policy 10.1.1). If `NoteRead` is taken,
   choose another name first: the name in the package has to be one you reserved.
3. **Copy three values** from the app's **Product management** > **Product identity**: `Package/Identity/Name`,
   `Package/Identity/Publisher` and `Package/Properties/PublisherDisplayName`. They are not secret. Put them into
   `gradle.properties`:

   ```
   notepad.store.identity=[FILL IN: Package/Identity/Name]
   notepad.store.publisher=[FILL IN: Package/Identity/Publisher, starts with CN=]
   notepad.store.publisher_name=[FILL IN: Package/Properties/PublisherDisplayName]
   ```

## B. The package

4. Every run of the **Release** workflow that builds for Windows also makes the package: Actions > Release > the run >
   Artifacts > `store-windows`. To make one without a release: Run workflow on `main`. Unzip the download, which holds
   `NoteRead-<version>.msix`. On a PC with the Windows SDK, `gradlew :desktopApp:packageMsix` makes it too.

   Nobody can install this file directly, because the Store adds the signature.

## C. The submission

5. **Pricing and availability.** Markets: all. Base price: **Free**. For a trial first, set Audience to **Private
   audience** and add the personal Microsoft accounts of your testers. It can become public later, but not private again.
6. **Properties.**
   - Category: `Productivity`. Secondary category: `Books + reference` > `E-reader`
   - Does the product access, collect or transmit personal information: **Yes** (sync stores the number of the Google account)
   - Privacy policy: `https://nikhil914.github.io/noteread/privacy/`
   - Website: `https://nikhil914.github.io/noteread/`
   - Support contact: `[FILL IN: an address the public may see]`
   - Product declarations: tick **This product incorporates generative AI features**, because the natural voices are
     made by an AI speech model. Leave the accessibility and purchase boxes empty. Leave the boxes for alternate drives
     and OneDrive backup as they are.
   - System requirements: nothing
7. **Age ratings.** Category: a utility or productivity app, not a game. Answer **No** to every question about violence,
   fear, sex, language, drugs, gambling, purchases, location, and users who talk to or see each other. The app shows no
   content of its own. If it is asked whether the app is a browser: **No**, it opens one address the user types.
8. **Packages.** Upload the `.msix`. Windows 10/11 Desktop is the only device family.
9. **Store listing, English (United States).**
   - Product name: `NoteRead`
   - Description: the text of [description.txt](description.txt)
   - What's new: empty for the first version
   - Screenshots, from [screenshots](screenshots), in order. Captions:

     1. `Two files side by side`
     2. `Read books and highlight what matters`
     3. `Find and replace across your text`
     4. `Highlight, add a note, edit, or listen from here`
     5. `Dark theme`

   - Store logo, 1:1 app tile icon (300 x 300): [app-tile-300.png](app-tile-300.png)
   - Short description:

     ```
     A plain notepad that opens as fast as you think, with tabs, search, macros and split view when you need them. It also reads EPUB, PDF, MOBI and AZW3 books, aloud too, in natural voices that work offline. No ads.
     ```
   - Product features, one per line:

     ```
     Tabs and unsaved text that come back after closing
     Find and replace with regular expressions
     Several carets, column selection and macros
     Split view and file comparison
     Syntax colours for code
     Ebook reader for EPUB, PDF, MOBI and AZW3
     Highlights, notes and bookmarks in books
     Reading aloud with natural AI voices, offline
     Web pages as clean, offline books
     Optional encrypted sync with your phone
     Light and dark theme
     ```
   - Search terms, seven at most:

     ```
     notepad
     text editor
     txt
     ebook reader
     epub
     text to speech
     notes
     ```
10. **Submission options.**
    - Publishing: **Don't publish this submission until I select Publish now**, so that you choose the moment.
    - Why the app needs `runFullTrust`:

      ```
      NoteRead is a classic Win32 desktop app (Kotlin and Java, with its own Java runtime) packaged as MSIX. It needs runFullTrust because such an app cannot run in an app container. It uses it only to run as a normal desktop app with the rights of the user: to open and save the text files and books the user chooses, and to show its window. It does not ask for administrator rights, installs no service or driver, and changes no system settings.
      ```
    - Notes for certification:

      ```
      No account is needed. All features work without signing in, except the optional sync.
      Start: the app opens with an empty page. Type, and use File > Save.
      Books: File > Open, then choose any EPUB, PDF, MOBI or AZW3 file without copy protection.
      Reading aloud: View > Voices, download the natural voices once (129 MB, from GitHub), then press F9. The speech model runs on the PC and only speaks the text the user chose.
      Web pages: File > Open web page fetches one address the user types and shows its text as a book. It is not a browser: it shows no live web pages and runs no scripts.
      ElevenLabs voices are optional and need the user's own ElevenLabs key. They are not needed for testing.
      Sync: File > Sign in to sync opens the default browser for Google sign-in. Any Google account works. The user then chooses a passphrase of at least 12 characters. File > Sync account has "Delete account", which removes everything from the server.
      ```
11. **Submit for certification.** Partner Center reports the result by email. Then choose **Publish now**.

## D. Updates

Raise the version as in [play-store-release.md](../play-store-release.md), and upload the new `store-windows` package in
an update of the submission. The Store only takes a higher version. The fourth number has to stay 0, which the build does.

## Good to know

- The app from the Store and the one from the `.msi` can both be installed. Uninstall the `.msi` version to avoid two
  icons in the start menu.
- Uninstalling the Store version deletes what the app itself keeps: unsaved text, highlights and reading places. Files
  saved elsewhere stay. Save the notes you need as files before changing from one version to the other.
- The package is for 64-bit Intel and AMD processors.

Rules used here, read on 30 December 2026:
[Store policies 7.20](https://learn.microsoft.com/en-us/windows/apps/publish/store-policies),
[package requirements](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/app-package-requirements),
[listing fields](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/add-and-edit-store-listing-info),
[images](https://learn.microsoft.com/en-us/windows/uwp/publish/app-screenshots-and-images),
[categories](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/categories-and-subcategories),
[declarations](https://learn.microsoft.com/en-us/windows/uwp/publish/app-declarations),
[free individual accounts](https://learn.microsoft.com/en-us/windows/apps/publish/whats-new-individual-developer).
