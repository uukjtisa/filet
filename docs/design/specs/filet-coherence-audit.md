# Coherence audit: Locker, Portal, Share, incoming files and the gallery rows

Read against `34d4ce6`, which has the gallery rows (2026-11-20). This
replaces the draft of 2026-11-16, which was read against `2b9c8c2`. Every finding of that draft
was checked again; what has changed since is marked. Nothing in the app has changed because of
this audit. It is read-only on code.

This audit checks whether the newer features sit in the app the way their siblings do: the
Locker, Filet Portal, the Share page (Nearby), files sent from another Filet, the Share ›
submenu with Fast share, and the gallery rows (Add to gallery, Hide from / Show in gallery apps,
Hidden from gallery by this folder). Every cell comes from grepping where a sibling feature is
wired, then looking for this feature in the same place. That is the every-hook rule: if Copy is
in the hold menu, the bar's More and the viewer ⋮, a new action must be in all three, or be left
out of one for a written reason.

Legend: **✓** present · **✗** missing · **≠** present but inconsistent with its siblings ·
**—** doesn't apply · **Fn** the finding below.

## Where the references point

Paths are under `app/src/main/java/dev/niccc2007/filet/`.

| Short | File | Short | File |
|---|---|---|---|
| SA | `browser/SelectionActions.kt` | SBC | `browser/SelectionBarConfig.kt` |
| VR | `handlers/ViewerRows.kt` | VM | `handlers/ViewerMenu.kt` |
| ST | `handlers/ShareTarget.kt` | BVM | `browser/BrowserViewModel.kt` |
| HO | `home/HomeOverview.kt` | DM | `home/DriveMenu.kt` |
| SP | `browser/SpecialPanes.kt` | TT | `browser/TabTargets.kt` |
| BB | `browser/BottomBarConfig.kt` | SS | `shortcuts/ShortcutStore.kt` |
| SPG | `settings/SettingsPage.kt` | SI | `settings/SettingsIndex.kt` (generated) |
| CK | `data/ConfigKeys.kt` | NO | `jobs/Notices.kt` |
| LV | `locker/LockerViews.kt` | GR | `media/GalleryRule.kt` |
| NM | `nearby/NearbyManager.kt` | PS | `portal/PortalScreen.kt` |

The hold menu, the bar's More and the viewer ⋮ all read one registry, `selectionActions` in SA.
A row is in the bar's More wherever it is in the hold menu (BrowserScreen.kt:1666 and
PaneView.kt:2297 call the same function). The viewer ⋮ places each row by VR:52-77.

## Matrix 1: menus

| Feature | Hold menu and More | Bar button | Viewer ⋮ | Home's file sheet | Drive-card menu |
|---|---|---|---|---|---|
| Locker | ✓ Move to Locker SA:443-452; Release SA:453-457 | ✗ SBC:38-54, F8 | ✓ VR:56 | ✗ HO:1022-1031, F12 | ≠ no hold on its card, F7 |
| Filet Portal | ✓ in Share › ST:21 | ✓ through Share, SBC:48 | ✓ in Share ›, VR:52 | ✓ through Share, HO:1029 | — |
| Share page (Nearby) | ✓ "Add to nearby share" ST:30 | ✓ through Share, SBC:48 | ✓ in Share ›, VR:52 | ✓ through Share, HO:1029 | — |
| Share › and Fast share | ✓ SA:410-416, ST:21-33 | ✓ "share" SBC:48 | ✓ a submenu now, VM:136-138 (was ≠) | ✓ the same dialogue as the bar, BVM:4661-4670 | — |
| Gallery rows | ✓ SA:206-217, SA:223-250 | ≠ Add yes SBC:52, Hide/Show no, F14 | ≠ Add without the gate, F13; Hide/Show and the dim row left out with reasons, VR:59-77 | ✗ HO:1022-1031, F12 | — a `.nomedia` at a volume's top is ignored (NoMedia.kt:40) |

## Matrix 2: places and ways in

