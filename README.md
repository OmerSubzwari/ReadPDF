<p align="center">
  <img src="docs/icon.png" alt="ReadPDF icon" width="112">
</p>

<h1 align="center">ReadPDF</h1>

<p align="center">
  A private, offline PDF reader for Android. No ads, no account, no internet.
</p>

<p align="center">
  <img alt="Android 9+" src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Offline" src="https://img.shields.io/badge/works-offline-12524B">
  <img alt="No internet permission" src="https://img.shields.io/badge/internet%20permission-none-12524B">
</p>

<p align="center">
  <a href="../../releases/latest"><b>⬇ Download the latest APK</b></a>
</p>

<p align="center">
  <img src="docs/screenshots/markup.jpg" alt="A page with highlights and a pen drawing" width="250">
  &nbsp;
  <img src="docs/screenshots/read-aloud.jpg" alt="Text mode while the page is read aloud" width="250">
  &nbsp;
  <img src="docs/screenshots/home.jpg" alt="Home page with recent PDFs" width="250">
</p>

<p align="center">
  The companion to <a href="https://github.com/OmerSubzwari/ScanPDF">ScanPDF</a>: ScanPDF makes PDFs, ReadPDF reads and marks them up.
</p>

---

## Features

**Reading**
- Smooth scrolling and zooming, also in PDFs with hundreds of pages and in big scans
- Several PDFs open at once. Each keeps its page, even after a restart
- Search, contents, page thumbnails, bookmarks, and a way back after every jump
- Light, sepia and dark pages, and cropping of wide margins
- **Text mode:** the text in one column that fits your screen, in the size you like, with headings, lists, tables and pictures
- **Read aloud:** uses your phone's voices, marks the sentence being read, and goes on with the screen off

**Marking up**
- Highlight, underline and strike out text
- Pen, eraser, sticky notes, text and your signature, with undo and redo
- Fill in forms
- Notes are normal PDF notes, so other PDF apps show them too

**Pages**
- Move, rotate, delete, add and extract pages
- Combine PDFs, or make a new one from photos

**Export and share**
- Save a PDF as a Word file, as images or as plain text
- Share a PDF as it is, or with your notes locked in, so nobody can change them

**Documents**
- Home page with recent PDFs, your own folders, and all bookmarks and highlights in one place
- Right-to-left text, such as Urdu and Arabic, in text mode, search, copying and reading aloud

See the [changelog](CHANGELOG.md) for what's new in each version.

## Privacy

- **No internet permission.** Android blocks the app from connecting to anything.
- **No storage permission.** The app can only open the files and folders you choose, or that you send to it from another app.
- **PDFs are read in a separate, locked-down process.** It has no access to your files, so a harmful PDF can do little.
- **Your file is only changed when you tap Save.** Until then, changes are kept in a private copy. If saving is interrupted, the app repairs the file the next time it starts.
- Cloud backup is turned off, and passwords are never stored.

## Known limits

- A scan has no text, so there is nothing to search, copy or read aloud in it. The app says so.
- Word files keep the text, headings, pictures and simple tables. The layout can shift a bit.
- Read aloud needs a voice for the language of the PDF. You can add voices in Android's settings.

## Open source

All of ReadPDF's source code is in this repository, so you can check exactly what the app does before installing it, or build the APK yourself (see [Build from source](#build-from-source)). Download it with **Code → Download ZIP** at the top of this page, or from the **Source code** links on each [release](../../releases/latest).

## Install

1. Download `ReadPDF-vX.X-release.apk` from [Releases](../../releases/latest).
2. Open it on your phone. If asked, allow **Install unknown apps** for that source.
3. If Play Protect warns about an unknown app, tap **More details → Install anyway**. It warns because the app isn't from the Play Store.

**Requirements:** Android 9 or newer.

> **Updating:** a new APK installs over the old one and keeps your recent files, bookmarks and unsaved changes. An APK that you built yourself is signed with another key, so you have to uninstall this one first.

## Build from source

Requires [Android Studio](https://developer.android.com/studio), which includes the SDK and Java.

1. Open the project folder in Android Studio and wait for the Gradle sync.
2. If prompted, install **Android SDK Platform 37.2** (Tools → SDK Manager).
3. Press **Run** to try it on an emulator. Debug builds are made for the emulator only (x86_64).

For a phone you need a signed release build. Make a key once. It asks you to choose a password:

```powershell
keytool -genkeypair -keystore C:\path\to\my-key.jks -alias readpdf -keyalg RSA -keysize 4096 -validity 10000
```

Then create a file `keystore.properties` in the project folder. Git ignores it, so it stays on your computer:

```properties
storeFile=C:/path/to/my-key.jks
password=your password
```

Now build the APK. It is created in `app/build/outputs/apk/release/`:

```powershell
.\gradlew.bat assembleRelease
```

To release a new version, change `appVersion` and increase `appVersionCode` in [`app/build.gradle.kts`](app/build.gradle.kts).

## Tests

There are 267 tests that run on the PC and 291 that run on an emulator. The PC tests need nothing else:

```powershell
.\gradlew.bat testDebugUnitTest
```

[`run-tests.sh`](run-tests.sh) runs both kinds from Git Bash. It needs a large test scan, which [`make_test_files.py`](tools/make_test_files.py) creates (Python with PyMuPDF, NumPy and Pillow).

## Project structure

| Folder | What it does |
|---|---|
| [`engine/`](app/src/main/java/com/personal/readpdf/engine) | Reads and changes PDFs with MuPDF, in a separate process |
| [`reader/`](app/src/main/java/com/personal/readpdf/reader) | The reading screen: scrolling, zooming, search, markup, saving |
| [`tabs/`](app/src/main/java/com/personal/readpdf/tabs) | Several open PDFs |
| [`text/`](app/src/main/java/com/personal/readpdf/text) | Text mode |
| [`aloud/`](app/src/main/java/com/personal/readpdf/aloud) | Read aloud |
| [`pages/`](app/src/main/java/com/personal/readpdf/pages) | Moving, adding and removing pages |
| [`export/`](app/src/main/java/com/personal/readpdf/export) | Finds paragraphs and tables on a page, and writes Word, images and text |
| [`home/`](app/src/main/java/com/personal/readpdf/home) | Home page, folders, bookmarks and highlights |
| [`library/`](app/src/main/java/com/personal/readpdf/library) | Remembers recent files, pages, bookmarks and settings |
| [`files/`](app/src/main/java/com/personal/readpdf/files) | Opens, copies, saves and shares files safely |

**Built with:** Kotlin, Jetpack Compose (Material 3) and [MuPDF](https://mupdf.com).

## License

[AGPL-3.0](LICENSE): free to use, change and share. If you pass on a changed version, or offer it over a network, its source code has to be available under the same license. ReadPDF uses this license because MuPDF does.
