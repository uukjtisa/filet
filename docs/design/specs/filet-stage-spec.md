# Stage: translation spec

The approved design is `docs/design/mockups/filet-stage-mock.html`. This document says how it becomes code: what is built, where it lives, which existing pieces it reuses, every place it must be hooked into, the rules that are pure functions with tests, and the order of work. Where the mock and this spec disagree, the mock's decisions list wins and this spec is corrected.

## 1. What Stage is

A Stage is a dark board on which several videos, pictures and songs play at once. Each item on it is a **tile**. Tiles float, snap, resize and turn; each carries the video player's controls shrunk to its size and a ⋮ of its own. A Stage is saved by itself and reopens exactly as it was left. The **Stages** page lists every Stage.

Media only: videos, pictures (an animated GIF or WebP moves) and songs. Documents, text, code, PDFs and archives are refused by every way in, because their scrolling and typing would fight the board's own drag, resize and turn.

## 2. Decisions, in order

These are the mock's, restated so this file is complete on its own.

1. Name: **Stage**. The page that lists them: **Stages**. Menus say "Add to Stage ›" and "Move to Stage ›". Home-screen label: "Filet Stages".
2. Media only (above). Songs are drawn as a slim bar, not a square.
3. Tiles float anywhere and **snap**: an edge to another tile's edge, an edge or centre to another tile's centre line, and every edge to a soft grid. Snapping engages within 8 dp on screen at the current zoom and lets go when the finger moves past it.
4. **Sound**: every tile plays its own sound at the same time. Each tile has Mute and its own volume, both in its ⋮. The Stage's bar has Mute all / Unmute all, which does not overwrite any tile's own mute: unmuting all brings each tile back to what it had.
5. **Tile controls**: the video player's controls shrunk to fit. Play/pause, a seek line, time, Loop, Mute and Fill the screen. They appear on a tap and fade after 3 s of no touch. The ⋮ appears with them. At a size too small for all of them, they drop in this order: time, then Loop, then Mute, then the seek line. Play/pause and ⋮ never drop.
6. **Turning**: a two-finger twist turns a tile freely and clicks to 0°, 90°, 180° or 270° within 6°. ⋮ also has Turn 90° for one hand.
7. **The board** is larger than the screen. Dragging the empty dark moves it, and pinching the empty dark zooms it from 25% to 300%. **Fit all** zooms and moves so every tile is in view with a margin.
8. **The Stage's bar**: Back, the Stage's name (tap to rename) with its counts under it, Play all / Pause all, Mute all / Unmute all, Restart together, Fit all, ⋮ (Rename, Add, Delete Stage).
9. **Saved automatically** after every change, with a debounce of 500 ms. Reopened exactly as left: tiles, places, sizes, turns, mutes, volumes, loops, speeds, and where each video and song had got to.
10. **The Stages page** lists every Stage as a card with its layout drawn in miniature, its counts, and whether it is playing. Holding a card gives Open, Play all / Pause all, Stop all, Mute all, Rename, Duplicate and Delete. **Stop all** stops every tile and puts each one back to its start. **Pause all** keeps where they are.
11. **Loop is on for every new tile on a Stage**. It is switched per tile in its ⋮ and remembered for that tile on that Stage. It is a setting of its own and shares nothing with the video player's Loop.
12. **Ways in**:
    - the + on a Stage opens the add tray (recent videos, recent pictures, Filet's own picker);
    - a selection's More and a hold menu offer **Add to Stage ›** (New Stage, then each Stage);
    - the video player's ⋮ offers **Move to Stage ›**, which carries the video on from where it was and closes the player.
13. Decided without asking, and kept:
    - **The phone's limit.** A phone decodes only a few videos at once. Past the limit, the tile touched longest ago pauses on its last frame and says "Paused. This phone plays N videos at once. Tap to play this one instead." Tapping it swaps it in, pausing the next least recently touched.
    - **Leaving Filet** follows the video player's Uninterruptible switch. Off: the Stage pauses when Filet leaves the screen, and resumes the tiles that were playing when it comes back. On: it plays on.
    - **Fill the screen** (in ⋮, or a double tap on a tile) shows one tile alone with the video player's full controls. Back, or a second double tap, puts it back where it was.
    - **New tiles** land in the free space nearest the middle of what is on screen, never on top of another tile.
    - **A missing file** (moved or deleted) leaves its tile in place, dimmed, saying "Missing", with Take off the Stage in its ⋮. The Stage never drops a tile silently.
14. Decided while writing this spec:
    - **Filet's music player pauses when a Stage starts playing**, as it does for the video player. The Stage's songs play inside the Stage, never through the music player's queue, notification or mini player.
    - **One audio focus for the whole Stage**, not one per tile. A call or another app's sound pauses the Stage as a whole, and resumes it when the focus comes back, as `VideoFocus` does for one video.
    - **Tiles draw through `TextureView`, never `SurfaceView`.** A `SurfaceView` is a separate layer that neither turns nor scales with the layout, so a turned or zoomed tile would draw its picture unturned, in the wrong place. Section 5.3 has the engine change this needs.
    - **One Stage plays at a time.** Opening a Stage, or Play all on a Stages card, pauses any other Stage that is playing.

## 3. Where it lives

A new package, `app/src/main/java/dev/niccc2007/filet/stage/`.

| File | What it holds |
|---|---|
| `StageModel.kt` | The data: `Stage`, `StageTile`, `TileKind`, and the board's view state. Pure Kotlin, no Android. |
| `StageStore.kt` | Saving and loading: one JSON file per Stage under `filesDir/stages/`, plus an index. Reads and writes off the main thread. |
| `StageRules.kt` | Every decision that can be wrong, as pure functions with tests: snapping, angle snapping, placement of new tiles, Fit all, the decoder budget, which controls fit a tile, the miniature's layout, and what a selection may add. |
| `StageScreen.kt` | The board: the bar, the canvas, the tiles, gestures, the add tray. |
| `StageTiles.kt` | The three tile composables (video, picture, song) and their controls. |
| `StagePlayers.kt` | The players behind the tiles: one engine per playing video or song, the decoder budget, the audio focus, pause and resume as a whole. |
| `StagesScreen.kt` | The Stages page: the cards, the miniatures, the hold menu, New Stage. |
| `StageMenus.kt` | The tile ⋮ for each kind, and the `SelectionAction` for Add to Stage › and Move to Stage ›. |

Tests go under `app/src/test/java/dev/niccc2007/filet/stage/`: `StageRulesTest.kt` and `StageStoreTest.kt`.

## 4. The data

```kotlin
enum class TileKind { VIDEO, PICTURE, SONG }

data class StageTile(
    val id: String,                // random, stable for the tile's life
    val path: String,              // VPath.toString(); the file it shows
    val kind: TileKind,
    val x: Float, val y: Float,    // the tile's centre, in board units (1 unit = 1 dp at 100%)
    val w: Float, val h: Float,    // its size before turning, in board units
    val turn: Float,               // degrees, 0 until turned; kept as set, not normalised
    val z: Int,                    // drawing order; Bring to front gives it the highest
    val muted: Boolean = false,
    val volume: Float = 1f,        // 0..1
    val loop: Boolean = true,      // decision 11
    val speed: Float = 1f,
    val fill: Boolean = false,     // Fill the tile (crop) instead of Fit (letterbox)
    val positionMs: Long = 0,      // where it had got to; songs and videos
    val playing: Boolean = true,   // whether it was playing when last left
)

data class Stage(
    val id: String,
    val name: String,              // "Stage 1", "Stage 2"... until renamed
    val tiles: List<StageTile>,
    val created: Long,
    val opened: Long,              // last opened, for the Stages page's order
    val boardX: Float, val boardY: Float, val zoom: Float,  // the view as left
    val allMuted: Boolean = false, // Mute all; each tile's own `muted` is kept under it
)
```

A song's tile has a fixed height (the slim bar, 44 dp) and only its width changes. A picture has no `positionMs`, `loop`, `speed` or `volume`; they are ignored for it.

**The JSON** carries a `"v": 1` version. A field that is missing reads as its default, and a field that is not known is kept when the file is written back, so an older Filet does not destroy what a newer one wrote.

**Export**: Stages do not travel with Export, as playlists do not. Both are lists of this phone's paths kept in files of their own, and on another phone every tile would be Missing. If playlists ever join Export, Stages join in the same change, and a path that does not exist there shows as Missing (decision 13), never dropped.

## 5. How it is built

### 5.1 The board

- One `Box` filling the screen under the bar, with a `graphicsLayer` for the board's move and zoom (`translationX/Y`, `scaleX/Y`, origin at the top left).
- Tiles are children placed by `Modifier.offset` and `size` in board units, turned with `graphicsLayer { rotationZ = turn }` around their centre, and drawn in `z` order.
- The dotted ground is drawn once with `drawBehind`, at the board's scale, so the dots move and zoom with it.
- **Gestures**, one `pointerInput` on the board:
  - a touch that lands on no tile drives the board: one finger moves it, two fingers zoom it about their centre;
  - a touch on a tile drives that tile: one finger drags it, two fingers move, zoom (resize) and turn it at once;
  - a corner handle (shown while the tile is selected) resizes from that corner, keeping the opposite corner still;
  - a tap selects the tile and shows its controls; a double tap is Fill the screen;
  - a long press on a tile opens its ⋮.
- The handler reads current state through `rememberUpdatedState`. A `pointerInput` restarts only when its keys change, so a handler that captured `tiles` directly would act on the board as it was when the screen opened. `check-deadswitch` catches the common form of this; the tile list is the case it is most likely to miss.
- Snapping (decision 3) and angle snapping (decision 6) are applied to the proposed position or angle by `StageRules` before it is written. A thin guide line is drawn while a snap holds, in the warning colour, as in the mock.

### 5.2 Tiles

- **Video**: a `TextureView` in an `AndroidView`, the engine's picture fitted or filled (decision: `fill`). The controls (decision 5) are drawn over it in Compose, at a fixed on-screen size whatever the zoom, so they stay usable when the board is zoomed out.
- **Picture**: drawn with the picture viewer's decoder at the tile's on-screen size, decoded again (larger) only when the tile grows past twice the decoded size. An animated GIF or WebP plays through `AnimatedPicture` (`handlers/AnimatedPicture.kt`).
- **Song**: the slim bar from the mock: cover, title, the seek line, play/pause, Loop, Mute, ⋮. Its cover comes from `Thumbnails`, as everywhere else.
- **Missing**: any kind whose file is gone draws dimmed with "Missing" and only Take off the Stage and Details in ⋮.
- **Paused by the phone's limit**: the last frame, dimmed, with the line from decision 13.

### 5.3 The engines

The video player already has an engine abstraction, `handlers/VideoEngine.kt`, with `Media3Engine` behind it, which falls back between decoders and tries the hardware first (`HardwareFirst`). Stage uses the same engine. It must not grow a second player.

The one change: `VideoEngine.surface` is a `SurfaceView`. Add an output choice to the engine's construction, `Output.SURFACE` (today's, the default) or `Output.TEXTURE`. With `TEXTURE`, `Media3Engine` calls `player.setVideoTextureView` and exposes a `TextureView`. The video player keeps `SURFACE`, because a `SurfaceView` costs less power for one full-screen video. Stage asks for `TEXTURE` (decision 14).