| Feature | Home card | Tools / side folds | Bottom bar | Home-screen shortcut | App-icon hold menu |
|---|---|---|---|---|---|
| Locker | ✓ HO:306-313, LV:306-343 | ✗ F9 | ✗ F9 | ✗ F9 | ✗ F9 |
| Filet Portal | — | ✓ "Portal" SP:75 | ✓ BB:49 | ✓ "Filet Portal" TT:72 | ✓ as a tab, `shortcuts/HoldMenu.kt:10` |
| Share page (Nearby) | — | ≠ "Nearby" SP:74, F4 | ✓ "Share" BB:48, TT:71 | ✓ "Filet Share" TT:71 | ≠ "Start sharing", "the LAN share" SS:73-74, F4 |
| Gallery rows | — | — | — | — | — |

## Matrix 3: settings, work and words

| Feature | Settings section | Search index | Activity cards | Notifications | Export keys | Wording |
|---|---|---|---|---|---|---|
| Locker | ✓ Storage › Locker SPG:1858-1860 | ≠ 2 of 4 rows, F1 | ✓ as Move, BVM:549 and the Release at BVM:595 | — | ✓ CK:146-149; password and files stay in its own files | ≠ "Release", F11 |
| Filet Portal | ✗ its tab only, PS:102-122, F2 | ✗ F2 | ✓ "Portal sends" NO:82; "Files received" NO:81 | ✓ through Activity, NO:105 | ✓ CK:261-264; sends stay out CK:291 | ≠ "Filet Portal" in Share ›, F6 |
| Share page (Nearby) | ✗ the page only, F3 | ✗ F3 | ✓ "Downloads by others" NO:80; its own steps as Everything else, F10 | ≠ "Nearby sharing" `nearby/NearbyService.kt:216`, F4 | ✓ CK:245-252; pins and codes stay out CK:286-290, `data/SettingsTransfer.kt:137-138` | ≠ five names, F4 |
| Incoming files | ≠ titled "Nearby" SPG:1968-1971, F5 | ✓ 6 rows SI:630-679 | ✓ "Files received" NO:81 | ✓ "Incoming files" `nearby/IncomingNotice.kt:71` | ✓ CK:254-260 | ≠ F5 |
| Share › and Fast share | — | — | — | — | ✓ fast-share keys stay out CK:288 | ✓ except F6 |
| Gallery rows | — no options | — | ≠ a toast only, F15 | — | — nothing is kept; refusals live in memory, BVM:3889 | ✓ |

The gallery rows also have a Details line, "Gallery", on every file and folder
(`browser/Dialogs.kt:518`, `:548`). The viewers open the same Details, so it is there too.

## Findings

Each finding is **new** (a proposed hub entry below), **decide** (it needs a yes or no before
anything is built), or **low**.

### F1. Two of the Locker's four settings rows can't be searched (new)
Still open. SI:585-596 indexes "Lock when you leave the Locker" and "Lock when Filet is put
away". `LockerSettings` (LV:351) draws two more, "Unlock with fingerprint" (LV:375) and
"Change password" (LV:389), and search finds neither. Both are drawn by a composable outside
SettingsPage.kt, which is how they got past `check-settingsindex`. See rule R2.

### F2. Portal's options are only in the Portal tab (new)
Still open. PS:102 (how long a link is kept), PS:115 (which hosts) and PS:122 (Scatter) write
`portal.keep`, `portal.hosts.off` and `portal.scatter` (`portal/Portal.kt:83-97`). All three
travel with Export (CK:261-264), but Settings has no section for them and search finds none.
Incoming files moved into Settings and left a jump row on its page
(`nearby/IncomingSettingsUi.kt:62`), so one question has one place. **Recommendation:** search
entries named for the three options that open the Portal tab. The options stay where they are.
This needs an index entry that opens a tab rather than a Settings row, which SI does not have
yet.

### F3. The Share page's own options can't be searched (new)
Still open. Allowing uploads, stopping when idle and how long a grant lasts (`nearby.uploads`,
`nearby.idle` at NM:759-760; `nearby.grant.lifetime` and `nearby.grant.idle` at
`nearby/AccessGrants.kt:172-173`) are set on the Share page and exported (CK:245-248). Search
finds none of them. **Recommendation:** the same as F2.

### F4. One page, five names (new)
Still open, and one more name was found.

| Where | Name |
|---|---|
| Tab, bottom bar, Home-screen shortcut (TT:71, BB:48) | "Share" / "Filet Share" |
| Tools and side folds (SP:74) | "Nearby" |
| Notification channel (`nearby/NearbyService.kt:216`) | "Nearby sharing" |
| App-icon hold menu detail (SS:73-74) | "the LAN share" |
| Activity kind (NO:80) | "from your Nearby share" |

