<div align="center">

<img src="docs/glimpse.png" width="100%" alt="Filet, an Android file manager: convenience, power, versatility and sharing, each with the thing that makes it true. Beside them three phone screens fanned out - a book with its page halfway through a turn, the home overview with internal storage, a PC's two drives and another phone mounted as a drive, and Disk map drawn as boxes">

[![Licence](https://img.shields.io/badge/Licence-GPL--3.0-4E7382?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-4E7382?style=for-the-badge&logo=android&logoColor=white)](#building-it-yourself)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-4E7382?style=for-the-badge&logo=kotlin&logoColor=white)](#building-it-yourself)
[![Release](https://img.shields.io/github/v/release/uukjtisa/filet?style=for-the-badge&color=4E7382&label=release)](https://github.com/uukjtisa/filet/releases/latest)
[![Status](https://img.shields.io/badge/early%20development-C25E3A?style=for-the-badge)](https://github.com/uukjtisa/filet/issues)
[![Support](https://img.shields.io/badge/Support-Ko--fi-C25E3A?style=for-the-badge&logo=kofi&logoColor=white)](https://ko-fi.com/thethirdy2007)

### PC-grade tools and native viewers, in a file manager that looks the part.

Built by **[Niccc2007](https://github.com/uukjtisa)**. Free and open source, always.

</div>

---

<div align="center">

## Support Filet

**Filet is made by one person.** I'm a student, not a professional developer, and Filet is one of
the most ambitious things I've ever made. I build it in the hours around school, test it on my own
phone every day, and give every line of it away.

There's no company behind it, no ads, and no paid tier coming. Nothing is locked, and nothing ever
will be.

**Here's what your support actually does.** It buys time: the hours that go into Filet instead of
somewhere else. It also tells me that something I built at my desk is worth something to a
stranger, and honestly, that matters to me more than anything. If Filet has ever saved you a trip
to your PC, an app you didn't trust, or just an annoying afternoon, even a little makes a real
difference.

I genuinely love building systems and building ambitious things. Your donation would help me keep
going, and keep sharing what I built with all of you, especially now that I am in my younger years
with no income of my own. Consider supporting me :)

<a href="https://ko-fi.com/thethirdy2007"><img src="https://img.shields.io/badge/Support%20Filet%20on%20Ko--fi-C25E3A?style=for-the-badge&logo=kofi&logoColor=white" height="44" alt="Support Filet on Ko-fi"></a>

<sub>Can't donate right now? That's completely okay 💛 Filet stays exactly the same 🤗</sub>

</div>

---

> [!WARNING]
> **Early development.** I built this for my own phone and I'm still finding things wrong with
> it. There's no store listing - [Releases](https://github.com/uukjtisa/filet/releases) is the
> only place it comes from. Everything below is what the code does today, except the section
> that says it is a plan.

---

## Table of Contents

- [What Filet is](#what-filet-is)
- [A glimpse of it](#a-glimpse-of-it)
- [The tools](#the-tools)
- [The viewers](#the-viewers)
- [Finding things](#finding-things)
- [Your phone and your network](#your-phone-and-your-network)
- [Where it's going](#where-its-going)
- [Installing it](#installing-it)
- [Building it yourself](#building-it-yourself)
- [Permissions](#permissions)
- [Credits](#credits)
- [Licence](#licence)

---

## What Filet is

A general file manager with the tools you would normally go to a PC for built in, and its own
viewers for the files you open every day - so a document, an archive or an app package opens
*in* Filet instead of bouncing you to three other apps. Four things it won't trade against each
other:

- **Productivity** - search the whole phone in milliseconds, work in two panes, and keep your
  usual places a tap away.
- **Power** - edit a file inside an archive, take an app apart and rebuild it, change raw bytes,
  and script the lot in Lua.
- **Aesthetics** - a real palette and real motion, holding up on phone, tablet and landscape.
- **Convenience** - read books, comics, Word, slides, PDFs and spreadsheets where they lie, and share
  to any browser on your network with nothing installed at the other end.

Free and open source. No ads, no accounts, no telemetry, no paid tier.

---

## A glimpse of it

<p align="center">
  <img src="docs/screenshots/25-book.png" width="23%" alt="A book in Filet, a page caught halfway through its turn, curled over with the words of its other side showing through">
  <img src="docs/screenshots/17-slides.png" width="23%" alt="A slide deck as it was made: a title over a sunrise photo, with the other slides as pictures along the bottom">
  <img src="docs/screenshots/15-sheet.png" width="23%" alt="A spreadsheet with its colours, a total row and a bar chart under the table">
  <img src="docs/screenshots/24-word.png" width="23%" alt="A Word document as pages, with a photo, a table and headings, and a switch between Pages and Reading">
</p>

<p align="center"><sub>
<b>Books and comics</b> with pages that turn under the finger &middot; <b>PowerPoint</b>,
<b>Excel</b> and <b>Word</b> drawn the way they were made, pictures, tables and charts included.
Text in all of them, and in PDFs, can be selected, copied and searched, without internet
</sub></p>

<p align="center">
  <img src="docs/screenshots/26-older-version.png" width="23%" alt="The question before going back a version: Keep data and Delete data side by side, Keep data picked, and a line saying the newer version is saved first">
  <img src="docs/screenshots/16-apk.png" width="23%" alt="The APK screen on Filet's own debug package: SDK levels and ABIs, 24 permissions with 2 flagged dangerous, 32 dex files and 61,214 classes, the signer, and tools to edit it">
  <img src="docs/screenshots/06-extract.png" width="23%" alt="An extraction preview: the folder it will create drawn into the listing as a ghost row marked new, and the sheet with its seven files and how their folders will be laid out">
  <img src="docs/screenshots/12-hex.png" width="23%" alt="The hex viewer on a firmware file, offsets, bytes and the text they spell side by side">
</p>

<p align="center"><sub>
<b>An older version of an app with its data kept</b>, without root, on Android 10 to 13 with
Elevated access &middot; the <b>APK screen</b> reads a package before anything is installed, then
installs it, takes it apart or edits its manifest &middot; an <b>extraction</b> previewed
<i>before</i> it happens, the folder it will make already standing in the list &middot; and
<b>hex</b>, where a changed byte is staged until you save
</sub></p>

<p align="center">
  <img src="docs/screenshots/18-pdf.png" width="23%" alt="A PDF rendered page by page, with a page counter">
  <img src="docs/screenshots/14-markdown.png" width="23%" alt="A Markdown file read as a page: headings, a photo, a table with right-aligned numbers, a checklist and a quote">
  <img src="docs/screenshots/11-image-editor.png" width="23%" alt="The image editor on a landscape photo, with crop, draw, text, resize, turn, mirror, flip and invert along the bottom">
</p>

<p align="center"><sub>
<b>PDF</b> page by page &middot; <b>Markdown</b> as a page, pictures and tables included &middot;
and an <b>image editor</b> that crops, draws, writes, resizes, turns and flips
</sub></p>

<p align="center">
  <img src="docs/screenshots/callouts/01-home.png" width="23%" alt="The home screen: internal storage and the Locker side by side, a PC's two drives mounted over Wi-Fi as tiles, ringed and labelled, another phone under them, then an app's folder">
  <img src="docs/screenshots/19-search.png" width="23%" alt="A search inside one folder with a type: document filter as a pill, scope chips from this folder out to everywhere, and the field filters under them">
  <img src="docs/screenshots/04-view.png" width="23%" alt="The view menu over the demo folder: a slider from compact list to grid, sort by name, date, size or type, folders sorted separately, hidden files, Tree view and Disk map">
  <img src="docs/screenshots/09-remotes.png" width="23%" alt="Remotes: a phone and a PC's two drives found on the network, four saved shares with their access codes covered, and this phone hosted as a drive">
</p>

<p align="center"><sub>
<b>A PC's drives sit beside internal storage</b> as tiles like any other, the Locker next to it,
the bar under each coloured by how full it is &middot; <b>search</b> that reaches from the folder
you are in out to every drive, its filters written as pills &middot; one <b>view</b> menu for
density, sort, the tree and Disk map &middot; and <b>Remotes</b>, which both mounts other machines
and hosts this phone as a drive on yours
</sub></p>

<p align="center"><sub>
The two PC drives on Home come from <b><a href="https://uukjtisa.github.io/filet/pc">Filet Desktop
Network Tool</a></b> for Windows. Install it on the PC, share a folder or a whole drive, and scan
that share's QR code in Filet: it lands on Home as a tile. The same tool mounts the phone in
Explorer. The link always opens its newest release
</sub></p>

<p align="center">
  <img src="docs/screenshots/20-tools.png" width="23%" alt="The Tools page: every tool grouped under Sharing and On this phone, each with its own picture, a line on what it does, and a pin">
  <img src="docs/screenshots/21-diskmap.png" width="23%" alt="Disk map on the demo folder: its size, then its folders and files as boxes as large as their share, coloured by kind, with the list under them">
  <img src="docs/screenshots/22-share.png" width="23%" alt="Share over this network: a QR code and an address any browser on the same Wi-Fi can open, with Require a PIN, Allow uploads and Stop after idle">
  <img src="docs/screenshots/23-qr.png" width="23%" alt="The QR maker: a text code with Filet's badge in the middle, Save as picture, Share and Copy text, and a passphrase lock for messages only Filet opens">
</p>

<p align="center"><sub>
<b>Tools</b>, every tool on one page with a pin for the side bar &middot; <b>Disk map</b>, what
fills a drive, largest first &middot; <b>sharing to any browser</b> on your Wi-Fi from a QR code,
nothing installed at the other end &middot; and a <b>QR maker</b> for text, links, Wi-Fi,
contacts and messages locked with a passphrase
</sub></p>

<p align="center"><sub>
Screenshots use a seeded demo folder, not real files. The lists that are nothing <i>but</i>
personal data &mdash; recents, bookmarks, pinned shortcuts &mdash; are left out rather than
staged, and the share access codes are redacted. The banner at the top and the ringed copy above
are both built from these same files by <code>tools/make-glimpse.py</code>; the files themselves
are never annotated.
</sub></p>

---

## The tools

The things a phone file manager usually sends you to a PC for.

- **Archives** - open zip, 7z, RAR and tar like folders, see an extraction before it happens,
  edit a file inside one and save it back, and make zip (with AES-256) or 7z. RAR opens, but
  Filet cannot create one, and a 7z cannot be given a password here.
  Use zip if the archive needs a password. Both are licence limits, measured in
  [`core-native/`](core-native/README.md). Any part of a split set opens the whole set, sets can
  be merged, split and checked, and a damaged archive is read past the damage
- **The Locker** - a drive sealed with your password, opened with it or your fingerprint. Every
  file is sealed under its own key, and a recovery key and a backup file keep you from being
  locked out
- **Disk map** - what fills a drive: folders and files largest first with a bar for their share,
  the largest files, and a breakdown by type
- **App packages** - inspect one before installing it, read and edit its smali and manifest,
  then rebuild, re-sign and install it on the phone
- **Hex and pictures** - a hex editor whose edits are staged until you save, and an image editor
  that crops, draws, rotates and adds text
- **PDF passwords** - lock a PDF, or change or remove its password
- **Tags** - music tags and cover art, and PDF and Office properties, read and written without
  touching the original until the new copy checks out
- **Lua scripts** that can only touch what they declared, approved by you before they run, with a
  terminal that shows their output live

---

## The viewers

Filet opens a file rather than handing it away, and every viewer works the same inside an archive
or on a network share.

- **Documents** - Markdown, Word, PowerPoint, PDF and spreadsheets, with pinch zoom. A link to
  another file opens it, and Back returns you to the exact spot
- **Code and text**, highlighted, in a real editor
- **Pictures, video and music**, swiped through together, with Filet's own video player and
  playlists from your own files
- **A QR scanner** that shows what a code really is - a payment code shows who it pays - and a
  **QR maker** for text, links, Wi-Fi, contacts and messages only Filet can open

---

## Finding things

- **Whole-phone search in milliseconds**, fuzzy and typo-tolerant, ranked by what you actually
  open. `dwnld` finds Downloads
- **A query language** - `type: size: modified: in: pkg: perm: inzip: dup:` with AND, OR and NOT.
  Bad syntax falls back to a plain search instead of an error
- **Every hit is checked against the disk before it is shown**, so a stale index never shows you
  a stale result
- **New files** - not when a file was made, but when it turned up on your phone
- **Photos, videos and music from the whole phone**, grouped by date, latest first
- **Shortcuts that survive a move.** A pinned shortcut follows its file when the file moves, and
  says so when it is deleted

---

## Your phone and your network

- **Portal** - send files to anyone by a link or a QR code. They are sealed on the phone and
  carried by free file hosts, and whoever opens the link needs only a browser
- **Nearby and Fast share** - phone to phone over the same Wi-Fi, no internet needed, with the
  other phone choosing which files to take
- **Share to any browser** on your network, with nothing installed on the other machine. A PIN
  by default, a QR code to open it, every session listed and revocable, and a 4 GB video
  streamed without a copy
- **Host this phone as a drive** on your PC.
  **[Filet Desktop Network Tool](https://uukjtisa.github.io/filet/pc)** for Windows finds the
  phone, mounts it as a drive letter in Explorer and shares the PC's folders back
- **Mount other machines** over WebDAV, SMB, SFTP and FTP, as a storage tile beside internal
  storage. WebDAV is proven against a real server; SMB, SFTP and FTP are written and are the
  next thing to be proven against real ones - see below
- **Network check** - when a device can't be reached, it says whether it is Filet or the
  network, and how to fix it

---

## Where it's going

The big pieces still to come.

- **Network drives that just work** - find a PC by its name instead of its IP address, and the
  phone itself showing up in Windows' Network folder
- **Android/data and Android/obb** opened on Android 11 and newer, through Filet's own elevated
  access
- **Cloud drives** - OneDrive or Dropbox first, then Google Drive, browsed, searched and copied
  exactly like a local folder
- **APK reverse engineering, taken much further** - a code editor with jump-to-definition and a
  symbol pane you drive without the keyboard, and split packages (XAPK, APKM, APKS) merged into
  one installable APK
- **An automation server** - an agent on your network driving Filet end to end: files, Lua, and
  a smali-level change to an app, rebuilt and installed without a hand on the phone
- **More viewers**, and better ones

---

## Installing it

Get the APK from **[Releases](https://github.com/uukjtisa/filet/releases/latest)**. Android 8.0
or newer. `filet-<version>.apk` runs on every phone; the ones with a processor in their name are
smaller, and Filet picks the right one itself when it updates. Android asks you to allow installs
from this source, and Play Protect may warn about it -
[here is why](#why-play-protect-warns-about-filet). After that,
**About > Check for updates** asks GitHub for new versions.

---

## Building it yourself

You'll need the Android SDK and a JDK 21. Android Studio's bundled JBR is the one that's known
to work, and `gw.sh` points `JAVA_HOME` at it.

```bash
git clone https://github.com/uukjtisa/filet
cd filet
./gw.sh :app:assembleGithubDebug
adb install -r -g app/build/outputs/apk/github/debug/app-github-debug.apk
```

Two flavours:

- **`github`** has the in-app updater
- **`fdroid`** compiles it out, because F-Droid forbids an app that updates itself

Debug builds get a `.debug` application ID so they sit beside a release one. `minSdk 26`,
`targetSdk 37`, Kotlin 2.2, Compose Material3.

### Running the checks

```bash
./gw.sh :core-vfs:test :core-index:test :app:testGithubDebugUnitTest   # JVM suites
node tools/check-all.mjs                                               # every source checker
./tools/run-gates.sh <adb-serial>                                      # on-device tests
```

---

## Permissions

Every permission the APK carries, including the ones Android's own libraries add, and what uses
it.

| Permission | What uses it |
|---|---|
| All-files access (and the older storage permissions on Android 12 and below) | Browsing. Filet works without it, but then only folders you pick by hand are visible |
| Notifications | Music controls, the progress of a job you started, and the update notice |
| Camera | The QR scanner, and nothing else. Asked for on its first open, and optional |
| Internet, network state and Wi-Fi state | Network drives, sharing, Remotes, the update check, and Report a problem when you send one |
| Wi-Fi multicast | Finding other phones and servers on your Wi-Fi |
| Install packages | Only when you tap Install on an APK, or install an update. The system installer still asks |
| See all installed apps | The Apps tab, saving an installed app's APK, and telling you whether an APK is already installed |
| Foreground service: data sync | A full index you started, and a share while it is hosted. Both show a notification with Stop |
| Foreground service: media playback | Music that keeps playing with the app closed, and the lock-screen and earphone buttons |
| Wake lock, run at start-up | Added by Android's WorkManager library for the index tidy-up below, which it re-schedules after a restart. Nothing else starts at boot |
| Filet bridge | Filet's own. Only apps signed with the same key can hold it |
| Dynamic receiver | Added by AndroidX. Keeps Filet's internal broadcasts private to Filet |

### What runs without you asking

- **Opening the app** - one request to GitHub for a newer version, and at most twice a day while
  it stays open. Settings > Maintenance > Update notifications turns it off, and the F-Droid
  build has no update check at all
- **Every twelve hours, only while charging** with the battery not low - a sweep that keeps
  search current. Network shares you opted into get the same, on Wi-Fi only
- **When photos or other media change** - Android wakes Filet briefly so New files and search
  pick them up

Nothing else leaves the phone: no analytics, no ads, no crash uploads. Crash reports stay in
app-private storage and are mirrored to `/.filet_logs/` so you can read them, because a file
manager's stack traces carry your paths.

### Why Play Protect warns about Filet

Filet is installed from outside the Play Store and signed with my own key, and it asks for what
a file manager needs: all-files access, installing packages, seeing installed apps. That
combination is what Play Protect flags, whatever an app does with it.

You don't have to take this page's word for it. Every line of Filet is in this repository - read
it, or [build the APK yourself](#building-it-yourself) and install that instead.

---

## Credits

<div align="center">
<sub>Creator &amp; maintainer</sub><br>
<a href="https://github.com/uukjtisa"><img src="https://github.com/uukjtisa.png?size=200" width="100" alt=""><br><b>Niccc2007</b></a>
</div>

### Built on

Filet bundles ARSCLib (Apache-2.0), smali and dexlib2 (BSD), LuaJ (MIT), Apache
commons-compress (Apache-2.0), XZ for Java (public domain) and zip4j (Apache-2.0) for
the archive formats,
sora-editor (LGPL-2.1, linked unmodified), ZXing (Apache-2.0) for QR codes, CameraX
(Apache-2.0) for the scanner, Media3 ExoPlayer (Apache-2.0) as a second video player, with
FFmpeg's decoders through NextLib (GPL-3.0, in the GitHub build) for formats the phone cannot
decode, BeatRoot's beat tracker as carried in TarsosDSP (GPL-2.0-or-later
and GPL-3.0; the source is in `app/src/main/java/be/tarsos/dsp/beatroot`, with the file and
MIDI input removed), and a build of SQLite with FTS5 and trigram enabled. Full attribution is on the About screen in the app.

The document reader reads Markdown with commonmark-java (BSD-2-Clause) and its own extensions,
plus autolink-java (MIT) for bare addresses. Its alerts, lists and code highlighting are ported
from Mike Penz's multiplatform-markdown-renderer (Apache-2.0), whose list rendering began in Erik
Hellman's MarkdownComposer (MIT); its rounded inline code is ported from Saket Narayan's
extended-spans (Apache-2.0). Each ported file keeps its copyright and licence header. Pictures
load through Coil (Apache-2.0), with AndroidSVG (Apache-2.0) for SVG; code is coloured by
Highlights (Apache-2.0); the alert icons are Material icons (Apache-2.0).

Word, PowerPoint, Excel and CSV files are drawn as pages by silurus-ooxml (MIT, with MathJax and STIX
Two Math under Apache-2.0 for equations), and books by foliate-js (MIT, with zip.js and fflate). The
words in a PDF, to select and to search, are read by Mozilla's PDF.js (Apache-2.0, with Adobe's CMap
tables under BSD-3-Clause); Android draws its pages. All three are bundled as published under `app/src/main/assets/readers`, pinned by hash, and run in a page with
no network. Beside them are two fonts, Carlito (SIL Open Font License 1.1) and Caladea (Apache-2.0), which are
as wide as Calibri and Cambria, so an Office file that names those breaks its lines and pages where it
should on a phone that has neither.

RAR archives are read with libarchive's independent RAR readers (BSD-2-Clause), vendored in
[`core-native/`](core-native/README.md) at about 130 KB per ABI - the only native code in the app.

Elevated access pairs with the phone's own Wireless debugging through Muntashir Akon's
libadb-android (GPL-3.0-or-later or Apache-2.0) and its pure Java SPAKE2, spake2-java (LGPL-3.0),
both vendored in `core-adb/` with their licences, on the platform's own TLS in place of BouncyCastle
and Conscrypt. Filet Desktop ships adb from Android's platform-tools (Apache-2.0), fetched at build
time from a pinned release, to start it over USB. It makes a phone's drive on Windows itself with
[WinFsp](https://github.com/winfsp/winfsp) by Bill Zissimopoulos (GPL-3.0 with its FLOSS exception),
whose unmodified installer it carries, fetched at build time from a pinned release, so the drive shows
the phone's own free space and takes files over 4 GB. WinFsp's source is in that repository.

Every one of those is compatible with GPL-3.0, and `tools/check-licences.mjs` fails the build
if a dependency is added that is not. That check is also where the RAR decision is recorded:
the available Java decoders carry the UnRAR licence, which restricts what the software may be
used to build, and a GPL-3 project cannot accept that restriction.

---

## Licence

GPL-3.0. See [`LICENSE`](LICENSE). The libraries Filet is built on and their licences are listed
under [Built on](#built-on).
