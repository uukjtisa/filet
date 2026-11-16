# Coherence audit: Locker, Portal, Share and incoming files

Read against `2b9c8c2` (2026-11-16). A draft for review. Nothing in the app has changed because of it yet.

This audit checks whether the newer features sit in the app the way their siblings do: the Locker, Filet Portal, the Share page (Nearby), files sent from another Filet, Fast share, and the Share › submenu. Every cell comes from grepping where a sibling feature is wired, then looking for this feature in the same place. That is the every-hook rule: if Copy is in the hold menu, the bar's More and the viewer ⋮, a new action must be in all three, or be left out of one for a written reason.

Legend: **✓** present · **✗** missing · **≠** present but inconsistent with its siblings · **—** doesn't apply, with the reason in the findings · **(known)** already planned elsewhere.

## Matrix 1: menus and ways in

| Feature | Hold menu | Bar More | Bar button | Viewer ⋮ | Home card | Tools / side folds | Bottom bar | Home-screen shortcut |
|---|---|---|---|---|---|---|---|---|
| Locker | ✓ Move to Locker, Release | ✓ | ✗ F8 | ✓ (sharing ≠, known) | ✓ Locker tile | ✗ F9 | ✗ F9 | ✗ F9 |
| Filet Portal | ✓ under Share › | ✓ under Share › | ✓ through Share | ≠ inline, known | — | ✓ "Portal" | ✓ | ✓ "Filet Portal" |
| Share page (Nearby) | ✓ Add to nearby share | ✓ | ✓ through Share | ≠ inline, known | — | ≠ "Nearby", F4 | ✓ "Share" | ✓ "Filet Share" |
| Incoming files | — | — | — | — | — | — | — | — |
| Fast share | ✓ under Share › | ✓ | ✓ through Share | ≠ inline, known | — | — | — | — |
| Share › submenu | ✓ SubMenu beside | ✓ dialog | ✓ "share" | ≠ inline, known | — | — | — | — |

## Matrix 2: settings, work and data

| Feature | Settings section | Search index | Activity cards | Notifications | Drive-card menu | Export keys | Wording |
|---|---|---|---|---|---|---|---|
| Locker | ✓ Storage › Locker | ≠ 2 of 4 rows, F1 | ✓ as Move | — | ≠ none, F7 | ✓ secrets stay out | ≠ "Release", F11 |
| Filet Portal | ✗ in its tab only, F2 | ✗ F2 | ✓ Upload, Received | ✓ through Activity | — | ✓ sends stay out | ≠ "Filet Portal" in menus, F6 |
| Share page (Nearby) | ✗ on the page only, F3 | ✗ F3 | ✓ Served; steps as Other, F10 | ≠ "Nearby sharing", F4 | — | ✓ codes and pins stay out | ≠ four names, F4 |
| Incoming files | ✓ Activity › "Nearby" | ✓ 7 rows | ✓ Received | ✓ "Incoming files" | — | ✓ | ≠ section name, F5 |
| Fast share | — | — | — | — | — | ✓ keys stay out | ✓ |

## Findings

Each one is either **known**, meaning a section of the current plan already covers it, or **new**, meaning it becomes a hub entry on approval.

### F1. Two of the Locker's four settings rows can't be searched (new; fingerprint known)
`settings/SettingsIndex.kt:555-565` indexes "Lock when you leave the Locker" and "Lock when Filet is put away". `locker/LockerViews.kt` `LockerSettings` draws two more, "Unlock with fingerprint" and "Change password", that search never finds. The fingerprint row is already in the plan. **Change password is new.** Both rows are drawn by a composable outside `SettingsPage.kt`, which is how they slipped past `check-settingsindex`. See checker rule R2.

### F2. Portal's options are only in the Portal tab (new)
`portal/Portal.kt:388-390` reads `portal.hosts`, `portal.keep` and `portal.scatter`. All three travel with Export (`data/ConfigKeys.kt:248-250`), but Settings has no section for them and search finds none. Its sibling, Incoming files, was moved into Settings with a jump row left on its page (`SettingsPage.kt:1906-1910`) so that one question has one place. **Recommendation:** index the three under a "Portal" entry that jumps to the tab, as the Share page's jump row does in the other direction. They don't need moving.

### F3. The Share page's own options can't be searched (new)
Allowing uploads (`nearby.uploads`), stopping when idle (`nearby.idle`), and how long a grant lasts (`nearby.grant.lifetime`, `nearby.grant.idle`; `nearby/NearbyManager.kt:733-734`, `nearby/AccessGrants.kt:172-173`) are set on the Share page and exported. Search finds none of them. **Recommendation:** the same as F2, index entries that jump to the page.

### F4. One page, four names (new)
| Where | Name |
|---|---|
| Tab, bottom bar, Home-screen shortcut (`browser/TabTargets.kt:70`) | "Share" / "Filet Share" |
| Tools and side folds (`browser/SpecialPanes.kt:73`) | "Nearby" |
| Notification channel (`nearby/NearbyService.kt:216`) | "Nearby sharing" |
| Hold menu detail (`browser/SelectionActions.kt`, Add to nearby share) | "On the Share page for phones nearby" |
| Activity kinds (`jobs/Notices.kt:80`) | "from your Nearby share" |

