# The Filet standard

How every dialogue, sheet, menu, submenu, hold menu, card, bar, row, chip and empty state in
Filet is built. It is written from the app as it stands, every surface read, and it is the measure
a new screen is built to and checked against.

Two kinds of rule are here. **Mechanical** rules, marked **[M]**, are checked on every run by
`tools/check-standard.mjs`, which `check-all` runs with its selftest. The rest need eyes, and
review is where they are held. Where the app and this page disagree, the page says what new work
does; §9 lists every place the app does not follow it yet, and the checker's baseline
(`tools/check-standard.baseline.json`) holds that list, so it can shrink and never grow.

Paths are under `app/src/main/java/dev/niccc2007/filet/`.

---

## 0. A new screen, in ten lines

1. Questions and choices are a **`Dlg`**. It is a sheet on a phone and a card on a tablet. Never a
   window of its own. [M windows]
2. Menus are one of three: the **hold menu** at the finger, **`PopMenu`** anchored to its button,
   or **`PanelPopover`** for a viewer's More. Never a hand-made `Popup`. [M windows]
3. Colours come from **`Filet.colors`** and the scheme, never typed in as hex. [M colours]
4. Text sizes, corners and icon sizes come from the ladders in §1. Corners off the ladder fail.
   [M corners]
5. A hairline is the **seam**, `fg3` at 28%, never a fill of `lineSoft`. [M separators]
6. Anything that loops for ever asks **`reduceMotion()`** first. [M stillness]
7. Buttons: the filled one is **last**. A destructive confirmation is red, with no close cross.
   [M footer, M confirm]
8. Text fields are **`DlgField`** or `BasicTextField`, never Material's. [M material]
9. Every list has an **empty state** that names what is empty and the one way to fill it. A
   wait is not an empty state. [M loading]
10. Words: British spelling, sentence case, a verb on every button [M verbs], and a name in
    “curly quotes” [M quotes]. Copy fits the prose budget (`check-prose`).

And anything that scrolls says so: a column is `Modifier.scrollDown()`, a lazy list carries
`.downCue(state)`, a strip is `HScroll` (§7, Scroll cues; `check-scrollcue`).

A QR is a **`TappableQr`** that opens its large view [M qr], and a copy that stays on screen
answers with a **check** where it was tapped [M copy] (§7, QR codes and Copy).

A page that can be customised is customised in its **edit state**, Home's (§5, Customising a
page), never in a dialogue or a list of names.

---

## 1. Foundations

### 1.1 Colour

The palette is `ui/theme/Palette.kt`. There are four palettes, Slate, Ember, Moss and Ink, each
with a light and a dark side. Code reads them through `Filet.colors` (13 roles) and
`MaterialTheme.colorScheme` (the other six).

| Role | Read as | For |
|---|---|---|
| ground | `colorScheme.background` | the screen behind everything |
| surface | `colorScheme.surface` | the top bar, strips, the viewer's band |
| raised | `colors.raised` | dialogues, menus, cards on the ground, the bottom bar, the pill |
| sunken | `colors.sunken` | fields, wells, the tab strip, a note inside a card |
| high | `colors.high` | the hold menu, a card floating over content, a quiet chip |
| line | `colorScheme.outline` | a border on raised: dialogues, buttons, tiles |
| lineSoft | `colors.lineSoft` | a card's or field's edge against the ground. **Never a line drawn inside raised** |
| fg | `colorScheme.onSurface` | titles and names |
| fg2 | `colors.fg2` | labels, menu rows, icons at rest |
| fg3 | `colors.fg3` | captions, details, headings in capitals, the seam |
| accent | `colors.accent` | the one thing to press, what is on, the selection count |
| good, warn, bad | `colors.good` / `warn` / `bad` | done, careful, destructive |
| sel, hover, drop | `colors.sel` / `hover` / `drop` | selected rows, the pointer, a drop target |

**Rules**

- No hex in UI code. A colour that is not a role is a new role in the palette, defined
  light-first, or it is art (the generated icon colours). [M colours]
- **`lineSoft` equals `raised` in every dark palette** (Slate `#232320`, Ember `#28211B`, Moss
  `#202420`, Ink `#212120`). A rule or border in `lineSoft` on anything raised disappears in the
  dark. A hairline is therefore the seam, `colors.seam` (`fg3` at 28%, in `ui/theme/Palette.kt`),
  faded in over the first 18% and out over the last when it spans a bar. The kit's rules
  (`DlgSection`, `DlgIconBar`, `PanelRule`, `PopSeparator`), the Settings section line and the
  selection pill all draw it. [M separators]
- A scrim is black at 52%, and only `Dlg` draws one.
- **The track's colour is the cover's, not a role.** The music player's faces, the strip, a
  playlist's header and the shade's card take it from `ArtPalette` through `rememberArtPalette`.
  A cover with no hue keeps its own neutral (`CoverShade`): controls in the side's own ink, grey
  lights stepped by the cover's gradient, a deeper ground for a black sleeve. Never the accent.
  Words over a face's backdrop sit inside `InkedWords`, which checks them where they are, at rest
  and on a beat: the title at 4.5:1, every other word at 3:1. Classic keeps the accent.
- Text on a filled button is `colorScheme.onPrimary` on accent and `onError` on bad.
- **A file's kind has an ink of its own** (`KindInks`, `ui/theme/KindInks.kt`), one per `SizeKind`
  under its existing name (Videos, Pictures, Audio, Archives, Packages, Documents, Everything
  else), for Disk map's boxes, bar, legend and By type, and
  anything else that colours space by kind. Categorical, so the same seven in every palette (an
  accent must never make two kinds alike), with a dark side and a light side, and an ink for words
  on each. Never the accent or good/warn/bad standing in for a kind.

### 1.2 Type

The system face for everything. Monospace (`FontFamily.Monospace`) for paths, sizes, hashes and
code. Fraunces only for the maker's mark and what stands with it: the signature card, the name the
opening draws, and the one-handed band's page title under the mark (see `ui/theme/FiletType.kt`).

| Role | Size | Weight | Colour |
|---|---|---|---|
| row name (by view step) | 12 / 13 / 14 sp | Normal | fg |
| row detail | 10 / 11 / 11 sp | Normal | fg3 |
| dialogue title | 14.5 sp | Medium | fg |
| dialogue subtitle | 11 sp | Normal | fg3 |
| button | 12.5 sp | Medium (Normal for PLAIN) | — |
| menu row | 13 sp, detail 10–11 sp | Normal | fg2, fg3 |
| section heading in a list or dialogue | 9.5 sp, capitals, spacing 1.1–1.2 | SemiBold | fg3 |
| section heading in Settings | 13.5 sp | SemiBold | fg2 |
| caption, hint, status | 10.5–11 sp | Normal | fg3 |
| chip | 11–11.5 sp | Normal | fg2, or onPrimary when filled |
| label under an icon in a bar | 9.5 sp | Normal | fg3 |
| badge, tag | 8–9 sp | Bold | onPrimary on accent, or fg3 |

Sizes below 9.5 sp are for badges and tags only. A squeezed label shrinks by `LabelFit` and never by a new
literal.

The row detail line (the parts chosen in Settings › Row details) sits under every name at
Comfortable, and under a folder's name at every list step: a file's one line already has its size
beside it, a folder's only its item count (`RowDetails.lineShown`). A Grid folder tile says its item
count and total under its name, as a file tile says its size, and the count alone on a tile narrower
than 100 dp (`RowDetails.tileParts`). Nothing known yet draws nothing, never a bare dash.

### 1.3 Corners

Every radius is a role. Off the ladder fails. [M corners]

| Radius | Role |
|---|---|
| 1–5 dp | marks: bars, handles, progress, tick boxes |
| 6 dp | text button, badge, status pill |
| 7 dp | action chip, the tab chip |
| 8 dp | control: path bar, a segmented group, square icon button, tag |
| 9 dp | field, menu row, the icon tile in a dialogue header |
| 10 dp | button, a row card, a settings card |
| 11 dp | option row (`DlgPick`, `DlgTick`, `DlgAction`), a note |
| 12 dp | content card in a list, an empty-state card |
| 14 dp | menu card, a card floating over content, a tile, a category chip |
| 18 dp | the selection pill, a centred dialogue card |
| 20 dp | a sheet's top corners |
| 22 dp | panel popover |
| full | round buttons, avatars, the dock, pill ends |

`RoundedCornerShape(50)` and `CircleShape` are "full".

### 1.4 Space

- Side padding: **14 dp** for rows in lists and Settings, **16 dp** inside a dialogue, **15 dp**
  for tab-list rows (`TRow`, `SectionRow`).
- Gaps: **6 dp** between buttons in a bar, **8 dp** between dialogue buttons and between cards,
  **10–12 dp** from an icon to its text.
- A list's last row is never flush with whatever floats over it. `LocalSelectionInset`,
  `LocalPickInset` and `PaneInsets` reserve the room; `PaneInsetsTest` holds them.
- **Not packed.** A spot is *packed* when it stacks several pieces of the same weight (lines of text,
  tags, chips, buttons) close together with no order and no air, so it reads as a pile instead of one
  message. One message per spot: at most a glyph, a short title and one action. A row states its
  state in a few words; the explanation goes where it is asked for (a hold hint, the next dialogue).
  A state line exists for the state shown, never one line per possible state.

### 1.5 Motion

`ui/Motion.kt` has the tokens: `Motion.FAST` 140 ms, `MID` 220, `SLOW` 340, the `Out` easing for
things arriving, `Push` for things handed over. The five rules from `docs/TEMPLATE.md` apply
everywhere:

1. The finished state is the default. A screen that cannot animate is drawn whole, never blank.
2. The phone's own "remove animations" is obeyed: `reduceMotion()`. Anything that loops for ever
   asks it first. [M stillness]
   - An animation with no end costs a frame at every refresh for as long as it is on screen, even
     while it looks still. It runs only while something is happening, says what in
     `// ENDLESS: <when>` on the line before, and is read while drawing, never with `by`.
     [M endless]
   - A status dot is not such a thing: `ui/Breath.kt` gives it three breaths when its state begins,
     then a steady dot. It keeps breathing only while bytes are moving.
3. Nothing strands anyone: every sequence that covers the app ends on a tap, on Back and on a
   failsafe (see `signet/LaunchIntro.kt`).
4. Measured, not guessed: travel comes from measured positions, never from offsets tuned to one
   phone.
5. One clock per surface: rows that pulse together share `RowPulse`.

New durations use the tokens. A raw `tween(180)` in new code needs a reason in a comment.

### 1.6 Icons

`FiletIcons` only (`browser/Icons.kt`), drawn on a 24 grid with a 1.7 stroke. No Material icons.

| Size | Where |
|---|---|
| 12–14 dp | inside chips and inline with text |
| 16 dp | menu rows, a hold menu's rows |
| 17 dp | dialogue actions, a dialogue header's tile (in a 32 dp tile) |
| 19 dp | the bottom bar |
| 20 dp | the top bar (a 34 dp button with 7 dp padding) |

Tint: `fg2` at rest, `fg3` quiet, `accent` when on, `bad` for destructive. An icon beside a label
has no `contentDescription`; an icon alone has one.

### 1.7 Words

- British spelling (dialogue, colour, licence), sentence case everywhere, capitals only for the
  9.5 sp headings, which are capitalised in code with `.uppercase()`.
