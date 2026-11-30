package dev.niccc2007.filet.browser

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * The pane being worked in is the active pane: a press anywhere inside a pane makes it the
 * focused side BEFORE anything inside the pane hears the press.
 *
 * Every action that does not name a pane acts on the focused one (`BrowserViewModel.focusedPane`,
 * about a hundred and twenty callers: Home's cards, the remotes list, a category, a bookmark, the
 * bottom bar). So which pane is focused has to be settled by the time any of them runs.
 *
 * Bug identified here: the pane took focus through a `clickable` on its own background, which only
 * hears a tap that nothing inside the pane took. A row, a card or a button consumed the tap first,
 * the focus never moved, and the action ran in the other pane. With Downloads focused on the left
 * and Home on the right, a tap on a network drive on the right opened the drive on the left. The
 * file rows hid this, because each of their handlers moved the focus itself; Home, Remotes,
 * Bookmarks and every other page in a pane did not, and nothing forced them to.
 *
 * Decision: activate on the Initial pass of the press, the pass that reaches a parent before its
 * children, and never consume it. This is how a desktop treats a window or a two-pane file
 * manager treats a panel: the press activates, then the press acts. Activating on the tap's
 * release was rejected because a hold or a drag acts before any release arrives. A press that
 * becomes a scroll also activates; the pane being touched is the one being worked in.
 *
 * Input focus that arrives from the keyboard (Tab, the arrow keys, a d-pad) activates the pane it
 * lands in, for the same reason. Focus that arrives by itself (a field that asks for focus when
 * its page opens) does not, so a page appearing in the other pane cannot take the focus away.
 *
 * Not covered: TalkBack's double tap acts through the accessibility click, which sends no press.
 *
 * @param key restarts the press watcher when it changes: the side the pane is on.
 * @param fromKeys whether input is currently coming from keys, read when focus moves.
 */
internal fun Modifier.activatesPane(key: Any, fromKeys: () -> Boolean, activate: () -> Unit): Modifier =
    this
        .pointerInput(key) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                activate()
            }
        }
        .onFocusChanged { if (it.hasFocus && fromKeys()) activate() }
        .focusGroup()
