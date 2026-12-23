# How a Filet release is written

A release body is not a changelog file. It is **a screen inside the app**.

`ReleaseNotes.parse` renders it on the update sheet — headings, bullets, tables, block quotes,
links and centred image strips all draw — so for anyone who never opens this repository, the
release body *is* the only documentation of what changed. It is also the last thing somebody
reads before deciding to install an APK signed with a key no store vouches for.

Write it like that.

---

## The rules

**Write it like a flagship app writes one.** Plain, short, list-shaped. The reader wants to
know whether to tap Update, and the notes answer that and stop.

A release body has no narrator. Do not open with a thesis, a mood, a count of how many things
were fixed, or a sentence about what kind of release this is. These are all the same mistake:

> ~~"Repairs, and a video player that behaves like one. No new screens are pictured here."~~
> ~~"Eighteen things, every one of them something that went wrong in use."~~

The opening paragraph is one or two sentences of fact - what this update does, and anything
about installing it that cannot wait. Then the list. Every bullet is **the symptom** in bold
and what happens now, one sentence each. No preamble to a section, no commentary between
bullets, no closing remark.

**A patch release (x.y.z, z above 0) takes the short form:** the opening sentence, a `### Fixed`
list, and the support line. A patch is a repair with nothing to relearn, so it needs no
installing section and no word count; padding it to the full shape is the mistake. It still never
talks about the code.

Specifically, and each of these has been written here before:

| Do not | Instead |
|---|---|
| "This release focuses on..." | say what changed |
| "Eight fixes, every one of them..." | the eight bullets are the count |
| "No new screens are pictured here." | the no-pictures line the shape below already has |
| a wry aside about the bug | the symptom, then the fix |
| "we", "I", "you'll notice" | the app and the file, named plainly |

## What number the next one gets

| Bump | For |
|---|---|
| **Patch** (0.1.8 to 0.1.9) | repairs to what already exists, and nothing a user has to relearn |
| **Minor** (0.1.8 to 0.2.0) | a new screen, a new tool, or a change to what an existing screen shows by default |
| **Major** (1.0.0) | a claim that this is finished enough to depend on |

A version name is free text and a version code is a monotonic integer, so they are independent:
skipping a name costs nothing, and code 9 may carry the name 0.2.0. Nothing in the updater
reads the name for ordering.

**1.0.0 is not available while the README opens with an early-development warning.** A version
number is a claim about stability, and claiming one two lines above a paragraph saying things
are still being found wrong is a contradiction nobody has to point out twice.

**A staging version is one that collects fixes and is not published.** While a large release
is being built, fixes still have to reach a phone. They go onto a staging number that is built
and installed but never released; when the large one ships it carries them. If a fix in there
cannot wait, the staging version publishes on its own and the staging line moves on.

**STAGING: none.** 0.2.1 was the staging number after 0.2.0 and was never published;
everything it collected ships as 0.3.0, which the build now declares.

0.1.20 was the staging number through the redesign round and was never published; everything
it collected shipped as 0.2.0.

0.1.19 published on the staging number too, and it is the largest case this rule has covered:
a tree view, a rebuilt Aurora player and a Home screen that folds are all MINOR by the bump
table above. It went out on 0.1.19 for the reason 0.1.11 and 0.1.15 did - 0.2.0 is the
redesign release and spending it early leaves the redesign arriving as 0.3.0 with nothing to
explain the gap.

It is also the first release to ship something labelled **BETA**, and the label is on the
SETTING rather than only in the notes. Notes are read once, by whoever happens to read them;
a setting is read at the moment the thing it governs misbehaves, which is the only moment the
difference between "this app is broken" and "that part is new" is worth anything. A feature
that is not finished says so where somebody will be standing when they find out.

0.1.14 and 0.1.15 both published on their own, which is the case this rule already allows and
now the fourth and fifth time it has happened. 0.1.15 carried playlists - a new tab, which the
bump table calls MINOR - and went out on the staging number for the same reason the others did. It carried four player looks, a dock and a clipboard that holds more
than one thing — new screens, which the bump table calls MINOR — and went out on the staging
number for the same reason 0.1.11 did: 0.2.0 is the redesign release and spending it early
would leave the redesign arriving as 0.3.0 with nothing to explain the gap.

0.1.9, 0.1.11 and 0.1.12 were all staging versions and published anyway, which is the case this
rule already allows. 0.1.11 is the clearer example: it carried a metadata writer, an image editor and
a hex editor, which the bump table above calls a MINOR change rather than a patch. It went out on
the staging number instead, because 0.2.0 is the redesign release and is reserved for the round
that replaces every screen. A number is a promise about what somebody is getting, and spending
0.2.0 early would have meant the redesign arriving as 0.3.0 with nothing to explain the gap.