- **Buttons are verbs**: Create, Rename, Delete, Save, Open, Pair. "OK", "Yes" and "No" are not
  buttons. [M verbs] **Cancel**
  dismisses a question, **Close** an information card, **Done** ends a task already done.
- A confirmation title is the question, ending in "?": "Delete “photo.jpg”?".
- A name in a sentence is in curly quotes, “like this”. [M quotes]
- An ellipsis only on a row that opens a picker ("Move to…"). Rows that open a dialogue have none.
- The same action has one name everywhere: **Open with**, **Open location** (`ui/Labels.kt`),
  **Add to home screen**.
- What a setting or permission does is said as what is lost without it.
- Copy on a control surface fits 96 characters; anything longer goes behind a `DlgNote`
  (`check-prose`).
- A row that cannot run now says why, in its detail line.

---

## 2. Dialogues — `Dlg` (`ui/dialogs/DlgKit.kt`)

One component for every question, choice and form. On a phone (under 600 dp of room) it is a
sheet from the bottom with 20 dp top corners, up to 88% of the height. Wider, it is a centred card
up to 420 dp wide with 18 dp corners, up to 92%. Its surface is `raised` with a 1.5 dp edge in
`onSurface` at 24% (a sheet has none along the bottom), so a dialogue stands off the screen behind it
on a dark theme, where `outline` on `raised` all but vanished. `DlgForm.CARD` is the centred card on
a phone too, 22 dp from the sides and up to 360 dp wide: for work being watched rather than a
question being answered, as Android shows an app being installed. It sits inside `safeDrawing`, so the keyboard, bars and cutout never cover it. It counts
itself into `OverlayHold`, so a viewer behind keeps its controls up.

**The accent edge means Elevated access, and nothing else.** A dialogue whose own action goes
through it passes `Dlg(elevated = true)`: its edge is `accent` at 62%, and `DlgHeader` puts the
**Elevated access** tag (a shield and the words, 10 sp SemiBold `accent` on `accent` at 16%, 6 dp
corners) over the title; `tagged = false` where the title says it already (Set up). A dialogue about
files passes `throughElevated(vfs, paths)` (`elevated/ElevatedMark.kt`), which asks the file layer
whether Filet itself is refused there, so the same Delete is plain in Download and marked in another
app's Android/data. Having Elevated access on marks nothing by itself. No dialogue draws the edge or
the tag by hand.

**Anatomy**, top to bottom:

1. **`DlgHeader(icon, title, sub, tone, onClose)`**. A 34 dp tile with 10 dp corners: a wash of
   the tone's colour from 30% at the top to 14% at the foot, a 1 dp inner edge of it at 28%, and
   Filet's own icon at 19 dp in that colour (`accent`, or `warn` / `bad` for those tones). Then
   the title at 14.5 sp and an optional subtitle. The close cross is there when `onClose` is
   passed. A title with a file's name in it passes `name`: when the title is longer than two
   lines the name fades on the first, its extension kept, and the words after it take the
   second, so "to the bin?" is always on screen.
