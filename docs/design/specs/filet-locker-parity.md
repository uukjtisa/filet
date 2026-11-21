# The Locker against the phone's own storage

What the phone's own storage can do, and what the Locker can do with the same file. Every row
either works sealed, leaves the Locker behind its ask, or is refused for a stated reason. Paths
are under `app/src/main/java/dev/niccc2007/filet/`.

Two rules decide every row:

1. **Inside stays sealed.** Anything that writes into the Locker writes through it
   (`locker/LockerProvider.kt`), so what it makes is sealed as it lands. Anything that needs a real
   file reads one from Filet's private cache, `cache/locker-open` (`data/FiletStore.kt`,
   `privateRoot`), which every lock empties and which `LockerPaths.isPrivate` counts as the Locker,
   so no path into it reaches recents, logs, the Activity history or a shared cache.
2. **Leaving asks.** A plain copy landing outside the Locker (another folder, another app, another
   phone, a host) comes with the Locker's ask: the password, or a fingerprint where fingerprint
   unlock is on. Each Locker has one switch for it. That ask is phase 2; until it lands, those rows
   are not offered, and an extraction aimed outside is refused by the card.

## Selection bar and hold menu

The rows of `browser/SelectionActions.kt`; a Locker selection keeps those in `IN_LOCKER`.

| Row | Phone storage | Locker, before | Locker, phase 1 | Phase 2 |
|---|---|---|---|---|
| Open location | yes | yes | yes | |
| Copy, Move | yes | yes, inside it | yes, inside it | out of it: asks |
| Rename, Details, Copy as path, Delete | yes | yes | yes | |
| Release | (Locker only) | yes | yes | asks |
| Extract | yes | no | **yes, into the Locker**; out of it the card refuses | out of it: asks |
| Extract to the other pane | yes | no | no | asks when the other pane is outside |
| Compress | yes | no | **yes**: a zip is written into the Locker as it is made; a 7z is built in the private cache first | |
| Metadata | yes | no | **yes**: tags are written back through the Locker | |
| Install | yes | no | no | asks |
| Open with | yes | no | no | asks |
| Share: Android Send, Fast share, Nearby, Portal | yes | no | no | asks; Nearby withdraws at a lock and comes back at the next open; Portal warns first |
| Add to gallery, Hide from gallery | yes | no | no, for good | gallery apps would list the file |
| Bookmark, Shortcut, Music (playlists, queue, beat maps), Change icon, Stage boards | yes | no | no, for good | each keeps the path in plain settings |
| Make a link | yes | no | no, for good | the link flow refuses a Locker target |
| New inside (tree view) | yes | no | no | not offered in the Locker by its own gate; New folder in a Locker folder works |
| PDF password | yes | no | no | pinned out by `PdfPasswordActionTest`; whether its rewrite is sealed is not yet checked |

## Opening a file

| File | Phone storage | Locker, before | Locker, phase 1 | How |
|---|---|---|---|---|
| Pictures, video, audio | yes | yes | yes | thumbnails sealed; video through `locker/LockerFd.kt`; audio's cache through `FiletStore.dirFor` |
| PDF, documents | yes | yes | yes | `ops/LocalCopy.kt`, into the private cache |
| Text and code | yes | yes | yes | saved through `graph.vfs.openWrite`, so sealed |
| A zip, jar or APK as a folder | yes | **no** | **yes** | read in place through ranges (`ops/RangedArchives.kt`), any size; its stand-in in the private cache |
| A tar, tar.gz or 7z | yes | **no** | **yes** | copied into the private cache (`ops/RemoteStaging.kt`, `privateDirOf`) |
| A zip inside a zip | yes | **no** | **yes** | the inner one copied into the private cache |
| An APK's details (label, permissions, signature) | yes | **no** | **yes** | the platform parser needs a path: a private copy |
| A split bundle (xapk, apks) | yes | no | yes | its base APK extracted into the private cache |
| Hex, HTML | yes | not checked | not checked | |

## What a lock leaves

Nothing readable. `LockerVault.lockNow` deletes `cache/locker-open` (stand-ins, staged copies, 7z
builds, PDF copies), `LockerVault.at` deletes it at process start, a Keep unlocked running out
ends in a lock, and `RangedArchives.forgetPrivate` drops the blocks of Locker zips held in memory.
`locker/LockerArchivesTest.kt` locks with all of it in place and checks.