The Share › row's detail, "On the Share page for phones nearby" (ST:30), already uses the tab's
name. **Recommendation:** the page is **Share** wherever it is named as a place: Tools, the side
folds, SS:73-74 ("Turn on the Share page and show the code") and NO:80 ("from your Share
page"). "Nearby" stays as a *heading* inside Share › for the ways that reach phones nearby,
which is what it means there. The channel can stay "Nearby sharing", because it describes the
activity rather than the page. See rule R1.

### F5. The incoming-files section is called "Nearby" (new)
Still open. SPG:1968-1971 titles the section "Nearby". Its notification channel is "Incoming
files" (`nearby/IncomingNotice.kt:71`), and a send from another Filet also arrives over Portal
(NO:81: "from another Filet, nearby or by Portal"), so "Nearby" is too narrow.
**Recommendation:** "Incoming files". The six search entries (SI:630-679) follow, since SI is
generated.

### F6. "Filet Portal" in a menu, "Portal" everywhere else in the app (new)
Still open. The Share › row is "Filet Portal" (ST:21), while the tab, the bar and Tools say
"Portal" (TT:72, SP:75). The "Filet" prefix otherwise appears only where the label stands
outside the app: the Home-screen name (TT:71-72) and the subject of a sent link (BVM:6972,
BVM:7000), where it rightly stays. **Recommendation:** the row becomes "Portal", keeping its
detail line. See rule R3.

### F7. The Locker's card has no hold menu, and every drive card has one (new)
Still open. A drive card's hold opens DM (HO:342 → HO:684): Rename, Hide, Open in new tab,
Details, Disk map (DM:53-104). The Locker tile (HO:307-313) passes no `onLongClick`, although
`StorageTile` takes one (`ui/tabs/TabKit.kt:988`). It has only Hide in edit mode, and a Lock
button on its strip (LV:257). **Missing:** Details, Open in new tab and Lock, from a hold.
Rename doesn't apply. Whether Disk map belongs on a sealed volume is a **decide**, and the
answer goes in a comment either way. The hub entry "Drive cards with stats" already covers its
file count and size.

### F8. Move to Locker and Release can't be bar buttons (decide)
Still open. CHOOSABLE (SBC:38-54) has 15 ids. `tolocker` and `release` aren't among them, and
only the extract rows are left out with a written reason (SBC:35-36). **Recommendation:** add
both. Release only shows inside the Locker, where the bar's other buttons already change. See
rule R7.

### F9. The Locker can't be a tab, a bar item, a Tools entry or a shortcut (decide)
Unchanged, and deliberate today. There is no TabTarget, BarItem or SpecialPanes destination for
it, and SPG:1856-1857 says its files are reached from Home's card on purpose. The Locker behaves
like a drive, and drives aren't tabs, so this is consistent. Still open: whether a
Home-screen shortcut is wanted. One would open the password prompt.

### F10. The Share page's own steps are filed as "Everything else" (low)
Still open. NM:350 and `nearby/PushInbox.kt:536` log the share's steps (started, stopped,
paused) as `JobKind.OTHER`, which lists them under "Everything else" (NO:84, NO:111). Their
siblings, "Downloads by others" and "Files received", are under Network (NO:103). They are
silent, so the only visible effect is where they sit in Settings › Activity › Kinds of work and
in Activity's history. **Recommendation:** put them under Network, or write down why they are
Other.

### F11. "Release" is the Locker's only word without a sibling (low)
Still open (SA:455). The way in is "Move to Locker"; the way out is "Release". Every other way
out in the app is a verb and a place. **Recommendation:** "Move out of Locker", with the detail
"Back to where it came from". The Activity line "released" (BVM:595) follows.

### F12. Home's file sheet is a second menu, made by hand (new)
`HomeRowSheet` (HO:988-1040) lists its own rows: Open location, Open, Share, Bookmark, "Add to
home screen", plus Forget and Block where they apply. It doesn't read the registry, so none of
the newer rows reach it: no Move to Locker, no Add to gallery, no Details, no Copy as path. It
also names one action differently: the registry's "Shortcut" (SA:462) is "Add to home screen"
here (HO:1031). The KDoc gives reasons for Forget and Block and none for what is missing.
**Recommendation:** either build it from `selectionActions` with a placed / left-out table,
as VR does for the viewers, or keep it short and write down the left-out set with reasons, with
a test like `ViewerRowsTest` (rule R5). Both ways, the shortcut row gets one name.