The 0.1.9 case, which set the rule:
the network work in it — one remote holding several addresses, and archives and APKs opening on
a share — was worth more to somebody on a second device than waiting for the redesign to finish
was worth to anybody. The staging line moves on rather than being deleted; 0.2.0 is unchanged.

**NEXT: 0.9.0** - MINOR: new functionality that leaves existing setups working. Word, PowerPoint,
Excel, books and comics get screens of their own with text that can be selected, Elevated access opens
Android/data and takes an app back a version with its data kept, app bundles open and merge, and a
release carries an APK per processor.

0.8.2 was PATCH, numbered as one on purpose: the text editor turned away any file over 12 MB
or with a line too long to hold, and big-file mode removes that limit without adding a screen of its
own, a setting or a format; and Add a place, which in 0.8.0 asked for a user and password a Filet
share did not need, gets its Account switch back. 0.8.1 is skipped, since tags only have to rise.

0.8.0 was MINOR: new functionality that leaves existing setups working. Shares can ask for
a user name and password on top of the access code; Add a place lists what is on the Wi-Fi, takes a
PC's name, tests before saving and types the port apart from the address; FTP becomes a kind of its
own; and new tabs open beside the current one by default, with a swipe past either end of the strip
opening a Home tab. Saved remotes keep working unchanged, which is why it is not MAJOR.

0.7.0 was MINOR: new screens (Albums and Artists pages, Clean up metadata, the Bin page), new tool
features (Disk map's filter, duplicates, export and changes since a walk, Portal's new hosts) and
changes to what existing screens show by default (Playlists becomes Music everywhere, pages open in
a tab beside the current one).

0.6.1 was PATCH: a repair and nothing to relearn. The update check reads GitHub's releases
feed when the API refuses, so a network that spent GitHub's hourly allowance no longer reads as no
connection.

0.6.0 was MINOR: new optional settings and new ways to use existing screens (one-handed
mode on every list, rearranging Up next and playlists, the landscape bar placements, the up row,
the slim selection bar, operations in the notification shade). Elevated access, once planned as
0.6.0, takes the next number.

0.5.1 was PATCH: a repair and nothing to relearn. Sharing and PC hosting no longer get Filet
closed after Android 15's six hours a day for their kind of service (#77).