2. **`DlgBody { }`**, which scrolls. `scroll = false` only when the body is itself a list. Inside
   it:
   - `DlgField`, `DlgTick`, `DlgPick`, `DlgAction`, `DlgKv`. A list being made is `DlgPick` rows with
     `onRemove` and a `DlgAction` to add one. A `DlgField` can carry a
     `suffix` after a seam (an extension, a unit), typed into when `onSuffix` is given, or a
     faint suggestion with a ▾ that opens a `PopMenu` of choices when `onSuffixTap` is given
     (New file's ending: a dot typed into the name puts it aside), or the next step of choices
     when the choices take a moment to find (Add a place's "Find shares ▾"); an
     `error`, the reason under it in `bad` with its edge `bad`; and `reveal`, an eye that shows
     a password. Its `TextFieldValue` form is for a field that opens with its text selected.
     **Focus:** inside a `Dlg`, the first field drawn takes the cursor and the keyboard as the
     dialogue opens, and a field that appears later because of a tap takes them when it
     appears (`DlgFocus`). The String form opens with the cursor at the end of its text. A
     field on a full screen is not focused. No dialogue asks for focus itself. A dialogue coming
     back from one of its own steps passes `Dlg(focusFirst = false)`, so the keyboard does not
     rise again over its buttons (Add a place after Find shares).  [M fields]
   - `DlgChecklist` for many things to tick (`ui/dialogs/DlgChecklist.kt`): a count with
     All or None, a search from 8 rows, and one-line rows in a box of their own that scrolls,
     so a hundred files are a list and not a page. `DlgTick` stays the one-choice row.
   - **A delete** is one dialogue (`browser/DeleteDialog.kt`, pipe `delete`): the checklist,
     then a `DlgTick` card "Delete permanently" / "Skips the bin. Can't be undone." Unticked, the
     tile and button are `accent` ("Move to bin", the close cross shown, because the move is
     undone from its message). Ticked, it turns red with no cross ("Delete for good"). A row the
     bin can't take says why on the row itself, in `bad` 10.5 sp under its name, before
     anything is pressed (`DlgChecklist`'s `why`), and the button counts both parts ("Move 1 ·
     delete 1").
   - the form parts in `ui/dialogs/DlgForm.kt`, for a dialogue that makes something (Compress
     is the model):
     - `DlgPlace`: where the result goes. A folder glyph, the place in words ("Download ›
       Trips"), and Change, which opens the in-app folder pick. On a `sunken` box with 9 dp
       corners, like a field. **Lit** (`lit = true`), for the one place to check before going
       on (where a build is saved): 10 dp corners, an `accent` edge at 55%, the glyph in
       `accent`, the folder's name over its whole way (`sub`, 10.5 sp `fg3`), and Change as an
       `accent`-edged button, so Change reads at once as changing the place.
     - `DlgChoiceGrid`: one of up to six named options, three to a row. Each is a card with
       11 dp corners and a 1 dp `outline` edge: its name (12.5 sp Medium), a tag in mono and a
       note of two or three words (both 10 sp `fg3`). The chosen one is `sel` with an `accent`
       edge, its name and tag in `accent`. For options that differ in kind, where rows would
       push the rest of the form off the screen.
     - `DlgSlider`: a value on a scale. Its name (12 sp), what the position means in words
       (10.5 sp `accent`), then the exact value (10.5 sp mono `fg3`); under it Settings' slider
       (`FiletSlider`: a 4 × 24 dp bar thumb on a 10 dp track, `accent` over `sunken`), and the
       two ends in words (10.5 sp `fg3`). A number on a scale that changes with the format
       never stands alone.
     - `DlgSegments`: a choice of two to four (§7). `DlgChip`: a choice chip (§7).
   - `DlgOption` for one of two or three answers that each need a sentence
     (`ui/dialogs/DlgOption.kt`): the round mark, the answer, what it leads to under it, drawn
     as `DlgTick` is (`sunken`, lit `accent` at 9% with an `accent` edge). A recommended answer
     carries a filled `FiletTag` ("Recommended") and is the one chosen when the dialogue opens.
     A choice of short words is a segmented control instead. What an answer needs settled with
     it (where a build is saved: a lit `DlgPlace`) goes inside its card, under its sentence,
     while it is chosen (`content`), so the choice and its consequence read as one.
   - `DlgFact` for a fact beside a picture: its name above it in 9 sp SemiBold `fg3` capitals,
     the value in 12 sp. Three or four in a column beside a QR (Portal, Remotes' Show QR).
     `DlgKv` is the row form, for a list of facts.
   - `DlgCopyBox` for one string worth copying whole (a link): mono 10 sp `fg2` on `sunken`
     with an `outline` edge and 11 dp corners, the copy glyph after it, a tap copies (§7, Copy).
   - `DlgStatus` for one finding of a check: an 8 dp dot in the finding's colour (`good`,
     `warn`, `bad`, `fg3` for a neutral one, or `accent` for a live count that is neither good
     nor bad news, as Filter's match count) and the words, on `sunken` with 11 dp corners.
     A report is a few of these, one per kind of finding.
     `DlgStatus(…, bar)` with a share: the 4 dp bar under the words (2 dp corners, `accent` on
     `high`), for a live answer at the top of a form, Filter's "N files match · X of the Y here".
     `DlgStatus(…, busy = true)` with no share: the same bar, moving, for work whose length
     isn't known.
   - **A dialogue that runs the work it asked about** (the app work dialogue, for jobs with
     no APK file: Undo update and Clear data; an install runs in the Install panel instead,
     `apk/AppWorkDialog.kt`, pipe `app-jobs`; mock `filet-app-work-mock.html`: an install through
     Elevated access, going back a version, Undo update, Clear data) is a `DlgForm.CARD` and stays up
     from the question to the answer. Two boxes, 11 dp corners, on `sunken`:
     - **The app**, edged `accent` at 42%: its icon at 46 dp in a 64 dp frame, its name (16 sp
       SemiBold, centred, two lines), the version change as two mono chips with an arrow between,
       and a strip along the foot on `accent` at 14% with **Elevated access** and the size.
     - **The steps** (`AppSteps`), edged `outline`: a 16 dp mark joined by a line down the left, the
       step, and its time at the end. Done is a tick on `good`, the one running a dot in an `accent`
       ring, one to come an empty ring in `fg3`, the one it stopped at a cross on `bad` with why
       under it. The running step alone has a 5 dp bar, with how much and how fast while bytes move,
       and moving without a share where the work's length isn't known.
     Buttons: Cancel while it can still stop, and Hide throughout. Hidden, the work goes on as a row
     in Activity (`JobKind.APP`) whose tap or **Show** brings the dialogue back, the answer comes as
     the short message, and a finished row offers **Open app**. Never a message alone for work that
     takes seconds: a press that shows nothing reads as a press that did nothing. Its question's
     button says what is about to happen (**Install**, **Uninstall and continue**), never "Go back",
     which reads as leaving.
     A question with two ways of doing it carries them as `DlgSegments` over its words
     (`AppWork.Choice`), which change with the pick; it opens on the one that loses nothing, every time.
     A better way the phone would have once set up is a plain `DlgGroupCard` under the words, with its
     own button (`AppWork.Offer`), never with the accent edge.
   - `DlgStatus` with a bar, as above, stays for work inside a form.
   - `DlgSection` for headings. It may carry one thing at its end: an action that applies to
     the group under it (accent text, "Check again"), or a quiet fact about it (`fg3`,
     "Checked 12:41 · 1.8 s"), or the 14 dp spinner while that action runs.
     A section may carry an 8 dp `dot` before its label, the tone of the group under it (`good`,
     `warn`, `fg3`): Hints' Usually safe, Check first, Tidy only.
     Or, in place of the action, one small control (`trailing`): a two-way switch such as the
     basket's List | Map. Never a button that acts on the whole dialogue; that is the footer's.
   - `DlgGroup` for rows that belong together (`ui/dialogs/DlgGroup.kt`): one `sunken` card,
     11 dp corners, a 1 dp `outline` edge, rows split by the seam. `DlgChecklist`'s box is the
     same card, drawn through it. `DlgGroupRow`: a title (12.5 sp), a line under it (10.5 sp
     `fg3`), worded actions under that (11.5 sp 600 `accent`, 16 dp apart), and an end column
     (11.5 sp `fg2` tabular, a 10 sp `fg3` line under it). Hints' rules, the empty folders list.
   - `DlgSteps` for a walk through steps the person does elsewhere (`ui/dialogs/DlgSteps.kt`;
     Elevated access's Set up is the model). Done steps are one line each: an 18 dp `accent`
     disc with a tick, the step's name in 12 sp `fg2`, and what was found under it in 10.5 sp
     `fg3` ("Connected"). The current step is open: on `sunken` with 12 dp corners and a 1 dp
     `accent` edge at 55%, its number on an `accent` disc and its name at 13 sp SemiBold, then
     what to do in 11.5 sp `fg2` (the words to look for in `fg` SemiBold), then its one button
     (compact: 11.5 sp Medium on `accent`, 8 dp corners, 12 by 6 dp), or a wait line (`sunken`,
     the 14 dp spinner, 11.5 sp `fg2`). The action that ends or repeats a wait sits at the wait
     line's end, never under it: a compact chip ("Cancel", "Retry"; 11 sp `fg2` on `high`, 7 dp
     corners). A failed wait keeps the line, in `warn` with the warn glyph instead of the spinner. Steps still to come are one
     line, their number on `high`, the name in `fg3`. Only the current step is open. A step
     ticks itself when it is found done on coming back to Filet; nobody ticks it by hand unless
     Filet can't see it ("I have it").
   - `DlgCaption` for a quiet line
   - at most **one** `DlgWarn`
   - long text behind a shut `DlgNote`
3. **`DlgFooter { }`**, holding `DlgBtn`s 8 dp apart.

**Rules**

- **The filled button is last.** Either `Cancel` then the primary, both stretched, or `DlgSpacer`,
  `Cancel`, then the primary. A destructive *alternative* in an editor goes far left, before the
  spacer: Delete, spacer, Cancel, Save. [M footer]
- **A destructive confirmation** (its main answer deletes, forgets, stops or removes) has
  `tone = DlgTone.BAD`, the destructive glyph, a `BtnKind.DANGER` button, and **no close cross**.
  Cancel is the way out, so the cross does not sit beside the red button as a second "no".
  `ConfirmDialog` (`browser/Dialogs.kt`) is the model. [M confirm]
- **`dismissOnScrim = false`** when there is typed input or work in progress. Back still works.
- **Validation**: the primary is disabled while the input cannot be used. A reason, when there is
  one, shows under the field in `bad` at 10.5 sp: `DlgField(error = …)` draws it, and
  `NameDialog` still draws its own. When nothing is wrong but something is still missing, a
  `DlgWhy` line between the body and the footer says what, in 10.5 sp `fg3`, so a grey primary
  is never a riddle: Add a place's "Tap a PC above, or type its name or IP, to save."
- **An address and its port are two fields on one row**: the address takes the width
  (`Column(Modifier.weight(1f))`), the port a fixed 92 dp beside it, 8 dp apart, both labelled,
  the port numeric with the kind's usual port as its hint. Where a place's parts are shown to be
  copied (the hosting card), the port is its own row with its own Copy, never fused into the
  address. Add a place's Filet, PC and NAS kinds are the model.
- **A sign-in shows only where it means something**: no account switch for a kind whose places
  ask for none. The user and password fields appear when the place says it asks (an announcement,
  or a Test it refused), and Save's `DlgWhy` names them while they are empty.
- **A form for a place to connect to may try it before saving**: `Test`, a plain button before
  the spacer, opens it as a saved one would and puts what happened under the fields as one
  `DlgStatus`, `good` with what it found ("Connected · 3 shared folders") or `bad` with the next
  step in words. Save stays available either way (`remotes/ConnectionDialog.kt`).
- **A dialogue that writes a new file says where**, with `DlgPlace`, wherever it was opened from.
  A gallery or a list of new files has no folder on screen to imply one.
- **A predicted size is a range in words** ("About 22–24 MB"), never one confident figure,
  beside a 4 dp bar (2 dp corners) of the result against what goes in, `accent` at 70% on
  `sunken`. A figure that cannot be measured is "At least", with no bar.
- A dialogue never opens a dialogue on top of itself. It turns into the next step, as the welcome
  card turns into the permission list. A QR's large view is such a step (`QrLargeStep`): Back and its
  cross return to the dialogue, never out of it.
- **A taken name is one question, everywhere** (`clash/ClashDialog.kt`, gate `clash/ClashGate.kt`,
  mock `filet-name-clash-mock.html`): a copy, a move, a Bin restore and an Extract left on Ask all
  ask it, one at a time across jobs. A `DlgForm.CARD`: the header names the name and the folder,
  its sub "1 of 12 names taken · Copying 40 items". Under it a **compare pair**: two panels of equal
  width 8 dp apart, `sunken`, 11 dp corners, a 1 dp edge (`onSurface` at 17%, `accent` at 55% on the
  newer), each with its role in 9.5 sp Bold `fg3` capitals, a 92 dp `FileThumb` on `high`, the name,
  size, date with a filled `accent` NEWER tag on the newer, and where it is in 11 sp `fg3`. Dates
  within two seconds are one date: no tag. "Do this for all N" is a `DlgTick` with "See all" beside it,
  and the footer Skip | Replace | Keep both, Keep both primary. "See all" turns it into the list: the
  items that are the same file (size and the bytes at both ends) grouped in one `sunken` box ticked
  "Skip them", then a per-row `DlgSegments` under each name's two sides, one `DlgSegments` "For all"
  over them, and Stop | Continue. X hides it and the job waits in Activity, whose Show brings it back;
  with Filet away it is a notification with the three answers. The words are Skip, Replace and Keep
  both (`collisionLabel`), never "Overwrite"; Replace sends what is there to the bin.
- **Menu-style choices** (`MenuDialog`, `ActionChoiceDialog`) are `Dlg` too. They are used where
  a bar has no menu to sit beside.
- **A password asked for** is a `DlgField(password = true, reveal = true)` under `FiletIcons.Lock`
  in the header, with `DlgWarn` above it when the last one did not open the thing, and the field
  emptied. The primary stays disabled while it is empty. A password that is kept says for how
  long in a `DlgCaption` under the field: an encrypted archive's is kept "until you leave the
  archive" (`browser/ArchivePasswordPrompt.kt`). The PDF's (`docs/PdfScreen.kt`) has the same shape.

## 3. Sheets

A sheet is a `Dlg` on a phone. There is no second sheet component, and no Material
`ModalBottomSheet`. [M windows]

- **A handle** is drawn only where it does something, as on the update notes, which it resizes: a
  34 × 4 dp grip with 2 dp corners in `fg3` at 45%, inside 7 dp of touch room above and below
  (`update/UpdateSheet.kt`).
- **A sheet drawn in the layout** rather than as a window is allowed only when it must live inside
  its screen. The player's queue slides within the player, and the update notes pane can be
  resized. It then copies `Dlg`:
  - scrim 52%
  - 20 dp top corners
  - `raised`
  - `safeDrawing`
  - its own `BackHandler`
  - `OverlayHold.Hold()`

## 4. Menus

Four kinds, each for one situation:

| Kind | Component | Opens | Surface |
|---|---|---|---|
| **Hold menu** | `ContextMenu` / `HoldMenuCard` | at the finger, on a long press | `high`, 14 dp, 1 dp `lineSoft` border, no shadow, 248–330 dp |
| **Submenu** | `SubMenuPanel` | beside its row (`MenuPlace.land`) | the same card as its parent |
| **Overflow menu** | `PopMenu` | anchored to the button that opened it (`PopPlace`) | `raised`, 14 dp, shadow 10 dp, 200–280 dp, a 140 ms fade and scale |
| **Panel** | `PanelPopover` | a viewer's More, a screen's settings | `raised`, 22 dp, shadow 22 dp, 238 dp |

**The hold menu**

- `DlgCtxHead` heads it, with the name, the path, and the count for a selection.
- The icon row (`DlgIconBar`) follows, with the commonest actions.
- Then the groups FILE, EDIT, PLACE, with a divider where the group changes. Delete is last.
- It is never a dialogue sheet. A hold on a bookmark, a drive, a job or a section is the same menu.
- **A hold menu about something that is not a file** (a tab, a side-bar page, a playlist) is the same
  card with no thumbnail and no icon row: the name, where it is (or its group), one fact line, then
  its rows. A tab's opens on a hold that lifts without moving, so a hold that moves still drags.

**Submenus**

- Open beside their row: right first, then left, level with the row, moved up rather than off the
  screen.
- They reach 4 dp over the edge of the menu they came from.
- They nest to any depth, and a back row heads each level.

**Rows**

- `MenuEntry`, `PopRow` and `PanelRow`: a 16 dp icon, then the label and, where the name alone
  does not say what the row does, a detail line (§1.2). A `PopRow` that is a choice of value
  rather than an action (a file type) may drop the icon and end in its value in mono `fg3`
  (`end`), `accent` on the chosen row, which sits on `sel`.
- A row whose name needs more explaining than a detail line holds ends in an info circle, the
  Settings one (`HintInfo`) in fg3: a tap on the circle shows the explanation in place and does not
  run the row, and a tap anywhere else on the row runs it. One circle per row at most, before any
  chevron or tick. Used where the reason for the row is not obvious from the menu (Send to native
  index).
- A submenu row ends in a chevron.
- A row that opens a choice shows the current choice before its chevron, in the accent
  (`PanelRow(value = …)`: "Look  Halo ›"), so the panel says what is set without being opened.
- A checked row has the accent tick at its end, in a slot kept even when off, so labels do not
  shift. In a side card it is `SelectionAction.checked`; picking one keeps the menu open and the
  tick moves (the parent row refreshes the card). In a `PopRow` it is `checked`, and a row like
  Remember my choice is that switch: ticking it never closes the menu.
- On/off in a panel is `PanelSwitch`, through `PanelRow(on = …)`.
- A panel that pages in place (the music player's Look, Glow and beat, The record, This file)
  heads each page with a back row. Paging is for a panel whose rows hold controls (sliders, a
  look picker); a menu of commands opens its submenus beside the row.
- **A viewer's own options** stand in its three dots under a heading that says who they are for
  (`PanelHeading`, "FOR EVERY WORD FILE"), as rows with their value and a chevron, or a switch. They
  come from `ViewerOption` (`settings/ViewerOptions.kt`), the same list Settings › Viewers draws.
- **A choice in a side card** that is only words has no icon (`SelectionAction.plain`). A choice of
  colour has a 12 dp square of it in the icon's place (`swatch`, `ui/Swatch.kt`): 3 dp corners and a
  1 dp edge, `fg3` at half, so white shows on white. The name always stands beside it.
- **A panel section with a state** says it at the end of its heading
  (`PanelHeading(value = …)`, "VIDEO   turned right"): 11 sp, `accent` while the state is not the
  normal one, `fg3` while it is. The panel then says what is set with no row lit.
- **A turn in steps is a turner** (`PanelTurner`): a 44 dp round button on `sunken` each side for
  left and right, and between them a 58 dp state tile (14 dp corners) whose icon turns to show the
  state, its name under it, tinted at 12% while not normal. A tap on the tile goes back to normal.
  First built for the video player's Turn panel.

**Rules**

- **Absent, not greyed**, when a row means nothing here. **Blocked** (`fg3`, reason in the detail
  line) when it is only impossible now. A tap on a blocked row says the reason and keeps the menu
  open.
- **Destructive rows** are `bad`, last, after a divider.
- **Order:** Open first where there is an Open, then the actions on the thing, then where it goes,
  then destructive. Copy before Move.
- An open submenu's row is marked with `primaryContainer`, one way everywhere.
- Headings are `PopGroup` / `MenuHeading` / `PanelHeading`, in capitals, `fg3`.
- Dividers are the seam. [M separators]

## 5. Cards

No Material `Card`. [M material] Four kinds:

| Kind | Example | Surface | Corner | Shadow |
|---|---|---|---|---|
| **Tile** | `StorageTile` | its own art | 14 dp | none |
| **Card in a list** | `ShortcutsEmpty`, `IndexStatusCard` (a settings card, 10 dp) | `raised`, 1 dp `lineSoft` edge | 12 dp | none |
| **Card of rows** | a Tools page group (`tools/ToolsScreen.kt`) | as a card in a list, 12 dp in from the sides; rows split by the seam from the text's start | 12 dp | none |
| **Floating card** | the pick dock (`PickDock`) | `high` | 14 dp | 8 dp |
| **Floating card over text** | the text editor's kept draft (`DraftCard`): laid over the editor's foot, so nothing under it moves | `high`, 1 dp `primaryContainer` edge | 14 dp | 8 dp |
| **Message card** | every short message, a job as it starts and as it ends, and Undo (`CardStack`, `UndoNote`, `jobs/MessageCards.kt`) | `high`, 1 dp `lineSoft` edge, 2 dp accent line counting down | 10 dp | 10 dp |
| **Note** | `WarnNote`, `DlgWarn` | the tone at 12%, its border at about 35% | 11 dp | none |
| **Strip note** | `SplitNote` (above a split archive's listing) | `sunken`, no edge | 11 dp | none |
| **Head note** | an APK workspace's inner folders (`WorkingCopyHead`, one line with its way back) | `sunken`, no edge | 11 dp | none |
| **Head dashboard** | an APK workspace's top (`WorkspaceDashboard`) | `sunken`, 1 dp `lineSoft` edge | 12 dp | none |
| **Install panel** | the APK screen's app and its Install (`ApkInstallPanel`, mock `filet-apk-install-inline-mock.html`, look A2): icon, name and tags, then ONE row in every case, the notice on the left on one line (the longest wording that fits, 11.5 sp, its circle beside it) and a 40 dp round-ended button on the right; the question, the steps and the way strip open under it | `sunken` with a wash from the top, `accent` 13 % and an `accent` 40 % edge only through Elevated access, else neutral with `outline` | 14 dp | none |
| **Shelf card** | Music's album and artist cards (`music/MusicShelves.kt`) | its cover (an artist's round, the four-up clipped to a circle) | 14 dp (round: full) | none |

**Rules**

- **A head note** is one strip-note line saying what a folder belongs to, with its way back. It
  sits in the folder's head slot (FolderBody's `top`), so it scrolls with the rows.
- **A frame** (`FrameCard`, or `FrameHead` and `FrameSlice` for a card in lazy items; HomeLook.kt)
  holds a drive group or a card on Home, in the look Edit Home sets. Cards: `sunken`, hairline, 12 dp
  corners, the 12.5 sp name inside. Thin lines: no ground, a 1 dp line (`fg3` at 45%) all the way
  round with 12 dp corners, the 9.5 sp upper-case name and the chevron sitting on its top edge.
- **Folded ones** (`FoldedRow`) leave their places for one row at the end of their section: small
  cards, a split bar, pills, names on a line, or a row each. Up to three share a row, four make two of
  two. A tap opens one in its own place. The split bar and the pills wear the thin line's ink.
- **A section title** (`SectionLabel`) stands over a run of cards: Storage, then Quick browse.
- **A head dashboard** is a folder's head when the folder is a thing being worked on (an APK
  workspace): a title row (the 34 dp icon, the name in 13 sp SemiBold, where it came from in
  10.5 sp mono `fg3`, and an info dot for its tips); a row of figures, each a `high` box with 8 dp
  corners, the value in 13 sp over its label in 10.5 sp `fg2`; then its actions as tiles, two to a
  row with 6 dp gaps: `high`, 9 dp corners, a 1 dp `lineSoft` edge, 12 sp words and an info dot
  each. The main action spans the row, filled `accent`. A tile that can't run is `sunken` and
  greyed, and a tap says why. A running step shows its line and bar under the figures, and Cancel
  takes the main tile's place.
- **A tool chip with an info dot** (`InfoChip`): the chip's word then its own info dot, which
  takes its own tap. A chip that can't be undone (Reset, Delete) still asks first, for the tap
  that misses the dot.
- **A shelf row** is a `MusicHeading` (10.5 sp caps in `fg3`, its action in `accent`: "See all N ›"),
  then up to 20 cards 124 dp wide in an `HScroll`, 10 dp in from the sides. See all opens every
  card two across, with its own Sort.
- **A round artist card** is a circle (radius half its width). Its art is the artist's album
  covers, four-up, clipped to the circle, with the name and album count under it. It is the one
  round card in the app; nothing else takes the full radius for a card.
- A card in the flow of a list has no shadow. Only a card floating over content has one, and it
  is in dp (8 dp), never a raw pixel figure.
- **A card of rows inside a lazy list** that can hold more than a few rows is a lazy item per part,
  not one item: its heading, each row, and its last row, each in a `CardSlice` (`TOP`, `MIDDLE`,
  `BOTTOM`, or `WHOLE` when folded), which draws its share of the one card (the 10 dp sides, the
  ground, the hairline, the rounded corners only at its own ends). Rows come and go with the fold
  through `animateItem`. Home's Arrived and Opened cards; one item each scrolled at 18.7 ms a frame.
- **A summary card** heads a page that is one big list of what something holds (the Bin page,
  `bin/BinScreen.kt`): a card in a list (12 dp in from the sides) with the total in 20 sp 600,
  one line under it in 11 sp `fg3`, its page-wide actions as `SmallButton`s on the right (a
  destructive one in `bad`), then a **drive bar**: 6 dp, 3 dp corners, `sunken` ground, a part per
  drive in `accent`, `good`, `warn`, `fg2` in that order, and its legend (7 dp swatches, 2 dp
  corners, "<drive> <size>" in 10.5 sp `fg2`). The same bar sits under the Home Bin card's head.
- **Home's Bin card** is the last Home card, shown only while the bin holds something; it has no
  reminder setting. It is a feed card (`feedCardItems`): its head with "N · size", the drive bar,
  the newest three as feed rows (thumbnail, name, "<drive> · <folder>", the days pill) and
  "Open the bin" as its full-list row.
- A card's colours are the theme's, in dark and in light. A card that must look the same over any
  app (the incoming send card) uses the theme's dark side, not hex. [M colours]
**Customising a page: the edit state** (`home/HomeEdit.kt`, pipe `page-edit`)

- **Every page with things to arrange or set is customised in its edit state**, the one Home
  built: never a Customise dialogue, never a list of names standing in for the page. Home, the
  Locker's home and Music use it, and so does every page that gains options later, through the
  same components (`HomeEditHeader`, `HomeEditCards`).
- **The ways in:** a hold on an empty part of the page, and "Edit <page>" in the page's ⋮ menu or
  first on a held heading's menu. The page's header carries no edit control.
- **The header** swaps in place for the edit header, 40 dp on `accentDim`: a pencil, "Editing
  <page>" (13 sp, 600), Reset (which turns into Undo right after), and Done filled in `accent`.
  Back is Done. Nothing below the header moves.
- **Every section stays drawn in full and live**, inside a 1.5 dp dashed `accentDim` frame with
  15 dp corners, under the strip: the handle, the NAME (11 sp caps), Options, up, down, and the
  eye. Up is inert on the first section, down on the last. A held section lifts (scale 1.02, the
  solid `accent` frame) and the others slide out of its way in 180 ms; held near an edge, the page
  scrolls under it.
- **A section that is the way into the page's content stays**: no handle, no arrows, no eye, and
  "stays on top" beside its name (Music's All Music).
- **Choices.** A section's own choices open under its Options as an options panel (`sunken`, 11 dp
  corners): rows with a 96 dp label and `Seg` choices, and a `Hint` line in 10.5 sp `fg3`.
  Page-wide choices (Music's Layout) sit in a **PAGE panel** above the first section, a solid frame
  on `surface` with its own Options and no handle, arrows or eye.
- **Hidden sections** wait in the tray at the foot (a dashed 13 dp frame, "Hidden", a row each
  with Show), then the saved line: where the arrangement is kept.
- **Kept** as a `SectionLayout` with the other settings, so Export and Import carry it; a Locker's
  is sealed in the Locker.

- **A strip note** says what a place is and offers its one action: a 14 dp glyph, the words in
  11.5 sp `fg2`, the action as accent text on `sel` with 7 dp corners, and a fold (`CaretUp`,
  `fg3`) last. Folded, it is a search pill at the end of the path bar ("4 parts") until the pill
  is tapped; the fold is app-wide and kept. A warning is a Note, never a strip, and never folds.

## 6. Bars

| Bar | Ground | Measure | Inset |
|---|---|---|---|
| tab strip | `sunken` | by `TabSize` | none of its own |
| top bar | `surface` | about 40 dp; 34 dp buttons | none of its own |
| bottom bar | `raised` | 19 dp icon, 9.5 sp label | the browser's one bottom strip |
| dock (the bottom bar in landscape, at an edge) | `surface`, like the top bar, no seam | 56 dp wide; 41 dp an entry; 19 dp icon, 9.5 sp label | from under the top bar to the bottom strip |
| the side bar's bar (the bottom bar in landscape, in the side bar) | `raised`, a fading seam toward the cards | the bottom bar's compact form: 35 dp tall, 47 dp an entry, no labels | inside the side bar, outside its scroll |
| selection pill | `raised`, 18 dp corners, shadow 6 dp, 1 dp `lineSoft` | up to 640 dp wide; a 26 dp strip above its seam | lists reserve its height |
| viewer top / bottom bar | a gradient of the ground, 92% to clear | — | cutout and status / navigation |
| now playing | — | 56 dp | the browser's one bottom strip |

**Rules**

- **Insets** are taken once. In the browser, a single strip after the last bar clears the
  navigation bar, and no bar adds its own (`check-insets`).
- **Overflow:** a bar that can hold more than fits scrolls sideways with the scroll cue (`HScroll`,
  `check-scrollcue`). The cue is the strip itself fading out at an edge with more beyond it, its
  pixels losing alpha rather than a colour painted over them, with a bare chevron in the faded
  part, and the tree's sideways slide fades the same way. Never a capsule, a fill or a hard cut.
  How much fits before it scrolls:
  - The bottom bar fits 6 and scrolls from 7.
  - The pill fits 5 and scrolls from 6. With Settings › Selection bar › Action buttons off, the
    pill is one row with no strip: the count, the selection's size, Select all, Invert, then More
    and Clear. More opens every action, from the same list as the buttons.
  - A viewer's bottom bar holds what fits, and the rest goes in More.
- **Labels under icons** are 9.5 sp. Squeezed, they shrink by `LabelFit` to 7.5 sp, then wrap,
  and never cut inside a word. `FitLabel` (`ui/FitLabel.kt`) draws one at any size; a tile's label
  is 11 sp shrinking to 9.
- **[M] A label is never cut to one line with an ellipsis** (`labels`). A label the app writes
  (a tile, a button, a menu row, a segment) gets `FitLabel` or at least two lines. Only a name,
  which can be any length (a file, a Locker, a picture), is cut on one line, with a
  `STANDARD OK` saying it is a name.
- **One icon-button size per bar**: on the top bar, 34 dp with 8 dp corners and 7 dp padding.
- **The bottom bar in landscape.** Where the side bar shows (`RAIL_AT_DP` and wider) and the
  window is wider than tall, on a phone or a tablet alike (`LandscapeBar.sideways`, by the
  window's own size), the bottom bar is drawn in one of four places, picked in Settings › Bottom
  bar › In landscape: a dock at the left edge (the default) or the right edge, or pinned at the top
  or the foot of the side bar.
  - A window with the side bar that is taller than wide (a tablet upright) has no bar. On a tablet
    the dock keeps its 56 dp; its entries stand from the top and the rest of the column is ground,
    as a navigation rail's do.
  - All four are the bottom bar's own entries from `BottomBarConfig`, drawn by the same item
    composable as the portrait bar (`NavItem`, with Activity's ring and count). The dock lays them
    out in a column with labels; the side bar's bar in a row without them. No placement keeps a
    list of its own.
  - The dock fits 6 and scrolls from 7, down, with the same fading cue. Beside a display cutout
    it keeps a gap of the cutout's own height plus 4 dp either end, fixed beside the cutout on the
    screen, never a whole empty entry. The entries sit against the gap above and below; each step
    of the scroll moves one entry across it, so it hops past the cutout as the finger moves, and
    the scroll comes to rest on a whole step, with no entry under the cutout (`DockFlow`).
  - The side bar's bar scrolls sideways with the cue, like the bottom bar.
- **One-handed mode** (Settings › Controls › One-handed mode; `browser/OneHand.kt`, drawn by
  `browser/ReachBand.kt`). The bars stand under the list and every list page starts low.
  - **The band.** Every pane kind with a list (`thumbPlan`, an exhaustive `when`; only the
    camera's viewfinder has none) stands a band over it, and its header sits at the band's foot.
    The band is half the viewport (`ThumbReach`), never shorter than its header; Compact is the
    header's own height; Pull down starts closed and opens to the half on a pull at the list's top.
    A finger moving up closes the band before the list moves; a pull at the top opens it again,
    and only a whole band lets the top pull refresh. A list away from its top keeps it closed.
  - **The band's header.** A page's title in Fraunces 600 at 32 sp (line 37 sp, letters
    -0.0075 em, `onSurface`) and its detail in the system face at
    13.5 sp `fg2`, 16 dp in from the sides and 12 dp off the band's foot. Each is one line at any
    length (`FittedLine`, the rule is `LineFit`): smaller until it fits, and squeezed sideways only
    past that, never wrapped, cut or faded. The title's line keeps its 37 sp height whatever size
    it lands on, so a long name never moves the header. The drive line above a folder's title is
    held the same way: the drive's name and its free space each one fitted line, the name at most
    45% of the line so the bar keeps the rest (`BandDriveLine`). check-standard's `titles` rule
    holds both. The header stands on a
    panel the band's full width (`bandPanel`): `surface` under a wash of the page's own colour,
    17% at its top to 8% at its foot, 14 dp of it above the header, and a 2 dp edge of that colour
    at 45% along its foot. The page's colour is `accent`, or the colour a page hands up through
    `bandInk` (a playlist's, from its cover). The room above the panel keeps the page's background.
    Inside a playlist the band's title is the playlist's name and its detail the count and running
    time; the playlist's own header then keeps its cover and buttons and leaves the name out. A
    heading hands its title back when it leaves, so the page under it shows its own again. A heading inside the page
    hands its title and detail up (`bandTakesHeading`) and keeps only its actions, so no page prints
    its title twice. A folder's adds its drive (12 sp `fg3`, a 6 dp bar with 3 dp corners, `accent`
    over `sunken`, then the free space, both 12 sp `fg2`) and a row of actions: pills 35 dp tall,
    18 dp corners, `sunken` at 60% so they sit darker on the panel, a 16 dp `fg2` icon and a 13.5 sp label, 8 dp apart, 13 dp under the detail. Every
    action is one the app already has (the dock's New fan, the View popover's sort, More's Select all).
  - **The bottom.** Tabs in path bar (the default): no tab strip; the menu button opens the top
    bar, and the open tabs are a count at the start of the path bar (22 dp, 6 dp corners, a 1.5 dp
    `fg2` outline, 12 sp; `sel` with an `accent` figure while the strip is out), which slides the
    strip itself in above the path bar until a tab is picked. One bar also folds the pane header
    into the top bar (its search a 34 dp button; Refresh leaves the bar for More and the pulls) and
    brings it back for search, Home's edit row, a split archive and two panes. Four rows keeps all
    three rows.
  - **Filet in the space** (on by default, not offered with Compact). Where the band's room above
    its header holds it with 16 dp to spare, the room shows Filet's mark centred: the picked app
    icon in an 82 dp box, 3 dp, then the name traced in Fraunces at 40 sp, drawn by the opening's
    own pieces (`IconArt`, `NamePath.draw`). It arrives on the opening's timeline once per launch,
    then idles: the icon floats 2.4 dp over 6 s, its front breathes to 90% over 7 s, a light crosses
    the name every 9 s from 4 s in, the letters wave 3.5 dp every 13 s from 6 s in, 90 ms apart. A
    tap on the icon opens its front to 55% over 950 ms and three files (off-white, a `fg3` hairline)
    hop out from between its back and its front; a drag tugs it up to 33 dp on a spring (stiffness
    170, damping ratio 0.46); a tap on a letter jumps it 11.8 dp and traces its outline again; a
    600 ms hold on the name replays the arrival. After 20 s of idling it settles over 1.6 s and
    rests, asking for no frames, until it is touched or the band opens again. It runs only while the band is open and the app is
    on screen, is still with the phone's animations off, and a screen reader skips it.
  - **Hide bars while scrolling** slides the rows above the music strip and the bottom bar away
    after 24 dp of travel down a list, and back after 24 dp up.
  - **Floating pieces.** The Top pill sits at the foot of the list, 14 dp over whatever floats
    there, and opens the band with the list. The bar's menus open upward by preference.
  - **Sideways** the mode steps aside unless Sideways too is on.
- **A cutout beside the side bar** moves only the line it overlaps. The side bar runs to the
  screen's edge, and a row or heading that the cutout's rectangle overlaps by more than 4 dp is
  inset past it while it overlaps, then returns as it scrolls on. Never a strip down the whole
  column.
- **The side bar's edge** draws no line and takes no width: it rides on the side bar's own right
  side (its last 12 dp are the drag area), so the side bar meets the list directly. The change
  from the side bar's `raised` to the list's ground is the boundary, and the handle is the edge's
  only mark: 3 dp wide and 32 dp tall at rest,
  4 dp while it is dragged; `fg3` at 45% at rest, `accent` while dragged. It stays visible at rest and covers nothing.

- **Big-file mode in the text editor** (`handlers/big/BigEditorScreen.kt`) adds four pieces to a
  viewer's top bar, all on `high` under it, each a row of text and 6 dp text buttons in `accent`:
  - **The line under the bar**: 2 dp, `accent` filling from the start, for one wait at a time in
    this order: Save, then a search, then the count of lines. Nothing drawn when none is running.
  - **The find bar with Replace**: the query, its count ("3 of 18,402…", the ellipsis while the
    search runs; "No matches" once done), Previous, Next and Close, then a second row with a
    "Replace with" field, Replace and Replace all.
  - **The changed-on-disk strip**: “name” changed on disk in `warn`, then Copy my edits and Reload.
  - **The selection strip**, for a selection past what the editor holds: Selected and its size,
    Copy, and Save selection as a file… once it is past about 1 MB.
  - Its rail is the app's `FastScroller` with `pinned`: shown at rest too, the bubble saying how
    far in and the line once it is counted. Never a second scroll bar.

- **Selecting in a reader** (`readers/pick/PickLayer.kt`) is one layer over every page an engine
  draws: Word pages, books, slides and sheets, and over a PDF, whose pages Android draws and the app marks
  (`readers/pdf/`). The page marks what is selected; the layer adds the rest.
  - **A finger held still** for 480 ms selects the word or the cell under it, with a long-press
    buzz. Moving first is always a turn or a pan. A tap elsewhere, or Back, lets go.
  - **The handles**: for text a 19 dp drop in `accent`, its square corner at the letter; for cells
    a 14 dp `accent` dot in a 2 dp white ring on the corner. Each takes touches 40 dp wide.
  - **An end being dragged** keeps to the line at the finger's height, inside its own column or table
    cell, however short that line is (`filet-runs.js`, one set of rules for PDF and Word).
  - **The bar**: `high`, 14 dp, a 1 dp `lineSoft` border, no shadow. Copy, Select all and Share, each
    40 dp high with a 16 dp `accent` icon and a 12.5 sp label, a seam between them. On a sheet
    the cells' name comes first, 11.5 sp in `accent`.
    "Select all" takes everything there is, or the chapter of a book; where it takes the page it says
    "Select page" (Word, PDF).
  - **Its place** is 12 dp over the selection, else under the handles, else in the middle of it.
    It is gone while a handle is dragged or the page moves. `PICK_BAR` is the one switch that puts
    it at the foot of the screen instead.
  - **A page with no words** says so in a toast: "This page is a scan, so its text can't be selected"
    where there is a picture on it, else "No words to select on this page", or "The words on this page
    can't be read". A PDF's words are only fetched at the first hold or search, with an 18 dp ring at
    the top right meanwhile.
- **Highlighting in a reader** (`readers/marks/`) is one set of parts over Word pages and Reading, PDFs,
  slides and books. A comic has bookmarks only.
  - **Highlight** is the first button of the selection bar, with the marker. The bar then has four, so
    Share is its icon alone. It marks at once in the colour used last.
  - **The bar over a highlight**: the selection bar's box, with five 21 dp dots (the chosen one ringed in
    `onSurface`), a seam, then Underline, Note, Copy and Remove as 16 dp `accent` icons. It comes with
    a new highlight and with a tap on an old one, and goes when the page moves.
  - **The five colours** are `MarkInk`'s: Yellow, Green, Blue, Pink, Orange, the same in every palette. Light
    behind dark words, deep behind light ones, laid on with multiply or screen so the words stay as they
    are. Underline is a line at the foot of the words. A note shows as a 4 dp dot at their end.
  - **The list** is a tab of the Contents sheet: a 4 dp bar in the colour, the words, the note, the page. Copy
    all and Share as text stand under it. A PDF, which lists no contents, has the marker on its bar.
  - **Save** is always on the bar, dim while the file has everything; a tap then says "Already saved".
- **A bookmark** is a ribbon beside the page number, filled in `accent` when the page has one. Bookmarks are
  the last tab of the Contents sheet.
- **Paper** is one choice for Word files, PDFs and slides, and another for books, with the same five papers.
  White is the file as it is. On any other the page is drawn again in the paper and its ink, and pictures
  keep their colours.
- **A page still being drawn** has a 28 dp `accent` ring in its middle after 250 ms, never sooner. One
  that takes over 3 s is said once for each opening, in a toast.
- **Repeating a part, and chapters** (`handlers/PartControls.kt`, the bar in `handlers/Transport.kt`) are one
  set of parts for the video and the music player. Neither player looks any different until they are used.
  - **A hold on Repeat** opens its menu (`RepeatMenu`, a `PopMenu`): the ordinary ways with a tick on the one
    in force, Repeat a part with its last times in mono at the end, then Chapters and parts. A tap cycles as
    before, and ends a part first when one repeats.
  - **The part on the bar**: a stretch 16 dp tall in the bar's colour at 30% with a 1.5 dp edge above and below, and
    a handle at each end, 7 x 24 dp (8 x 28 dp in the hand) with a dark rim. A handle is taken within 20 dp. While one is
    held, a card over it shows the time to a tenth and, for a video, the picture there; the video itself stands
    at that very frame. Pulling away from the bar makes it finer, as seeking does.
  - **Chapters on the bar** are 2 dp gaps in it. Two nearer than 5 dp are drawn as one piece.
  - **The middle of the clock row** is the part's pill (24 dp, the times, a heart, a cross), else the chapter's name
    between two chevrons, else empty. It is laid out no taller than the clocks, so nothing moves when it comes.
    On Immersive, whose clocks are at the bar's ends, it stands over the bar.
  - **The sheet** has two tabs, Chapters and Favourite parts. One made here has the ribbon in `accent`, a pencil that
    renames it where it stands and a bin; one of the file's own has neither. Save is at its head, dim when
    there is nothing to save or the file can't hold chapters, and a tap on the dim one says which.
- **Another device's files** stand among this phone's in one order (`hive/HiveMerge.kt`), told apart by the row's
  second line: the device, then its folder ("Honor · Download"). Which lists they are in is chosen for each device in
  its sheet (`hive/HiveSheet.kt`), a grid of switches 6 dp apart, 40 dp high, 8 dp corners: `sel` with an accent
  edge when on, `sunken` when off, New files across the top and the categories in Filet's own order below it.
- **A drive that can't be reached** takes its files with it (`browser/DriveStanding.kt`): off Home's cards, Recents,
  the categories and a search's remembered rows, and back by itself. Bookmarks and playlists keep theirs, since
  those were put there by hand. A tap that finds a drive gone says "<drive> can't be reached any more" and both
  lists change with it. With Settings > Browsing > Show files of drives that are off, such rows stay at 45%.
- **A pinch is live**: what it sizes follows the fingers, words that flow included. A number may stand
  over it; it never stands in for it.

## 7. Rows, chips, empty states

**Rows**

- **File rows** are `FileRow`, sized by `ViewStep` alone (`data/Prefs.kt`).
- **Tab lists** use `TRow` (avatar, name, detail) and `NRow` (dot, thumbnail or glyph).
- **Headings** are `SectionRow`. A list kept by date (the Bin) heads its groups Today,
  Yesterday, Last week, Earlier (`BinRules.head`), each `SectionRow` with its count.
- **A days pill** says how long something has left (`BinDaysPill`): 9.5 sp on `high`, 6 dp
  corners, 6 x 1 dp padding, "30 d" / "tomorrow" / "today"; three days or fewer in `warn` on
  `warn` at 14%. It sits under the size on the row's end.
- **A bin row** is a file row in the bin's shape: the 40 dp thumbnail of the held file (its own
  picture, ▶ on a video) or its kind tile, the name with its middle given up, then the drive as
  a tag and the folder it came from in mono with its start given up, the size and the days pill
  on the end. A place that isn't loaded (a network drive) is a row "Not connected, so its bin
  isn't read" with **Load**.
- **A tag's key and value** is `MetaRow` (`metadata/MetadataScreen.kt`), wherever one is shown:
  the key in mono 9.5 sp `fg3`, the value in a `sunken` field with 9 dp corners, "not set" in
  `fg3` when empty. A value a lookup filled says "· found" after its key in the accent, and
  under the field "was" and the value it replaces, struck through in `bad`, or "was not set".
  Old and new are never left to be guessed. Read-only (a clean-up lookup line lists the keys it
  writes this way), the value wraps rather than being cut.
- **Settings rows** are `ToggleRow`, `SliderRow` and `SegmentRow`, each inside `HoldHint` and each
  naming its `key`, so Settings search finds it (`check-settingsindex`).
- One on/off control per kind of surface:
  - `CompactSwitch` in Settings
  - `PanelSwitch` in a panel
  - the tick in a menu
- **A mark on a file's icon** is drawn by `FileThumb` (`browser/ThumbIcon.kt`), so every list,
  tile, tree row, result and picker carries it at once: a disc in the icon's bottom-end corner,
  under half the slot, ringed 1.5 dp in `high`, its glyph at about 60%. One at a time: the pick's
  chosen tick (`accent`, `Check` in white) wins over the lock of a file encrypted inside an archive
  (`fg2`, `Lock` in `high`; `VNode.encrypted`). A folder never carries the lock, and a file with
  it gets no thumbnail.
- **A row that can be dragged** (`browser/ListDrag.kt`, pipe `reorder`): Up next's songs, a
  playlist's in Rearrange mode. Its grip is `DragGrip`, on the right (a 40 dp target, the 16 dp
  `Grip` icon in `fg3`, `accent` while lifted): the left of a song row holds the cover it is found
  by. The grip drags at once; a hold anywhere on the row lifts it too. A lifted row is `raised`
  with a 16 shadow on 10 dp corners and rides the finger; the others slide out of its way in
  200 ms (`animateItem`), and the list scrolls by itself near its top and foot (`EdgeScroll`).
  A row that carries others (ticked or selected songs) takes them out of the list as it rises,
  shows their edges stacked under it and a "N songs" tag in the page's colour on its top right
  corner, and puts them down together in their order. Every such row also says Move up and
  Move down to TalkBack. A list never gets a second way to drag: it uses `rememberListDrag`.
- **Up next's chips** (`QueueChangeChips`): once the queue differs from how it started, one row
  under its name and above Shuffle and Repeat: "Apply changes to <name>" filled in the queue's
  colour (11 sp, the name SemiBold, two lines before an ellipsis, 12 dp corners, 12 × 6 dp),
  "Save as new playlist" outlined in it (a `Plus` icon), and an `fg3` cross that puts them away
  until the queue changes again. A queue from no playlist has only Save. Nothing applies itself.
- **Rearrange mode** (a playlist's, `ArrangeTop`): its bar replaces the playlist's header and
  stays at the top while the list scrolls: Cancel (12.5 sp `fg2`), the name (13.5 sp SemiBold,
  one line) over "Rearranging · N moved" (10 sp `fg3`), and Done (12.5 sp SemiBold, filled in the
  playlist's colour, round ends, 15 × 7 dp), 54 dp tall on `surface`. Under it a row of tool chips
  (`ToolChip`: 30 dp, round ends, `sunken`, a 13 dp `fg2` icon and an 11.5 sp `fg2` label, 45%
  while they can do nothing): Sort by with its caret, Reverse, Undo. A tap ticks a row; ticked
  rows get the floating bar of the selection (`FloatBar`), saying "N ticked" with Move to top
  and Move to bottom. Done saves, Cancel discards, Back asks when something moved.
- **A note with Undo** is `UndoNote` (`ui/UndoNote.kt`): a 20 dp round-ended pill in
  `inverseSurface`, 12 sp text and an "Undo" in `inversePrimary`, 5 s, swiped away either way.
  There is one: Carry on's Forgot, the folder icons and Up next's Apply and Save all use it.
- **A part of a split archive** (`Sounds.z01`, `x.7z.001`) is drawn as its archive's type
  (`FileKind.partArtOf`), the same call that decides its glyph and its tap.
- **The up row** (`browser/UpRow.kt`): a folder named `..` before a folder's rows. Its folder is
  the folders' own look (FileThumb, so Drawn, Legacy or Legacy outline as set), bare inside and with
  no emblem, with an up badge on its bottom corner: LinkBadge's `accent` disc, size and place, its
  arrow in `sunken` pointing up. In a list it is a row of the step's own size (icon, height,
  padding, name size), its name alone, under the folder's head when it has one (the head is the
  folder's own; Up is the first of its rows). In a grid it is the first
  tile, after a head that spans the grid, the size of every other tile, with "Go to parent folder"
  in `fg3` under the name on the Large grid only. A tap goes up one folder, as the toolbar's Up
  does; a hold selects everything in the folder, and with everything already selected, clears
  the selection (`UpRow.holdClears`). It is not a file: no selection, no hold menu, no count. It takes a drop as a folder row
  does, lit in `drop` while a drag is over it, and the files go where Up goes. It shows wherever Up
  goes somewhere (`UpTarget`, the one answer the toolbar's Up, Back's climb and the row all read):
  on the device that is up to `/`, Internal storage's own top included, through `/storage/emulated`
  and `/storage`, which list the steps down to the volumes and Android's own system folders when
  Android refuses their listing (`VolumeAncestors`, `SystemFolders`). Not at `/`, at a network or other drive's top (above it is the server's
  address space), in a search, in a tree, or at the Locker's top. Settings › Browsing › Up row turns
  it off.
- **Disk map** (a view of the file browser, like Tree; mock `filet-diskmap-mock.html`). Its parts,
  top to bottom, all outside the lazy list (they are not `lead`):
  - **The state bar**, 28 dp under the toolbar: `accent` at 12% with a hairline of `accent` at
    25% above and below; the map glyph and **Disk map** in `accent` (11.5 sp, 600), what it shows
    in 10.5 sp `fg3`, and **Turn off** last, an outlined text button (`accent` at 45%, 7 dp).
  - **The strip** on `surface`: the size here (18 sp, 600) and "here · N% of the drive" (11 sp
    `fg2`), **By type** and **Largest** as accent links (lit: `fg` on an `accentDim` pill; Largest
    is the largest files under here as one list, kept from before the pull-down); the drive bar (6 dp,
    3 dp corners: here, the rest, apps and system hatched, free as the ground) and its legend
    (10.5 sp, 7 dp swatches); then the chip line: map chips, 11 dp corners, 1 dp `outline`,
    10.5 sp `fg2`; a lit one `fg` on `accentDim`; the hints chip in `warn`, Changes in `good`.
    An applied filter is a chip per part with a × that drops that part; × here only ever
    removes a filter part. `MapChip(label, lit, tone, onRemove, onClick)` (`storage/MapChip.kt`)
    is the map chip: the strip's chip line and Duplicates' kinds. With `onRemove` it ends in a ×
    that drops that filter part. A hint applied whole is one chip named by the hint.
  - **The pull-down**: folded, the **named bar** (26 dp, 5 dp corners, a segment per item as wide
    as its bytes, 1 dp `sunken` seams, "**name** size" in the kind's word ink when it fits, else the
    name cut by `NameElide`, else nothing and named on a hold). Open, the **boxes**: every item its
    own box (never an "others"), squarified, laid out at full view's height and scaled to the
    drawer's (`MapBoxes.stretched`), 4 dp corners, 1 dp ground seams; a folder's name after "▸ ",
    a file's on its kind ink at 75%; the size and share under the name when the box is 30 dp
    tall; a folder's kind mix as a 4 dp strip at its foot. A picture or video box of 46 × 40 dp or
    more shows its thumbnail cropped to fill, a 3 dp kind-ink edge on its start side, a 30 dp
    shade under white words; a video of 60 × 50 dp or more a 22 dp ▶ disc. Selected: a 2 dp
    `accent` ring inside and the 17 dp accent tick in the top corner. Pressed (a finger down on a box
    or a named-bar segment, until it lifts or moves off, or a dragged file over a folder's box): the
    2 dp `accent` ring and an 8% white wash, no tick. In the basket: hatched `bad`.
  - **The grip row**, 30 dp on `surface`: the 36 × 4 dp handle centred and worded buttons (11 sp,
    600, `accent`, 7 dp corners): "Pull down for boxes ▾" folded; "▴ Fold" and "Full view ▾" at
    half; "▴ Show the list" in full view; the way out ("↰ Up to …" in full view, "‹ All kinds" or
    "‹ <kind>" in By type) on the other side. A drawer never has a bare ×.
  - **The drawer's motion** is `DrawerStops`: three stops, a drag that follows the finger and
    catches on full view past 85% (and lets go under 78%), snaps that ease out over
    `snapMillis`. With `reduceMotion()` every move is instant.
  - **The basket bar**, always at the map's foot, floating 12 dp in from the sides and above the
    bottom bar: 32 dp, 11 dp corners, `raised`, a 1 dp `outline` edge and the floating card's
    shadow; "Basket · drag files or folders here", or "Basket · **N** · size" and **Review**. While
    a row or box is dragged it grows to 44 dp, `bad` dashed, "Drop to add to the basket"; in full
    view it docks flat under the grip row (38 dp, full width, a top hairline) and lights in place.
    While anything is selected the selection pill takes its place; in full view the pill covers the
    docked basket, the grip row and the legend, and the boxes stop above it only by what it needs
    beyond those (a `sunken` strip under the grip row), so no box is under it. While a file is dragged out of the map, the pill steps aside and the basket shows.
  - Boxes and named-bar segments are file rows in another shape: the same tap, hold menu,
    selection and drag as the rows, read from the list's own tap set; a folder's box takes a drop
    into that folder. One path: the hold's decisions are `HoldDrag`
    (`browser/HoldDrag.kt`), which a row's detector and the boxes' one detector both call; never a
    second copy of them. Boxes are drawn on one canvas (a folder of thousands stays one node),
    with pictures composed over it only for the boxes big enough to show one.
  - **Duplicates** is drawn inside the pane in place of the list. Its strip, on `surface`:
    "‹ Back to the map" (12 sp, 600, `accent`, 8 dp corners), the size that could go (18 sp, 600)
    and "could go · N groups · here and below" (11 sp `fg2`), "Checked N files · read whole: M"
    (10.5 sp `fg3`) with "Add picked to basket" in `accent` at its end, then the chip line.
    Groups, largest waste first, each after a seam: the name (`fg`, 600) and what could go ("not
    picked" for same name, other size), the reason line (10.5 sp, `warn` for same name, else
    `fg3`), then a 40 dp row per copy: an 18 dp round tick, its place and date, and the KEEP tag
    (10 sp `good`, 8 dp corners, `good` edge) with why.

**Chips**

- **Action chip:** 7 dp corners, 10 × 5 dp padding, 11–11.5 sp, as `ConsoleChip`. Quiet in
  `fg2`; a primary one in `accent` with `onPrimary` text.
- **Text button:** `SmallBtn`, 6 dp corners. While its work runs it says so ("Testing 3 of 5…")
  with `enabled = false`: `fg3`, no tap. A row's own text button whose work is running gives its
  place to a 14 dp spinner (`accent`, 1.5 dp stroke) until the result is written under the row
  (Portal's host Test).
- **Status:** `Pill`.
- **Choice chip:** one chip in a row of choices (a part size): `DlgChip`. The action chip's
  measures with a 1 dp `outline` edge, text `fg2`; the chosen one `sel` with an `accent` edge
  and `accent` text, as a search pill in force. A size is in mono.
- **A Custom value:** a setting whose choices are sizes (or counts, or times) ends its chips in
  **Custom**. The tap opens a `Dlg` (`CustomSizeDialog`, `settings/CustomSize.kt`): one
  `DlgField` with the number keyboard and the unit as its suffix, a `DlgSegments` under it for
  the unit, Cancel and a primary Set that stays off until the value parses. While a typed value
  is in force the chip is lit and reads `Custom · 1.5 GB`; the field opens filled with it. What
  is accepted is a pure function with a test (`CustomSize.parse`): an empty field, zero, a
  negative and an absurd size are refused under the field in `bad`, never read as Never or as
  another step. A unit is a segment, not a second field, so a size has one place to be typed.
- **A choice of two to four:** a segmented control (`SegmentRow`): an 8 dp group with a 1 dp
  `lineSoft` edge. Inside a dialogue it is `DlgSegments`, cells of equal width with a 1 dp
  `outline` edge and dividers, since `lineSoft` vanishes on raised. The lit cell is `accent`
  with `onPrimary` text in both. Segments that are tabs over work running at once (Elevated
  access's Set up) carry a state mark before the label, in the label's ink (`SegMark`): a 9 dp
  spinner while it runs, a 7 dp dot pulsing while it waits on something elsewhere, a 7 dp `warn`
  dot when it failed. A tab keeps its own progress while another is shown.
- **Two views of one file in a viewer** (`CodeFormSwitch`, `apk/manifest/CodeFormSwitch.kt`):
  `DlgSegments` in a row of its own directly under the `ViewerBar`, 12 dp in from each side and
  6 dp above and below. **Code** on the left and **Form** on the right, in every viewer that has
  both: the APK manifest editor and a workspace's AndroidManifest.xml in the code editor. The bar
  above keeps its own actions; the switch never replaces it. Where the two views are one unsaved
  edit (the APK editor), switching never asks. Where the other view reads the saved file (the
  workspace), leaving a side with edits asks first (`SwitchAsk`: Cancel, Don't save in `bad`,
  Save and open … primary), and the side left stays composed beneath, so the code editor's cursor,
  scroll and undo are there on the way back.
  - Word's **Pages** and **Reading** (`readers/word/WordScreen.kt`) wear the same switch. While the pages
    are still being laid out under the text, Pages carries the running mark (`SegMark`).
- **The readers** (`readers/`): Word pages, slides, sheets and books, each drawn in one locked page.
  - **Find** is `FindBar` under the viewer's bar, on `high`: the words, the count ("3 of 18", an ellipsis
    while it looks, "No matches"), Previous, Next, Close. One for all four.
  - **The place** is `PagePill`, "3 / 48", 14 dp over the page's foot; a tap asks for a page (`GoToDialog`).
  - **Contents** is `ContentsDialog`: the title, "page 12" in 10 sp `fg3` at the end, "here" in `accent`.
  - **A sheet's sizes** are a panel at its foot: `raised`, 14 dp corners, a `lineSoft` edge, an 8 dp shadow,
    330 dp wide sideways. `DlgSegments` picks Size, Columns or Rows, one `FiletSlider` changes it with its
    state in words beside it, and two buttons under it fill the screen or go back to Excel's own sizes.
    Size follows the finger; columns and rows change when it lifts.
  - **A book's bars** come with a tap in the middle: the viewer's bar, and at the foot, on the ground at 97%,
    the chapter, a 10 dp track with a mark at each chapter and a 4 × 24 dp thumb, the page and what is left of
    the chapter. Sliding shows a 172 dp card of where the finger is, and nothing moves until it lifts.
  - **After a jump** a pill at the foot offers "Back to page 12" and a cross. It goes by itself after 5 turns.
  - **Papers** (`ui/theme/Papers.kt`) are the grounds documents lie on, apart from the palette: a workbook's
    white, a book's White, Cream, Sepia and Black. Filet's own controls never wear them.
  - **What can't be shown** says so in two lines with Open in another app and Close (`ReaderMessage`). Where an
    older view takes over, one `warn` line over it says why (`FellBack`).
- **An edit form over a file's text** (`ManifestForm`): sections with a 13 sp title and a `fg3`
  count; a field, switch or row that differs from the file as opened has a 5 dp `accent` dot in a
  14 dp gutter before it. A removed list row stays, struck through in `fg3`, with Undo, until Save.
- **A list with a scroll bar** (`FastScroller`, `playback/FastScroller.kt`) passes it a
  `ScrollBarHold` and makes every row a `ScrubRow`: a row that comes into view while the bar is held,
  or while the list is flung faster than 2,500 dp a second (`ScrollSpeed`), is drawn light - the full
  row's size and places, painted as one element where it can be (`LightTrackRow`), names as plain
  lines at their starting size, a picture only when already decoded, nothing to press - and turns
  full once the bar is let go or the list slows below 500 dp a second (`ScrollBarHold.rushing`;
  under 1,200 dp a second new rows stop coming in light), spread over `pace` frames: two rows a
  frame by default, one for the folder list and grid, whose full rows cost more. A drag brings in a
  screenful of new rows a frame and a fast fling two or three; full rows there are what dropped
  frames. A new list with a scroll bar writes its light row first; a list with light rows and no
  bar (Up next, whose edge holds the drag grips) runs `WatchScrollSpeed` alone. The folder list's
  and grid's light forms are painted too (`LightFileRow`, `LightFileTile`), from the full row's own
  rules: the name is the full row's fitted layout (`NameFits`, shared, so neither fits it twice), the
  icon the full row's drawing from what is already held (`heldFolder`, `Thumbnails.peek`), the
  words what is already known (a held count, the total last shown, a known bitrate), and the
  height the full row's measured one (`RowHeights`), so turning full moves no pixel. What painting
  does not draw keeps the `light` switch on the full row (`LightRows.paints`: a tree row, a
  selected, chosen or locked one, a link, a part or damaged file, Disk map, the Legacy looks). A
  row that comes back into view starts from what it knew (`FolderCounts.peek`, `RowTotals`,
  `FolderCovers`, `NameFits`), never from blank. The folder list's
  bubble names the row's place in the folder's own sort (`FolderScrollLabel`): the first letter,
  the day, the size or the type; a tree row its top-level folder's; nothing over search results.
- **A wait over a picture** is `PictureWait` (`ui/PictureWait.kt`): a white spinner (26 to 34 dp
  over a player, 24 dp on a poster) and under it, at 11 sp white on a 45% black chip, which wait it
  is ("Waiting for preview", "Buffering the stream"). Never a bare spinner over a picture or a
  video, and never over the controls. Still at a quarter with animations off. In a list, waiting
  is still a progress row (rule 9).
- **A row in a card of rows** (§5): a 44 dp `sunken` well with 12 dp corners holding the thing's own
  picture (its tab art through `TabArt`, 38 dp; the line glyph with the plainer icon style), the name
  at 14 sp Medium, what it is for at 11 sp `fg2` on up to two lines, then its trailing control.
- **A row's pin:** a row that can be kept somewhere else (a tool in the side bar,
  `tools/ToolsScreen.kt` `PinToggle`) ends in a pin on a 40 dp round target: `PinFilled` in `accent` when on, `Pin` in `fg3` at 55% when off, 18 dp. Always there, never
  an edit mode: the rows stay rows that open things, and nothing reads as a selection left on.
- **A tab's parts:** a Settings tab too long for one page is split into two to five parts
  (`SettingsPart`), shown as one row of segments the width of the page under the tab strip
  (`SettingsParts`, 12 dp in from each side): the segmented control's group and cells, each cell an
  equal share, its name drawn smaller before it is cut (`FitLabel`), the lit one `accent` with
  `onPrimary` text and semibold. Segments, not a second pill strip, so the row reads as inside the tab rather than as more tabs. Hidden while searching; a
  result opens its part.
- **Search pill:** `SearchPill` (`browser/SearchChips.kt`): round ends (20 dp), 9 × 3 dp
  padding, 10 sp. In force: `sel` fill, 1 dp `accent` edge, `accent` text. Otherwise: 1 dp
  `lineSoft` edge and `fg2`; `fg3` and no tap when it cannot apply. The reach row under the
  search field and the filters at the start of the field are both this pill; a filter adds its
  × (`onRemove`, a 16 dp round target) and is always in force. A tap on a filter's label puts
  it back into the field as text. A finished wildcard (`*.md`) is a filter pill too, labelled as
  typed.
- **Search field's clear:** `FiletIcons.Clear` (a cross in a ring), `fg3`, a 22 dp round target
  after the field, shown while there is a query. It empties the query, pills included, and keeps
  the search open. The bar's plain cross (`FiletIcons.Close`) at the end closes the search; the
  two are never the same glyph.
- **Tag:** `FiletTag(text, tone)` (`ui/tabs/TabKit.kt`), a word that marks a row: after the
  name in a list, under the size on a tile. 6 dp corners, 9 sp bold, 6 × 1 dp padding, the tone's
  colour on the same colour at 16%. `ACCENT` says what a thing is (a link's "Folder"), `GOOD`
  that it was checked and found whole (a Portal check's "There", "All there"), `WARN` that it
  may not be whole ("Part missing", "Not sure"), `BAD` that it is broken ("Damaged", a link's
  "Missing"). A tag still being worked out is the 14 dp spinner in its place. `filled` puts `onPrimary` on the tone, for a word that recommends rather than
  marks ("Recommended"). One tag per row at most.
- **Query token:** the suggestions under the search field (`FieldChips`): 5 dp corners, 1 dp
  `lineSoft` edge, 7 × 3 dp padding, 10 sp `fg2`. A token writes into the query; it is never
  lit, because it is not a state.
- A new chip uses these and never adds a private `Chip`.

**QR codes** (`qr/QrLarge.kt`, [M qr])

- Every QR outside the QR maker is a **`TappableQr`**: `FiletQr` with a 22 dp grow mark
  (`FiletIcons.Expand` at 11 dp on `high`, a 2 dp ring of `raised`) half outside its bottom-end
  corner, clear of the modules. The code and the mark both open the large view.
- **The large view**, `QrLargeStep`: the host's icon and name, "<kind> · scan with Filet or any
  camera", the code at up to 280 dp (narrower screens get the width), one centred 11 sp `fg3`
  line saying what it opens and until when, then Save image and Done. A dialogue turns into it
  (§2); a code on a screen opens it as `QrLargeDialog`. Brightness is left alone.
- **Save image** writes the code as drawn, white margin and badge included, through Filet's
  picker in save mode (`saveQrPicture`), named "<kind> - <name>.png" (`QrShown.fileName`). A
  sheet that calls it steps aside while the picker is up. Not offered over another app, where
  there is no Filet picker.
- The QR maker keeps its own large code and its own Save, Share and Copy.

**Copy** (`ui/dialogs/CopyCheck.kt`, [M copy])

- A copy that leaves its control on screen **answers with a check on it**: an 18 dp `good` disc,
  a `raised` tick and a 2 dp `raised` ring, half outside the control's top-end corner (a row's
  on its glyph tile), for 1.5 s after each tap. A second tap restarts it. It springs in and
  fades out over `Motion.MID`. The card still says what was copied; the check says which
  control did it.
- Footer buttons are `DlgCopyBtn`, rows `DlgCopyPick`, a link `DlgCopyBox`; `SmallBtn` and
  `SmallButton` take `copied =` from `rememberCopied()`.
- A copy that closes its dialogue has nothing left to wear a check, and says so with
  `STANDARD OK`.

**Scroll cues** (`ui/ScrollCue.kt`, held by `check-scrollcue`)

- **One idea in two directions.** The content itself fades out at an edge with more beyond it (an
  alpha mask, never a painted colour, so there is no ground to match), with a bare chevron in the
  faded part that scrolls most of a screen on a tap. Nothing at all when everything fits.
- **Sideways:** `HScroll`, and the tree's slide. **Down:** `Modifier.scrollDown()` for a column,
  `.downCue(state)` last in a lazy list's own modifier (so only the content fades, not its
  background). A file list also passes its folder and `LocalPickInset`, so the cue sits above a
  floating pill or pick card.
- **Only the chevron takes a tap** on a list: its edge crosses rows, and a tap beside the chevron
  belongs to the row.
- **A tab's list and the Top pill:** under "Arrow, then Top" the up chevron shows until
  `BackToTop` would, then the pill takes its place, top centre, 8 dp under the top bar. Under
  "Top only" a tab's list has no up chevron.
- **The look is a setting**, Settings › Appearance › Scroll cues, read through `LocalScrollCues`:

  | Setting | Choices (default first) |
  |---|---|
  | Sideways | Tight (18 dp fade, content at 45% under the chevron) · Edge (10 dp, haloed chevron) · Arrow (no fade, haloed) · Wide (44 dp) |
  | Down | Fade + arrow (16 dp, centred chevron) · Corner (chevron bottom right, haloed) · Fade · Off |
  | Long lists | Arrow, then Top · Top only |
  | File list | Always · Until a scroll |

  A halo is the content losing alpha in a soft spot under the chevron, made like the fade.
- **Exempt, with a reason in the checker:** a crash screen, a picker wheel, a zoomed picture's
  pan, the breadcrumb, a code block in release notes.

**Empty states**

- `EmptyTab`: the glyph at 30 dp, what is empty (12.5 sp Medium), then the one way to fill it, in
  a few words ("Tap the star in any folder").
- A screen with more than one way in uses the card form (`ShortcutsEmpty`).
- **Waiting is not empty**. "Looking…" is a progress row with a spinner, never an `EmptyTab`.
  [M loading]
- **A failure** says what failed and what to do, in the same place.

## 8. Gaps in the kit

These are what the kit lacks for the rules above. Each is a change to the kit, not to the screens:

1. **`DlgField` has no error state.** Validation copies `NameDialog` by hand, and two dialogues
   still use Material's `OutlinedTextField` for it.
2. **No shared chip.** About 18 private `Chip`s differ in every measure. One `FiletChip(kind)` in
   `ui/tabs/TabKit.kt` would replace them.
3. **`DlgPick` has no `danger`.** "Remove bookmark" and "Remove access" cannot be red.
4. **On/off is drawn five ways in menus.** The tick in `PopRow` should be the one.

## 9. Known deviations

The baseline of `check-standard`. Each line is a file and the rule it breaks; fixing one lowers
the count, and `--write-baseline` locks the lower count in.

### By rule (mechanical)

- **windows (4 in 3 files)**
  - the grid peek is a raw `Dialog` (`handlers/TilePeek.kt`)
  - Material date pickers in `home/FileHistoryScreen.kt` and `qr/QrMakerScreen.kt`
- **confirm (6)**
  - no red header: Shutdown Filet (`browser/StopDialog.kt`), Remove password (`docs/PdfPassword.kt`),
    Forget a remote (`remotes/RemotesScreen.kt`)
  - a close cross beside the red button: `playback/PlaylistsScreen.kt`, `stage/StageScreen.kt`,
    `stage/StagesScreen.kt`
- **quotes (1)**: straight quotes round a name, `browser/Dialogs.kt` (Make a copy)
- **verbs (1)**: "OK" on the Not allowed card (`browser/Dialogs.kt`, `DeniedDialog`), which
  should be Close. The script prompts' Yes and No answer the script's own question, which Filet
  cannot name, so they carry a `STANDARD OK`.
- **material (3 in 3 files)**: `OutlinedTextField` in
  - `remotes/RemotesScreen.kt`
  - `report/ReportActivity.kt`
  - `settings/SettingsPage.kt`
- **loading (2)**: "Looking" (`home/FileHistoryScreen.kt`) and "Looking for devices…"
  (`nearby/NearbyScreen.kt`) as empty states
- **endless (1)**: the bottom bar's work ring is read while composing (`browser/BrowserScreen.kt`)
- **stillness (3)**: loops that ignore `reduceMotion()`
  - the bottom bar's work ring (`browser/BrowserScreen.kt`)
  - Home's scanning dots (`home/HomeOverview.kt`)
  - the player's marquee (`playback/PlayerChrome.kt`)
- **corners (18 in 11 files)**
  - 13 dp: `browser/ClipTraySheet.kt` ×2, `home/DriveTiles.kt`, `ui/tabs/TabKit.kt` (the storage
    tile)
  - 15 dp: `home/HomeEdit.kt`
  - 16 dp: `icons/FolderIconSheet.kt`, `nearby/IncomingViews.kt` ×3,
    `playback/PlaylistsScreen.kt` ×3, `qr/ScanScreen.kt`, `shortcuts/HoldMenuSection.kt` ×3,
    `stage/StagesScreen.kt`
  - 24 dp: `handlers/VideoScreen.kt`
- **separators (0)**: paid off. Every hairline is the seam. The fast scroller's rail is a filled
  track on the list's ground, not a rule, and carries a `STANDARD OK`.
- **colours (100 in 18 files)**
  - the incoming send card (`nearby/IncomingViews.kt`, 28)
  - the Stage screens (20)
  - the hold-menu chooser (`shortcuts/HoldMenuSection.kt`, 9)
  - document alerts (`docs/DocAlerts.kt`, 10)
  - the folder art (`icons/FolderArt.kt`, 8). Art may keep its colours in an art table, as the
    generated icons do.
  - the rest are in the baseline file

### Seen in the survey, held by review

- **Sheets drawn in the layout that do not copy `Dlg`** (§3), each with its own scrim and corner:
  - `update/UpdateSheet.kt` (45%, 18 dp, on `surface`)
  - `handlers/PlayerParts.kt` (`QueueSheet`, 42%, 20 dp)
  - `stage/StageScreen.kt` (`AddTray`, 40%, 18 dp, with no Back handling)
- **Hold menus drawn as dialogue sheets**:
  - bookmarks (`browser/Places.kt`)
  - drives (`home/DriveMenu.kt`)
  - jobs (`jobs/ActivitySheet.kt`)
  - sections (`browser/SectionEditor.kt`)
  - Home's file row (`home/HomeOverview.kt`)
- **The hold menu's divider is edge to edge**, and "Send to native index" (group PLACE) sits between
  FILE rows, so it is fenced by two dividers. Delete has no divider before it.
- **"Open with" has three names**, "Shortcut" and "Add to home screen" are two, and three screens
  spell out "Open location" rather than using `Labels`.
- **The tab chip's drag shadow is `14f` pixels**, the one shadow not in dp.
- **Empty states with no way in**: Scripts, Remotes, Nearby, Recent, Activity and Categories.
- **Blocked menu rows behave differently on each menu surface.**
- **`PanelPlace` has no RTL handling and no edge margin**, unlike `PopPlace`.