Songs use the same `Media3Engine` with no picture. They do not use `Playback`, the music player's service (decision 14).

### 5.4 The phone's limit (the decoder budget)

- At the Stage's first start on a phone, read how many video decoders can run at once. The answer is the smallest `MediaCodecInfo.CodecCapabilities.getMaxSupportedInstances()` over the hardware decoders for H.264 and H.265, capped at 6 and at least 2. Keep it in `Prefs` with the Android build fingerprint, so it is read again after a system update.
- `StageRules.budget(playing, wanted, limit, lastTouched)` says which tiles play and which wait. It is pure, with a test. Pictures and songs never count against the limit.
- A waiting tile releases its engine after 10 s, so a Stage of twenty videos holds at most the limit's worth of decoders, plus the few that have just stopped.

### 5.5 Sound and focus

- `StagePlayers` asks for audio focus once, when the first tile starts, and gives it up when the last one stops.
- Losing focus pauses every playing tile and remembers which they were. Getting it back resumes exactly those. A transient loss "can duck" lowers every tile's volume to 20% instead.
- Headphones coming out pause the Stage, as the video player does (`VideoFocus`'s noisy watch).
- Mute all sets every engine's volume to 0 without touching `muted` or `volume` on any tile.

### 5.6 Leaving and coming back

- `Lifecycle.ON_STOP` with Uninterruptible off pauses the Stage as a whole and remembers which tiles were playing. `ON_START` resumes those. With it on, nothing happens (decision 13).
- Leaving the Stage by Back saves it, pauses it and releases every engine. The Stage is reopened from its file.
- The positions saved (`positionMs`) are written when the Stage pauses, when it is left, and every 5 s while playing, so a crash loses at most 5 s.

## 6. Every place it must be hooked into

Found by grepping a sibling (`PaneKind.PLAYLISTS`, and the Playlists tab target) per the project rule. Each row is part of the work, not a follow-up.

| Site | What Stage needs there |
|---|---|
| `browser/PaneController.kt` `enum class PaneKind` | `STAGES`, for the Stages page. A Stage itself opens as a full-screen handler, like the video player, not as a pane. |
| `browser/SpecialPanes.kt` `DESTINATIONS` | `Destination(PaneKind.STAGES, "Stages", FiletIcons.Stage, Fold.COLLECTIONS)`, so the side bar and the rail both list it. |
| `browser/TabTargets.kt` `enum class TabTarget` | `STAGES("stages", "Stages", TabGroup.COLLECTIONS, PaneKind.STAGES, home = "Filet Stages")`, so it can be added to the bottom bar and as a home-screen shortcut. |
| `browser/BrowserScreen.kt` (the icon `when`, near the `PaneKind.PLAYLISTS` line) | Its icon. |
| `browser/PaneView.kt` (the route `when`) | `PaneKind.STAGES -> StagesScreen(vm, pane)`. |
| `browser/Refresh.kt` `refreshPlan` | A plan that reloads the Stages index. The exhaustive `when` refuses to compile without it. |
| `browser/SearchPlan.kt` `searchPlan` | `SearchMode.FILTER`, filtering the Stages by name. Also exhaustive. |
| `icons/` | `FiletIcons.Stage`: a board with three tiles, in the line style of its neighbours. A legacy look too, if `check-legacy-icons` asks for one. |
| `browser/SelectionActions.kt` | `Add to Stage ›`, a `SelectionAction` with `children`: New Stage, then one per Stage, newest opened first. Shown only when every selected item is a video, a picture or a song (`StageRules.addable`). Group: the one Music › and Share › sit in. |
| `handlers/ViewerMenu.kt` (the video player's ⋮) | `Move to Stage ›`, the same children. It closes the player and adds the video carrying its position. Its Loop starts on (decision 11), whatever the player's Loop was, since the two share nothing. |
| `handlers/` picture viewer and music player ⋮ | `Add to Stage ›`, the same children. Viewers that are not media do not get it. |
| `data/ConfigKeys.kt` | The decoder limit, declared with its reason in `NEVER` ("this phone's decoders"), beside `playlists.v1`. Nothing else in Stage is a setting. |
| Export / Import (`data/SettingsTransfer.kt`) | Nothing, section 4. |
| `settings/SettingsIndex.kt` | Nothing: Stage has no settings rows. If one is added later, regenerate with `node tools/make-settings-index.mjs`. |
| `docs/early_mockups_preDev/REDESIGN-SPEC.md` | Nothing. Corrected while building: that file maps the redesign mock's surfaces to their round-16 gates, and Stage answers to neither. Its mock is `filet-stage-mock.html` and this file is its translation spec. Only regenerate it, since the new pane shifts lines it cites. |
| Activity | Nothing. A Stage is not a job. |

## 7. Pure rules and their tests

All in `StageRules.kt`, all with cases in `StageRulesTest.kt`.

| Rule | Cases at least |
|---|---|
| `snap(moving, others, grid, reach)` → the snapped rectangle and the guides to draw | Edge to edge. Centre to centre. Grid only when no tile is near. Nothing within reach means no snap. Two candidates means the nearer one wins. A turned tile snaps by its turned bounding box. |
| `snapAngle(deg, reach = 6)` | 3 → 0; 87 → 90; 100 → 100; −4 → 0; 358 → 360, drawn as 0. |
| `place(onScreen, tiles, w, h)` → where a new tile goes | An empty screen gives the middle. An occupied middle gives the nearest free spot. A full screen gives just outside what is visible, never on top of another tile. |
| `fitAll(tiles, viewport, margin)` → the board's move and zoom | One tile. Tiles spread wider than tall. A zoom that would pass 300% stops at 300%. |
| `budget(tiles, limit, lastTouched)` → which play and which wait | Under the limit, all play. Over it, the least recently touched wait. Tapping a waiting tile swaps it with the next least recent. Pictures and songs never count. |
| `controlsFor(widthDp)` → which controls a tile shows | Each step of the drop order in decision 5. |
| `addable(selection)` | Videos, pictures and songs: yes. Any other kind in the selection: no. A folder: no. |
| `miniature(stage, w, h)` → rectangles for a Stages card | Fits every tile, keeps their order and turns, and has no division by zero for an empty Stage. |

`StageStoreTest.kt`: a Stage written and read back is equal. A file with an unknown field keeps it on the next write. A file missing fields reads defaults. A broken file is set aside as `<id>.broken.json` and is not deleted, and the Stages page shows it as "Could not be read".

## 8. Checkers

- `check-insets`: the board draws to the edges. Its bar and the add tray keep clear of the bars and the camera hole through `clearOfHoles()`. The board itself is exempt and listed in `KNOWN` with its reason.
- `check-deadswitch`: the board's `pointerInput` (section 5.1).
- `check-prose`: every string on the tiles and the Stages page.
- `check-r3`: no `java.io.File` in any Stage view model signature. `StageStore` is the only place that touches files.
- A new `tools/check-stage.mjs`, with a selftest:
  - no `SurfaceView` anywhere under `stage/` (decision 14);
  - `VideoEngine` is the only player constructed under `stage/` (no bare `ExoPlayer.Builder`, no `MediaPlayer`);
  - `StageRules.addable` is the only gate on Add to Stage.

## 9. Order of work

Each step builds, passes the tests and checkers, is verified on a clean tree and committed on its own.

| # | Step | Shows on the phone |
|---|---|---|
| S1 | `StageModel`, `StageStore`, `StageRules` with their tests. The engine's `Output.TEXTURE`. | Nothing yet. |
| S2 | The Stages page, `PaneKind.STAGES` and every hook in section 6 except the menus. New Stage makes an empty Stage. | The Stages page, empty Stages. |
| S3 | The board: move, zoom, Fit all, the + tray adding pictures and videos, tiles that drag, snap, resize and turn. Video tiles play, with the budget. | A working Stage. |
| S4 | Tile controls and ⋮ for every kind; songs; Mute all, Play all, Restart together; audio focus; leaving and coming back. | The whole Stage. |
| S5 | Add to Stage › and Move to Stage ›; the Stages card's hold menu with Stop all; Fill the screen; Missing tiles. | Every way in. |

## 10. On the phone

The device checks go into the hub entry as each step lands, 3 to 5 lines each. These are the ones that only a phone can answer:

- **The limit:** six videos on one Stage. How many play at once, and does a waiting tile swap in on a tap?
- **Turned tiles:** a video turned 90° and zoomed out to 50%. Is the picture turned and placed with its tile, not sideways or offset?
- **Sound:** two videos and a song together, with one muted. Does each sound as set, and does a phone call pause all of them and resume the same ones?
- **Smoothness:** dragging a tile while four videos play. Does the drag stutter?

## 11. Known limits

- A phone with few hardware decoders plays few videos at once. The limit is the phone's, read from it, and is said on the tile.
- A Stage plays in Filet only. It is not a picture-in-picture window and does not play from the notification.
- Documents and other non-media files cannot go on a Stage.
