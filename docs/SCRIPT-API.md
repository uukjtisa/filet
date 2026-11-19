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
| The app | `filet.toast open go share copy refresh` | `@read` for a path |
| Asking | `ui.confirm ask choose pickfile pickfiles pickfolder` | `@pick` for picks |
| The terminal | `print`, `io.write`, `io.read`, `input` | - |
| The internet | `net.get post download search encode` | `@network true` (+ `@write` to download) |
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

## Measured against other tools

* **Tasker, Automate, MacroDroid**: triggers (a file arriving, a time, charging), notifications,
  variables kept between runs, intents.
* **Termux:API**: clipboard both ways, notifications, share, storage information, media scan.
* **iOS Shortcuts**: contents of a URL, make and extract archives, image conversion, the share
  sheet's input, text and dictionary tools, ask for input.
* **Python's standard library** (`os`, `shutil`, `zipfile`, `hashlib`, `datetime`, `re`,
  `urllib`, `input`): what a person who has written one script before expects to find.

Filet already covers files, hashing, dates, JSON, input and the web. What follows is what it
does not.

## Still missing, in the order worth building

1. **The selection in: `filet.selection()`.** The files selected when a script is run from the
   selection bar or the hold menu. The largest gap: scripts are about the files in front of the
   person, and today they reach them only through a pick. A selection is a person choosing, so it
   grants like `@pick` and needs the same header line. Needs a "Run script" entry on a selection.
2. **Archives: `zip.make(paths, into)`, `zip.extract(archive, into)`, `zip.list(archive)`.**
   Filet reads and writes archives already; a script can only read inside one, through `zip:///`.
3. **Media facts: `media.info(path)`.** When a photo was taken (EXIF), its size in pixels, a
   video's or song's length, a song's title and artist. Sorting photos by when they were taken
   rather than when they were copied is the script everyone writes first.
4. **Kept values: `store.get(key)`, `store.set(key, value)`.** A small store per script that
   outlives the run: the last time it ran, a counter, a list of what it already handled. Today a
   script needs `@write` somewhere just to remember one number.
5. **Notifications: `filet.notify(title, text)`.** A result that outlives the screen, for a long
   run or one started from a shortcut.
6. **Clipboard in: `filet.paste()`.** The text on the clipboard. Android allows it only to the
   app in front, which a running script is.
7. **Drive space: `fs.free(path)`.** Free and total bytes of the drive a path is on.
8. **CSV: `csv.read(text)`, `csv.write(rows)`.** Lua patterns cover most text work; CSV with
   quotes and commas inside fields is the one people get wrong by hand.
9. **Triggers.** Run a script when a file arrives in a folder (the New files watcher already
   sees it), at a time, or on Share to Filet. The largest piece: a run nobody started needs its
   own consent - the header approved once for unattended runs, and a log of each one.
10. **Images: `image.convert(path, format, into)`, `image.resize(...)`.** Useful, heavier, and
    Filet's image pipeline exists to build on.
11. **One script calling another: `script.run(name, args)`.** Composition, with the callee's own
    header still in force.

Never: a shell. `os.execute` and `luajava` stay out, because each one is a way round every
permission above.
