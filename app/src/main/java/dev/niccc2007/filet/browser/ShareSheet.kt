package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import dev.niccc2007.filet.handlers.ShareTarget
import dev.niccc2007.filet.handlers.labelFor
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The share dialogue: every Share in the app that has no submenu beside it opens this one. The
 * selection bar's Share, the viewers' share buttons, the categories, New files, Home's recent
 * files and the APK inspector all come here through `BrowserViewModel.share`.
 *
 * It is the Share submenu in a card of its own ([MenuDialog]): the same ways, in the same order,
 * under the same headings, drawn with the same rows, because both are built from [ShareTarget].
 * There were two dialogues for this, the viewers' list of four with tiles and tags and the bar's
 * drawing of the submenu with a footer, and they disagreed about what each way was called.
 */
@Composable
internal fun ShareSheet(
    ask: BrowserViewModel.ShareAsk,
    onPick: (ShareTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    MenuDialog(FiletIcons.ShareNodes, "Share", sub = ask.title, onDismiss = onDismiss) {
        var heading: String? = null
        for (way in ask.targets) {
            if (way.section != heading) MenuHeading(way.section)
            heading = way.section
            MenuRow(
                icon = shareIcon(way),
                label = way.labelFor(ask.files, ask.items.size),
                under = way.detail,
                tint = Filet.colors.fg2,
                onClick = { onPick(way) },
            )
        }
    }
}

/** Each way's glyph, the one the file list's menus give it. */
internal fun shareIcon(way: ShareTarget) = when (way) {
    ShareTarget.PORTAL -> FiletIcons.Link
    ShareTarget.FAST -> FiletIcons.Scan
    ShareTarget.NETWORK -> FiletIcons.Wifi
    ShareTarget.APPS -> FiletIcons.Share
}