### F13. The viewer's Add to gallery is offered for files already in the gallery (new)
VR:56 places `gallery` in This file ›, but `viewerRows` (VM:251) passes no gallery gate, only
`announceable` (VM:318). By the unknown-gate rule (SA:206-207) the row is then always there, and
a press on a file already in the gallery says "It's already in the gallery." The list asks the
media index first (BVM, `noteGalleryGate`). **Recommendation:** the viewer asks the index for its
one file when the ⋮ opens (one query, `media/MediaCatchUp.kt` `rowsFor`) and passes the result,
so the row shows only where it would do something, as in the list.

### F14. Hide from gallery apps can't be a bar button (decide)
Add to gallery is choosable (SBC:52), and its folder sibling, `nomedia`, isn't. Someone tidying
folders of screenshots or downloads would use it more than Add. **Recommendation:** add it as
"Hide from gallery apps". The bar shows Show when every selected folder already has a
`.nomedia`, as the menu row does (SA:226). See rule R7.

### F15. Hiding a big folder says nothing until it is done (low)
Hide and Show write the `.nomedia` and then ask the media index to look at the folder again
(BVM `setGalleryHidden` → `scanNow`, which waits up to 30 s). Only the closing toast says what
happened, with no Activity card while it runs. A copy of the same size gets a card.
**Recommendation:** a card under Background when the look-again takes longer than a moment, or
nothing if the phone test shows it is always quick. Decide after the phone test of L3712.

### F16. Remotes uses "Open location" for something else (new; was "known")
Still open. The hold popover on a connection says "Open location" (`remotes/RemoteRows.kt:222`).
The selection bar says "Open" (`remotes/RemoteRows.kt:287`). "Open location" is a shared label
with one meaning, "the item, selected, in the folder that holds it" (`ui/Labels.kt:12-16`, used
at HO:1023). Opening a connection is not that. **Recommendation:** "Open" in both places.

### F17. The side folds' comment lists Tools wrongly (low)
`browser/SideFolds.kt:44` says Tools holds "Apps, Shortcuts, Scripts, and Trawl". SP:73-80 puts
Remotes, Nearby, Portal, Apps, Shortcuts, Scripts, QR Scanner and QR maker there. It is a
comment, so the fix goes with F4's rename.

## Status of the items already folded into other entries

| Item | Status now | Where |
|---|---|---|
| Incoming options scattered, moved to Activity | **Done.** One section with a jump row back from the Share page. Only its name is left (F5). | SPG:1961-1971, `nearby/IncomingSettingsUi.kt:62` |
| Fingerprint missing from settings search | **Still open,** and Change password too (F1). | SI:585-596, LV:375, LV:389 |
| "Open" vs "Open location" on Remotes | **Still open,** and the label means something else (F16). | `remotes/RemoteRows.kt:222`, `:287` |
| Share › expanding in place in viewers | **Done.** This file › and Share › open beside the menu. | VM:136-138, VR:52 |
| The Locker's sharing rules, one `ShareRule` | **Still open.** No `ShareRule` exists. The Locker's rows (SA:488) leave out Share, so the Locker has no Share in any of the three menus, rather than Send and Fast share. It is consistent, but it is not the planned rule. | SA:484-488 |
| Recovery key (since `6761ab5`) | **Planned:** the Locker plan's L3. The vault can make and take one (`locker/LockerVault.kt:394-448`), but no screen calls it yet, while the wrong-password line already names it (LV:188). | `docs/design/specs/filet-locker-upgrades-plan.md:132-134`, `:204` |
| Received files missing from categories, 0 B in New files | Not checked again here. | plan §3a D |

## Rules a checker can enforce

- **R1. One name per page.** For every `PaneKind`, the label in `SpecialPanes.DESTINATIONS`
  matches `TabTarget.label`. This catches F4 and the next one like it. It fits `check-tabicons`
  or a new `check-panenames`.
