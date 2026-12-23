package dev.niccc2007.filet.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSegments

/**
 * A size typed in for a setting whose chips end in Custom (FILET-STANDARD §7, "A Custom value").
 *
 * Pure, so what is accepted is tested off the device. A number in [unit], decimals allowed ("1.5"
 * GB), and nothing that is not a positive size Filet could reach: an empty field, zero, and
 * anything past [MAX] are refused rather than read as Never or as some other size.
 */
object CustomSize {
    const val MB = 1024L * 1024
    const val GB = 1024L * MB

    /** The largest size taken: no phone's storage is near it, so anything past it is a typing slip. */
    const val MAX = 64L * 1024 * GB

    /** [text] in megabytes or [gb], as bytes; null when it is not a size that can be used. */
    fun parse(text: String, gb: Boolean): Long? {
        val n = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (n.isNaN() || n <= 0.0) return null
        val bytes = n * (if (gb) GB else MB)
        if (bytes > MAX) return null
        // at least one byte. come on
        return bytes.toLong().coerceAtLeast(1L)
    }

    /**
     * A whole count typed in for a Custom chip that is not a size (the bin's days, its percent):
     * null for an empty field, zero, a fraction, or anything past [max].
     */
    fun parseWhole(text: String, max: Int): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..max }

    /** [bytes] as it is typed back into the field, in GB when [gb]: "1.5", "500". */
    fun number(bytes: Long, gb: Boolean): String {
        val n = bytes.toDouble() / (if (gb) GB else MB)
        return if (n == Math.floor(n)) n.toLong().toString() else String.format(java.util.Locale.US, "%.1f", n)
    }
}

/**
 * The box a Custom chip opens: a number and its unit. [start] fills it (a size already in force);
 * 0 or less starts it empty in GB.
 */
@Composable
fun CustomSizeDialog(title: String, start: Long, onDismiss: () -> Unit, onSet: (Long) -> Unit) {
    var gb by remember { mutableStateOf(start <= 0L || start >= CustomSize.GB) }
    var text by remember { mutableStateOf(if (start <= 0L) "" else CustomSize.number(start, start >= CustomSize.GB)) }
    val bytes = CustomSize.parse(text, gb)
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Storage, title, onClose = onDismiss)
        DlgBody {
            DlgField(
                label = "Size",
                value = text,
                onValue = { text = it },
                numeric = true,
                suffix = if (gb) "GB" else "MB",
                error = if (text.isNotBlank() && bytes == null) "Type a size above zero." else null,
            )
            DlgSegments(listOf("MB", "GB"), if (gb) 1 else 0) { gb = it == 1 }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Set", kind = BtnKind.PRIMARY, enabled = bytes != null) { bytes?.let(onSet) }
        }
    }
}

/**
 * The same Custom box for a count or a time rather than a size: one field in one [unit] ("days",
 * "%"), so there is no unit row. [start] fills it; 0 or less starts it empty.
 */
@Composable
fun CustomWholeDialog(title: String, label: String, unit: String, start: Int, max: Int, onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    var text by remember { mutableStateOf(if (start <= 0) "" else start.toString()) }
    val n = CustomSize.parseWhole(text, max)
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Tune, title, onClose = onDismiss)
        DlgBody {
            DlgField(
                label = label,
                value = text,
                onValue = { text = it },
                numeric = true,
                suffix = unit,
                error = if (text.isNotBlank() && n == null) "Type a whole number from 1 to $max." else null,
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Set", kind = BtnKind.PRIMARY, enabled = n != null) { n?.let(onSet) }
        }
    }
}