**Recommendation:** the page is **Share** everywhere it is named as a place: the side folds, Tools, and the "Share page" detail. "Nearby" stays as the *heading* inside Share › for the ways that reach phones nearby, which is what it means there. Rename the channel to "Sharing nearby" and the Activity line to "from your Share page", or leave them describing the activity rather than the page. The firm rule is only that the page has one name.

### F5. The incoming-files section is called "Nearby" (new)
`SettingsPage.kt:1913` titles the section "Nearby". Its own notification channel is "Incoming files" (`nearby/IncomingNotice.kt:61`), and the export comment calls it "Share › Incoming files" (`ConfigKeys.kt:242`). Push from another Filet also arrives over Portal (`JobKind.RECEIVED` is "from another Filet, nearby or by Portal", `jobs/Notices.kt:81`), so "Nearby" is too narrow. **Recommendation:** "Incoming files".

### F6. "Filet Portal" in the menus, "Portal" everywhere else in the app (new)
The menu row is "Filet Portal" (`SelectionActions.kt`, Share ›), while the tab, the bar and Tools say "Portal". Other tools follow a rule already: the "Filet" prefix appears only on the Home screen, where the label stands beside other apps' icons ("Filet Share", "Filet Photos", `TabTargets.home`). In a menu inside Filet the prefix adds nothing, and Fast share isn't "Filet Fast share". **Recommendation:** the menu row becomes "Portal", keeping its detail line "A link that works anywhere, for a while". Checker rule R3.

### F7. The Locker's card has no hold menu; every drive card has one (new; stats known)
Drive cards open `home/DriveMenu.kt`: Rename, Hide, Open in new tab, Details, Disk map, and more. The Locker tile (`home/HomeOverview.kt:306`, `locker/LockerViews.kt:307`) has only Hide in edit mode and a Lock strip button. The hub entry "Drive cards with stats" covers its file count and size. **Missing as well:** Details, Open in new tab and Lock now, all from a hold. Rename doesn't apply. Whether Disk map belongs on a sealed volume is a decision to make and write down either way.

### F8. Move to Locker and Release can't be bar buttons (new, decide)
`browser/SelectionBarConfig.kt` `CHOOSABLE` lists 17 ids; `tolocker` and `release` aren't among them, so they can't be bar buttons. Nothing in the file says that was deliberate. Somebody tidying private photos would want Move to Locker as a button, so **recommendation:** add both. Release only shows inside the Locker, where the bar's other buttons already change.

### F9. The Locker can't be reached as a tab, a bar item, a Tools entry or a shortcut (new, decide)
There is no `TabTarget`, `BarItem`, `SpecialPanes` destination or shortcut for the Locker. It is reached only from its Home card, and `SettingsPage.kt:1804` says so on purpose ("Its files are reached from Home's card and never from here"). The Locker behaves like a drive, and drives aren't tabs either, so this is consistent today. It still needs to be decided whether a home-screen shortcut is wanted, since one would open the password prompt.

### F10. Share steps are logged as "Everything else" (new, low)
`nearby/NearbyManager.kt:324` and `nearby/PushInbox.kt:420` log the share's own steps (started, stopped, paused) as `JobKind.OTHER`, which files them under "Everything else" in Settings › Activity › Kinds of work (`jobs/Notices.kt:108`). Their siblings, Served and Received, are under "Network". They are silent (`ends = false`), so the only visible effect is where they sit in that list and in Activity's history. **Recommendation:** a `JobKind` for them under Network, or say in a comment why they are Other.

### F11. "Release" is the Locker's only word without a sibling (new, low)
The way in is "Move to Locker", and the way out is "Release". Every other way out in the app is a plain verb and a place. **Recommendation:** "Move out of Locker", with the detail line "Back to where it came from".

### Known, and already in the plan (§3a)
- Incoming options were scattered, and are now gathered in Activity (done).
- Fingerprint is missing from search (F1 adds Change password to it).
- "Open" vs "Open location" on Remotes.
- Share › opens inline in viewers but is a submenu everywhere else. The menus mock, round 2, makes it a submenu in viewers too.
- The Locker's sharing rules need one `ShareRule` for all three menus: Send and Fast share only. The menus mock, round 2, draws this.
- Received files are missing from categories and show 0 B in New files (§3a D).

## Rules a checker can enforce

- **R1. One name per page.** For every `PaneKind`, the label in `SpecialPanes.DESTINATIONS` matches `TabTarget.label`. This catches F4 and the next one like it. It fits `check-tabicons` or a new `check-panenames`.
- **R2. Every settings row is searchable, wherever it is drawn.** `check-settingsindex` reads `SettingsPage.kt`. Rows drawn by composables it calls in other packages (`LockerSettings`, the incoming settings in `nearby/`) should be held to the same rule, by scanning the composables `SettingsPage` calls by name. This catches F1.
- **R3. "Filet" prefixes only on the Home screen.** A label starting "Filet " is allowed in `TabTarget.home`, shortcut labels and notification text that stands outside the app. In a `SelectionAction`, `Destination` or `BarItem` label it fails. This catches F6.
- **R4. Every exported setting has a way in.** Each key in `ConfigKeys` that travels with Export (and isn't an internal state key) has a `SettingsIndex` entry, either the row itself or a jump to the page that sets it. This catches F2 and F3.

## Not checked here
- Strings inside the web UI served to other phones (`nearby/WebTheme.kt` and its pages), which only another device ever sees.
- Wording inside dialogs. Only labels at the surfaces above were compared.