0.5.0 was MINOR: new screens (the Tools page, Portal's sending sheet and link page, the
Locker), new tools (Portal, Network check, the QR maker) and changes to what existing screens
show by default (Viewers in parts, the side bar's Tools fold). Between a release and the next
decision this line names the release just made, because a number written here before it is
approved is exactly the undecided version the rule exists to stop. `check-version` accepts that
only while the build is still on the release; the first commit that bumps the build needs the
next number written here first.

0.4.0 was MINOR. The 0.3.1 patch never shipped on its own: the batch after it added new
functionality - tap actions per view, streaming from network drives, the floating selection
pill, Details for several items, the icon size slider, the back-to-top pill - so the release
that carries both is MINOR by the table below, and 0.3.1 is folded into it rather than spent.

0.3.0 followed the bump table as written, with no exceptions for a number being reserved: the
staging habit above spent 0.1.9 to 0.1.19 on releases the table called MINOR, and a version
number that does not say what changed is not doing its job. It carried videos opening paused
under a preview, selection in Categories and New files, and a sound sheet with effects - a
change to what an existing screen shows by default, and new tools - so it was MINOR. The fixes
the 0.2.0 notes promised for 0.2.1 rode in it, and its notes said so in the first section.

0.2.0 was the redesign release. It replaced the visual language of every screen and changed
what a file row shows by default.

Decision: the brand-new tools drawn in the same round - a storage tool, the metadata writer's
screen, the appoint tray, an XAPK inspector, an app icon picker and an intro - follow on 0.2.x
instead of holding 0.2.0. The number promises that every screen somebody already knows has its
new look, and that promise is kept; a tool that never existed before is a feature, and waiting
for six of them would hold back a finished redesign for work that replaces nothing.
`tools/check-version.mjs` reads that line, so the decision lives in one place.

## Two release lines in one repository

The desktop companion tool ships from this repository and **does not ride on the app's
releases**. They are different products on different schedules: a fix to the phone app has
nothing to do with the network tool, and making one wait for the other either holds up a fix or
publishes a version of the tool in which nothing changed.

| Line | Tag | Carries |
|---|---|---|
| The Android app | `v0.1.11` | `filet-<version>.apk`, and one APK per processor: `filet-<version>.<abi>.apk` |
| The desktop tool | `filet-desktop-network-tool-v0.1.0` | the Kotlin/JVM build, which runs wherever a JVM does |

A GitHub release list sorts by date, so the two appear interleaved and each is obviously
labelled by its own tag. Neither buries the other, and `Releases ▸ latest` still resolves to
whichever is newest overall - which is why the tag shape is not cosmetic.

**The tag shape is load-bearing in two places, and both are enforced:**

- `ReleaseTags.kt` is what the in-app updater filters on. Without it the tool's tag parses as
  an ordinary version, beats the app's, and every phone is offered an update whose release
  carries no APK. There is a test for exactly that.
- `check-release.mjs` partitions on the same rule before asking any question about the app's
  version, and reports a tag matching neither shape rather than guessing.

**A tag of neither shape is a release nobody can find.** `nightly`, `filet-v1.0`, `desktop-v2`
all fail the check. Use one of the two shapes or add a third deliberately, in both places.

**Every desktop release carries an `update.json` beside its installer.** Make it from the finished
MSI and the notes, and upload both: `node tools/make-desktop-update.mjs <msi> <version> <notes.md>`.
The tool reads GitHub's release feed and this file, so a network that has used up the API's 60
questions an hour still finds the update. Without the file it falls back to the API.

The desktop tool gets its own sideload updater, the same shape as the app's, reading its own
line. Its version numbering is its own: the tool at 0.3.0 says nothing about the app at 0.1.11,
and trying to keep them in step would mean releasing one to describe the other.

## The order of operations, which is not optional

Releases 0.1.5 and 0.1.6 both turned the repository's checks red for a while, for the same
reason, and it was sequencing rather than anything wrong with either release.

`check-release.mjs` fails a build whose version carries **a tag with no release behind it**,
because that is exactly what "tagged it and forgot to publish" looks like and it is worth
catching. CI fires on the push to `main` and reaches that check a few minutes later. So pushing
the commit, then pushing the tag, then creating the release puts the check inside a window
where the tag exists and the release does not — and it fails, correctly, on a release that was
seconds from being fine.

**So the tag is never pushed by hand.** The release API creates it:

1. `git push` the commit. CI starts. At the check it sees a version ahead with **no tag**,
   which is reported as *in flight* and passes.
2. `POST /releases` with `tag_name: vX.Y.Z` and `draft: true`. A draft makes no tag, and no phone
   sees it.
3. Upload the five APKs, **the universal one first** (below).
4. Read the draft back from `GET /releases?per_page=20`, signed in, which is the list phones read,
   and give its file names to the checker in the order they came:
   `node tools/check-release.mjs --assets X.Y.Z <name> <name> …`
   - **ASSETS OK**: go on.
   - **DON'T PUBLISH**, because the first `.apk` isn't `filet-X.Y.Z.apk`: delete the four small ones
     from the draft and run it again. The universal one goes out alone.
5. Publish it: `PATCH /releases/<id>` with `draft: false`. GitHub creates the tag itself.
6. `node tools/check-release.mjs` and `node tools/check-releasedoc.mjs` locally.

The workflow triggers on `push: branches: [main]` and not on tags, so step 2 starts no second
run. If a run is already red from an earlier ordering mistake, re-run it once the release
exists — the check is a fact about the repository, not about that moment, so it passes.

### The five APKs

`./gw.sh :app:assembleGithubRelease --max-workers=1` writes them to
`app/build/outputs/apk/github/release/`. One worker, or it can hang for good: the Android plugin packs
the five at once out of one pool of threads, and each one's signing then waits for a thread that is
waiting for another one's file. The build refuses to start with more.

| File | Runs on |
|---|---|
| `filet-X.Y.Z.apk` | every phone; the one to give somebody who doesn't know which |
| `filet-X.Y.Z.arm64-v8a.apk` | nearly every phone since about 2017 |
| `filet-X.Y.Z.armeabi-v7a.apk` | 32-bit ones |
| `filet-X.Y.Z.x86_64.apk`, `filet-X.Y.Z.x86.apk` | emulators, some Chromebooks |

All five have the same version code, so any of them installs over any other. The app asks for its
own by name (`ApkPick`) and falls back to the universal one.

**The names and the order are load-bearing.** Every Filet up to 0.8.2 takes the first `.apk` the API
lists. GitHub lists files by name, not by upload, and says so nowhere, which is why step 4 reads it
back. The processor follows a **dot**: with a dash, `filet-0.9.0-arm64-v8a.apk` sorts ahead of
`filet-0.9.0.apk`, and a 32-bit phone would download an APK it can't install.

**Never `git push origin vX.Y.Z`.** It is the one command that opens the window.

**Pictures only when there is something new to show.** A release of pure repairs has nothing
to photograph, and filling the strip with shots of screens that did not change is how a
gallery goes stale.

**The first line names the best thing in the release. Never what the release lacks.**

This rule has been wrong in both directions, and the second version is the one to learn from.
Pictures were once mandatory, which padded repair releases with shots of unchanged screens.
The fix made them optional but required the absence to be *declared* up front — *no new
screens in this one* — on the reasoning that a stated claim beats a silence.

It does not, and asking who reads the notes is enough to see why. Somebody opening them has
already decided to care about the update. The first thing they read being a disclaimer about
what is missing frames the whole release as thin before they reach one real change. The absence
of screenshots is a fact about the pictures: it is not news, and it needs no sentence at all.

So there is no opener to write and no apology to make. Name the change:

| Not this | This |
|---|---|
| "No new screens for this one, but…" | "Music keeps playing when you close the player." |
| "Nothing visual this time — mostly fixes." | "Copying to a share no longer stalls on big folders." |
| "This one is mostly internal." | "Folders with thousands of files open straight away." |

**Every release body ends with the support line.** A release page is where somebody arrives
having decided the app is worth installing, which is the one moment the question is fair to
ask - and it is the page people actually land on, unlike the foot of a long README. It goes
after Known limits, never before the changes, and reads the same every release:

> Filet is free and made by one student. If it helped you, supporting me on
> [Ko-fi](https://ko-fi.com/thethirdy2007) helps me keep going and keep sharing what I build. It
> means a lot.

`check-releasedoc.mjs` requires the Ko-fi link.

`check-releasedoc.mjs` enforces the opener rule from **0.1.13 onward**. Releases published before that keep
the opener the old rule asked for; nothing already public is rewritten.

**Open with pictures when there ARE any.** A centred `<div>` of `<img>` tags becomes one screenshot strip in the
app. Show what changed: a release that adds a screen should show that screen. Point the `src`
at `raw.githubusercontent.com/uukjtisa/filet/<tag>/docs/screenshots/…` — pinned at the tag, not
at `main`, so the body cannot quietly change meaning when the screenshots are next refreshed.

**Screenshots use a seeded demo folder, never real files.** Same rule as the README. A release
page is more public than the README, not less.

**Be detailed about what changed and what it means.** Every fix gets the symptom somebody would
have hit and what happens now instead. Every new feature gets what it does and when it matters.
If a release fixes six things, all six are listed.

**Do not be detailed about the code.** No diffs, no line numbers, no file paths, no function
names, no patch-by-patch narration.

> "The bookmark for a `.pptx` opened it as a folder, because the decision about what a bookmark
> points at was made from the icon rather than from the file. It opens in the viewer now."

is the right altitude. `Bookmarks.kt:212` is not.

**Say what it cannot do.** If a format is unsupported, a permission is needed, or something is
known broken, the release body is where somebody finds out — before they install, not after.

**The test:** somebody who has never opened this repository should finish the notes knowing
whether the update is worth taking, and never once need to look at the source.

---

## The shape

```markdown
<div align="center">
<img src="…/docs/screenshots/01-browse.png" width="31%" alt="Browsing with thumbnails">
<img src="…/docs/screenshots/03-search.png" width="31%" alt="Whole-device search">
</div>

One paragraph saying what this release is. This is also what a notification shows, so it has
to stand on its own.

### What is new
- **The thing.** What it does, and when it matters.

### Fixed
- **The symptom somebody hit.** What happens now instead.

### Installing
Android 8.0 or newer. `filet-<version>.apk` runs on every phone; the others are smaller, each for one processor. …

### Known limits
…
```

`node tools/check-releasedoc.mjs` checks the published body against this. It is a blunt
instrument — it can see whether there are images and sections and whether the prose is talking
about source files, and it cannot see whether the writing is any good.

---

## Why this file exists

A release body is a formatted document with images in it, rendered on a screen - not a
changelog.

The rule comes from Trawl, which has the same renderer and the same reason for it. Both apps are
sideloaded, neither has a store listing, and in both the release body is doing a job that a
store description would otherwise do. It is written down in the repository rather than only in
the agent instructions so that it outlives any one session and applies to the next app too.
