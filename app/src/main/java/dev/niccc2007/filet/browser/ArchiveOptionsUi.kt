package dev.niccc2007.filet.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgSlider
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.provider.ArchiveCapability
import dev.niccc2007.filet.vfs.provider.EncryptionMethod

/**
 * The per-format half of the compress dialog: strength, password, split.
 *
 * The tailoring is not cosmetic - the three formats that take a password are not the three that
 * take a strength, and none of them share a scale. So **every control here is drawn from
 * [ArchiveCapability] and nothing is drawn from a `when` over format ids.** That is rule R1: the
 * alternative is two answers to "can a 7z take a password", the dialog's and the writer's, and
 * the one that loses is the writer, which finds out after somebody has typed a password and
 * pressed Compress.
 *
 * `tools/check-archiveui.mjs` fails the build if a control in this file is rendered outside a
 * capability check.
 *
 * A refusal is SHOWN rather than the control being hidden. "7z supports AES-256, but this build
 * cannot write it" tells somebody to use zip; an absent field tells them nothing and reads as
 * an app that forgot.
 *
 * Drawn from the dialogue kit's form parts (FILET-STANDARD §2): [DlgSlider], [DlgField],
 * [DlgSegments] and [DlgChip].
 */
@Composable
fun ArchiveOptionsSection(
    capability: ArchiveCapability,
    strength: Int?,
    onStrength: (Int) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    encryption: EncryptionMethod?,
    onEncryption: (EncryptionMethod) -> Unit,
    split: SplitChoice,
    onSplit: (SplitChoice) -> Unit,
    splitProblem: String?,
) {
    val colors = Filet.colors

    // ── strength ──
    val scale = capability.strength
    if (scale != null) {
        val value = strength ?: scale.default
        // The words say where the thumb sits on this format's own scale; the number after them is
        // the exact level. Each alone said too little: see StrengthBand.
        DlgSlider(
            name = "Strength",
            words = StrengthBand.of(value, scale.min, scale.max).words,
            value = value.toString(),
            low = CompressForm.LOW_END,
            high = CompressForm.HIGH_END,
            at = value.toFloat(),
            range = scale.min.toFloat()..scale.max.toFloat(),
            steps = (scale.max - scale.min - 1).coerceAtLeast(0),
            onChange = { onStrength(scale.coerce(Math.round(it))) },
        )
    }

    // ── password ──
    if (capability.password.supported) {
        DlgField(
            label = "Password (optional)",
            value = password,
            onValue = onPassword,
            password = true,
            reveal = true,
            tight = password.isNotEmpty(),
        )
        if (password.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            val chosen = encryption ?: capability.password.default
            val methods = capability.password.methods
            DlgSegments(
                options = methods.map { CompressForm.cipherName(it) },
                selected = methods.indexOf(chosen).coerceAtLeast(0),
            ) { onEncryption(methods[it]) }
            if (chosen?.weak == true) {
                Text(
                    "Broken since 1994. Only worth choosing when something cannot read AES.",
                    fontSize = 10.5.sp,
                    color = colors.bad,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
            if (!capability.password.canEncryptNames) {
                // Said plainly, because somebody who sets a password reasonably assumes the
                // whole archive is hidden. A zip's central directory is never encrypted.
                DlgCaption("The file names stay readable: a zip never hides those.")
            }
            Spacer(Modifier.height(13.dp))
        }
    } else {
        DlgCaption(capability.password.refusal.orEmpty())
        Spacer(Modifier.height(10.dp))
    }

    // ── split ──
    Text("Split into parts", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(6.dp))
    if (capability.canSplit) {
        // FlowRow, not Row. Seven chips do not fit across a phone, and a plain Row does not
        // overflow - it squeezes, so the last chip rendered "4 GB" broken across three lines,
        // one character wide.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DlgChip("One file", split.bytes == null) { onSplit(SplitChoice()) }
            for ((label, size) in PartSizes.PRESETS) {
                DlgChip(label, !split.customOn && split.bytes == size, mono = true) { onSplit(SplitChoice(bytes = size)) }
            }
            // Any other size, typed. Zero while nothing usable is typed, which the format's own
            // rule refuses ("Type a part size."), so Compress stays off rather than quietly
            // making one file.
            DlgChip("Custom", split.customOn) {
                onSplit(split.copy(custom = true, bytes = PartSizes.bytesOf(split.text, split.unit) ?: 0L))
            }
        }
        if (split.customOn) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    DlgField(
                        label = "",
                        value = split.text,
                        onValue = { onSplit(split.copy(text = it, bytes = PartSizes.bytesOf(it, split.unit) ?: 0L)) },
                        numeric = true,
                        tight = true,
                    )
                }
                Spacer(Modifier.width(8.dp))
                val units = PartSizes.Unit.entries
                DlgSegments(
                    options = units.map { it.label },
                    selected = units.indexOf(split.unit),
                    modifier = Modifier.width(96.dp),
                ) { i ->
                    val unit = units[i]
                    onSplit(split.copy(unit = unit, bytes = PartSizes.bytesOf(split.text, unit) ?: 0L))
                }
            }
        }
        if (splitProblem != null) {
            Text(splitProblem, fontSize = 10.5.sp, color = colors.bad, modifier = Modifier.padding(top = 5.dp))
        }
    } else {
        DlgCaption(capability.splitRefusal.orEmpty())
    }
}
