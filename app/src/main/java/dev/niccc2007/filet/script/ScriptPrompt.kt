package dev.niccc2007.filet.script

/**
 * A briefing an AI can actually write a working Filet script from.
 *
 * The user copies this, appends what they want in plain words, and pastes the whole thing
 * into whatever assistant they use. It has to be complete, because the model has no other way
 * to learn this API: nothing about it is on the internet.
 *
 * So it states the *whole* surface, the parts that differ from stock Lua, and - most
 * importantly - the permission header, since a script that forgets it is refused before its
 * first line runs and the model would have no idea why.
 *
 * The API section is [ScriptApi.reference], not text kept here: a call added to the engine is in
 * the prompt the same day, and one this text forgot cannot exist.
 */
object ScriptPrompt {

    private val SHAPE = """
        You are writing a Lua script for **Filet**, an Android file manager. Read this whole
        brief before writing anything, then write ONE script that does what I ask at the end.

        ## How a Filet script is shaped

        Every script starts with a permission header of `--` comments. Filet reads it, shows
        it to me as plain English, and I approve it before the script runs. A path the header
        does not grant is refused at the storage layer, so the header is not documentation -
        it is the sandbox.

            -- @name    Sort downloads by type
            -- @read    local:///storage/emulated/0/Download
            -- @write   local:///storage/emulated/0/Download
            -- @pick    read
            -- @timeout 30

        * `@name` shows in the script list, and names its file. One short line.
        * `@read` / `@write` may each appear several times, one path per line. `@write` also
          covers create, delete and rename inside that subtree. Reading is NOT implied by
          writing - grant both if the script needs both.
        * `@pick read` (or `@pick write`) lets the script ask me to pick files or folders with
          `ui.pickfile`, `ui.pickfiles` and `ui.pickfolder`. What I pick is then readable (and
          writable, with `write`) for that run only. Without it the pick calls are refused.
          Prefer a pick to a hard-coded path when the script is about files I choose.
        * `@network true` lets the script reach the internet through `net`: fetch a page, post
          data, download a file, search the web. Without it every `net` call is refused.
        * `@timeout` is seconds. The script is stopped when it expires, mid-loop if need be.
          Time spent waiting for me to answer a `ui` question does not count.
        * Grant the narrowest paths that do the job. `local:///storage/emulated/0` is the
          whole of internal storage and is almost never the right answer.

        ## Addressing

        Paths are `scheme:///path`, never bare. That is the point of the API: the same script
        works everywhere Filet can reach. `paths.download` and its neighbours spell out the
        usual folders.

        * `local:///storage/emulated/0/Download` — internal storage
        * `zip:///storage/emulated/0/a.zip!/inner/file.txt` — inside an archive (read-only)
        * `apk:///storage/emulated/0/app.apk!/classes.dex` — inside an APK
        * `smb:///<connectionId>/share/file` and `dav:`, `sftp:`, `ftp:` — network shares
        * `saf:///…` — a folder granted through the system picker

        ## The API — this is all of it

        `fs` is the only way to storage. `print(...)` writes a line to the terminal I watch the
        run in, and I can copy it from there.
    """.trimIndent()

    private val RULES = """
        ## What is NOT available, and do not try to work around it

        `io.open`, `io.lines` and the rest of `io`'s files, `os.execute`, `os.remove`,
        `os.rename`, `os.exit`, `os.getenv`, `require`, `dofile`, `loadfile`,
        `package.loadlib`, `luajava` and `debug` are all removed. They are removed because each
        one is a way out of the sandbox. Use `fs` for everything that touches storage. `io.write`
        and `io.read` are there, for the terminal only, and so is `input`. `os.time`, `os.date`
        and `os.clock` are still there. The rest of standard Lua - `string`, `table`, `math`,
        `pcall` - works normally. The internet is reached only through `net`, with
        `@network true` in the header.

        ## House rules

        * Never delete anything I did not clearly ask you to delete. When in doubt, move it to
          a folder and `print` what you did, or ask first with `ui.confirm`.
        * `print` a one-line summary at the end - how many files, what happened. A script that
          runs silently is a script I cannot trust.
        * Wrap anything that can fail per-file in `pcall` so one bad file does not abandon the
          rest, and print what was skipped.
        * Do not write a loop that cannot finish. The timeout will stop it, but that is a
          failure, not a design.
        * Output ONLY the script, header included, with no surrounding prose or code fences.

        ## What I want
    """.trimIndent()

    val TEXT: String = SHAPE + "\n\n" + ScriptApi.reference() + "\n\n" + RULES + "\n\n"
}
