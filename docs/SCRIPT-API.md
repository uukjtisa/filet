# Filet's script API: what it has, and what it still lacks

A Filet script is Lua with one door to storage (`fs`, checked against the permission header at
the VFS boundary) and a few doors to the app (`filet`, `ui`). This page is the survey of what
that surface needs to do real work, measured against what other automation tools give a script.
The calls themselves are written down once, in `script/ScriptApi.kt`, which feeds the API page,
the AI prompt and the editor's suggestions; `ScriptApiTest` fails when it and the engine differ.

## What a script can do

| Area | Calls | Needs |
|---|---|---|
| Files | `fs.list stat exists isdir size read write append mkdir delete rename copy move find walk hash` | `@read`, `@write` |
| What a file is | `fs.type`: kind and type from the first bytes, the name where they say nothing, and whether the two agree | `@read` |
| How much a folder holds | `fs.total`: bytes and files under it, and whether the count reached the end | `@read` |
| Paths | `fs.join parent name ext`, `paths.*` | - |
| The app | `filet.toast notify open go share copy refresh` | `@read` for a path |
| Asking | `ui.confirm ask choose pickfile pickfiles pickfolder` | `@pick` for picks |
| The terminal | `print`, `io.write`, `io.read`, `input` | - |
| The internet | `net.get post download search encode` | `@network true` (+ `@write` to download) |
| Archives | `zip.list extract make`: every format Filet browses; zip and the tar family made | `@read` on the archive, `@write` where it goes |
| What a photo or song says | `media.info`: when it was taken, its size, its length, title, artist, album, every tag | `@read` |
| Values kept between runs | `store.get set`, the script's own, up to 256 KB | - |
| Data | `json.encode decode`, Lua's `string`, `table`, `math`, `os.date/time/clock` | - |

### Decisions behind the latest calls

* **`fs.type` reads the bytes.** The browser goes by the extension because it lists thousands of
  rows; a script asks about one file, and the files a script is written for are exactly the
  misnamed ones (a photo saved as `.bin`, a zip called `.dat`). Zip-based formats (APK, DOCX,
  EPUB) keep the name's answer, which is more exact than "archive".
* **Terminal input is answered in the terminal.** `input` and `io.read` wait for a line typed
  under the output, echo it into the output, and stop the clock while they wait, as `ui` does.
  A run started with no terminal on screen (a shortcut, a hold menu) gets the same line as a
  card, so it can still be answered.
* **`io` is back, without files.** What was removed from `io` was its file half, which went
  round the permission check. `io.write` and `io.read` reach only the terminal.
* **Search needs no key.** `net.search` reads DuckDuckGo's plain HTML results, so nothing secret
  lives in the app or in a script. The cost is a parser that follows a page meant for people;
  `ScriptNetTest` pins it, so a change on their side is found quickly.
* **Network is all or nothing, and named.** `@network true` is shown on the consent card as what
  it allows: fetching pages, sending data, downloading and searching. A finer grant (one host)
  would be honest only if every redirect were checked against it too; not worth it yet.
* **Downloads are leashed.** Stop and the time limit reach a download between chunks, which they
  cannot do inside a blocking read, and a failed download leaves no half file behind.
* **Archives go through the browser's own readers and writers.** A script lists and extracts
  every format Filet browses, and makes zip and the tar family, the ones a writer can stream. 7z
  is not offered: it has to be built in scratch space and copied, which is the Compress dialog's
  job. The archive has to be on the phone's own storage, as it does for the browser.
* **Reading inside an archive is reading the archive.** `zip.list` gives each member's path, and
  `fs.read` accepts it when the script may read the archive. Writing a member stays a write on the
  archive's own path.
* **`zip.extract` makes a new folder**, named after the archive and numbered when taken, as
  Extract does. Extracting straight into a folder would replace same-named files, silently, every
  time the script ran. A member named to climb out (`../..`) is refused. One extraction may write
  up to 2 GB, so a zip bomb ends there and not on a full phone. `zip.make` refuses a name that is
  already there. A failure, Stop or the time limit leaves no half archive and no half folder.
* **`media.info` reads the file's own tags with the Details screen's readers**, so a script and
  the screen never disagree. A video's length and frame size and a song's length come from
  Android's reader, for a file with a path on the phone. `taken` is in seconds, the unit of
  `os.time` and `os.date`, read in the phone's time zone as the camera wrote it. A photo turned a
  quarter by its EXIF gives its width and height as it is seen.
* **`store` needs no header line.** It is one small file per script in Filet's private storage,
  reaching nothing a person keeps. It is read on the first call and written once when the run
  ends, however it ends, so a counter set in a loop writes one file. Deleting the script forgets it.
* **`filet.notify` is one notification per script.** It is tagged with the script's name, so
  "50%" then "Done" updates it rather than stacking, and two scripts never replace each other's.
  It returns false when notifications are off for Filet, so a script can fall back to a toast.

## Measured against other tools

* **Tasker, Automate, MacroDroid**: triggers (a file arriving, a time, charging), notifications,
  variables kept between runs, intents.
* **Termux:API**: clipboard both ways, notifications, share, storage information, media scan.
* **iOS Shortcuts**: contents of a URL, make and extract archives, image conversion, the share
  sheet's input, text and dictionary tools, ask for input.
* **Python's standard library** (`os`, `shutil`, `zipfile`, `hashlib`, `datetime`, `re`,
  `urllib`, `input`): what a person who has written one script before expects to find.

Filet already covers files, hashing, dates, JSON, input, the web, archives, media facts, kept
values and notifications. What follows is what it does not.

## Still missing, in the order worth building

1. **The selection in: `filet.selection()`.** The files selected when a script is run from the
   selection bar or the hold menu. The largest gap: scripts are about the files in front of the
   person, and today they reach them only through a pick. A selection is a person choosing, so it
   grants like `@pick` and needs the same header line. Needs a "Run script" entry on a selection.
2. **Clipboard in: `filet.paste()`.** The text on the clipboard. Android allows it only to the
   app in front, which a running script is.
3. **Drive space: `fs.free(path)`.** Free and total bytes of the drive a path is on.
4. **CSV: `csv.read(text)`, `csv.write(rows)`.** Lua patterns cover most text work; CSV with
   quotes and commas inside fields is the one people get wrong by hand.
5. **Triggers.** Run a script when a file arrives in a folder (the New files watcher already
   sees it), at a time, or on Share to Filet. The largest piece: a run nobody started needs its
   own consent - the header approved once for unattended runs, and a log of each one.
6. **Images: `image.convert(path, format, into)`, `image.resize(...)`.** Useful, heavier, and
   Filet's image pipeline exists to build on.
7. **One script calling another: `script.run(name, args)`.** Composition, with the callee's own
   header still in force.

Never: a shell. `os.execute` and `luajava` stay out, because each one is a way round every
permission above.