- **R2. Every settings row is searchable, wherever it is drawn.** `check-settingsindex` reads
  SettingsPage.kt only. Rows drawn by composables it calls in other packages (`LockerSettings`,
  the incoming settings in `nearby/`) are held to the same rule by following the composables
  SettingsPage calls by name. This catches F1.
- **R3. "Filet" prefixes only outside the app.** A label starting "Filet " is allowed in
  `TabTarget.home`, shortcut labels, notification text and a sent link's subject. In a
  `SelectionAction`, `ShareTarget`, `Destination` or `BarItem` label it fails. This catches F6.
- **R4. Every exported setting has a way in.** Each key in ConfigKeys that travels with Export
  and isn't internal state has an SI entry, either the row itself or a jump to the page that sets
  it. This catches F2 and F3.
- **R5. A menu made by hand says what it leaves out.** Any menu that lists the registry's
  actions itself (`HomeRowSheet`, the Remotes popover) keeps a placed / left-out table with a
  reason for each, and a test fails when a registry id is in neither, as `ViewerRowsTest` does
  for the viewers. This catches F12.
- **R6. One action, one label.** A label for an action is the same on every surface. The
  checker fails a string literal equal to a `Labels` value used outside `ui/Labels.kt`, and fails
  known synonyms of registry labels ("Add to home screen" inside the app). This catches F12's
  label and F16.
- **R7. Every bar-button exclusion is written down.** `SelectionBarConfigTest` checks today that
  CHOOSABLE is a subset of what the registry makes (`SelectionBarConfigTest.kt:100`). It also
  checks that every registry id is either in CHOOSABLE or in a `NOT_ON_BAR` set with a reason, as
  VR's LEFT_OUT does. This catches F8 and F14.

## Proposed hub entries

Not written to the hub. Each one is a finding above, worded as an entry.

1. **Locker settings in search** (F1). Index "Unlock with fingerprint" and "Change password",
   and extend `check-settingsindex` to rows drawn outside SettingsPage.kt (R2). Small.
2. **Portal and Share page options in search** (F2, F3). Search entries that open the tab for
   Portal's link time, hosts and Scatter, and for the Share page's uploads, idle stop and grant
   lengths. Needs a "jump to a tab" kind of index entry. Includes R4. Medium.
3. **One name for the Share page** (F4, F17). "Share" in Tools, the side folds, the app-icon
   hold menu's detail and the Activity kind line. Fix the side folds' comment. Includes R1. Small.
4. **Incoming files section name** (F5). "Nearby" becomes "Incoming files"; regenerate SI.
   Small.
5. **"Portal" in Share ›** (F6). Drop the prefix in the menu row. Includes R3. Small.
6. **A hold menu for the Locker's card** (F7). Details, Open in new tab and Lock, from a hold on
   the tile. Decide Disk map. Small to medium.
7. **Locker rows as bar buttons** (F8, decide). Add Move to Locker and Release to CHOOSABLE,
   with R7's NOT_ON_BAR table for the rest. Small.
8. **A Locker shortcut** (F9, decide). Only if wanted: a Home-screen shortcut that opens the
   password prompt. Medium.
9. **Share page steps under Network** (F10, low). Small.
10. **Release renamed to Move out of Locker** (F11, low), with its Activity word. Small.
11. **Home's file sheet follows the registry** (F12). Either build it from the registry or write
    down its left-out rows with a test (R5); one name for Shortcut (R6). Medium.
12. **The viewer's Add to gallery asks first** (F13). Pass the one-file gallery gate into
    `viewerRows`. Small.
13. **Hide from gallery apps as a bar button** (F14, decide). Small, with item 7's R7 table.
14. **Gallery look-again on a card** (F15, low; after the gallery phone test, L3712). Small.
15. **Remotes: "Open"** (F16). One label for opening a connection, and R6 so a shared label
    keeps one meaning. Small.
16. **One ShareRule for the Locker** (already planned; status above). Send and Fast share inside
    the Locker in all three menus, from one rule rather than the IN_LOCKER list. Medium.

## Not checked here
- Strings inside the web pages served to other phones (`nearby/WebTheme.kt` and its pages),
  which only another device ever sees.
- Wording inside dialogues. Only labels at the surfaces above were compared.
- Received files in categories and New files (plan §3a D), left to its own entry.
