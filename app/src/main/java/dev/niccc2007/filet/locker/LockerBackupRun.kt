package dev.niccc2007.filet.locker

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.locker.LockerVault.Backup
import dev.niccc2007.filet.pick.PickFilter
import dev.niccc2007.filet.pick.PickResult
import dev.niccc2007.filet.pick.PickSpec
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * What the Locker writes out and reads in: the recovery key as a text file, and the backup file.
 *
 * Every place is chosen with Filet's own picker, never the system's. Bug identified here: the
 * recovery key's Save as file went out to the system picker, which left Filet, which locked the
 * Locker, which took the dialogue holding the result away - so the picker's empty new file was
 * all that was ever made. Now the write is done by the pick's answer, which the view model holds,
 * with the key or the password inside it: it lands whatever the screens did meanwhile.
 *
 * The backup's writing and reading are Activity jobs, because a backup of a few gigabytes is long
 * work and the ledger is the one place long work is shown.
 */

/** A backup file picked to be opened, waiting for its password. The Locker's gate asks for it. */
internal object LockerBackupPick {
    val file = MutableStateFlow<VPath?>(null)
}

/** What a backup that did not finish says, by how it went. Null for [Backup.DONE]. */
internal fun backupProblem(result: Backup, export: Boolean): String? = when (result) {
    Backup.DONE -> null
    Backup.LOCKED -> "The Locker locked before the backup was written."
    Backup.BUSY -> "A copy into the Locker is still running."
    Backup.WRONG_PASSWORD -> "That is not the backup's password."
    Backup.NOT_A_BACKUP -> "That file is not a Locker backup, or it was cut short."
    // Said only where the set-aside question was not shown first; the dialogue then shows it.
    Backup.EXISTS -> "A Locker is already on this phone. Set it aside to open the backup."
    Backup.FAILED -> if (export) "The backup could not be written there." else "The backup could not be opened."
}

/**
 * The name a new backup of the Locker called [locker] is offered under: its name first, so two
 * Lockers' backups in one folder can't be mixed up ("Work 2026-11-28.filetlocker").
 */
internal fun backupFileName(locker: String, day: LocalDate): String = "${fileSafe(locker)} $day.${LockerBackup.EXT}"

/** The name the recovery key of the Locker called [locker] is offered under ("Work - recovery key.txt"). */
internal fun recoveryFileName(locker: String): String = "${fileSafe(locker)} - recovery key.txt"

/** [name] with what no file name may hold made a space, for a Locker name that goes into one. */
internal fun fileSafe(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().ifEmpty { LockerRoster.FIRST_NAME }

/**
 * Why [target] cannot take a file the Locker writes out, or null when it can. Inside the Locker
 * is refused: a recovery key or a backup sealed by the very password it stands in for is no way
 * back in at all.
 */
internal fun writeOutRefusal(target: VPath, blocked: String?): String? = when {
    LockerPaths.isPrivate(target) -> "Save it outside the Locker. Inside, it is sealed by the password it replaces."
    else -> blocked
}

private val BrowserViewModel.filetGraph get() = FiletApp.graphOf(appContext)

/** The recovery key of [vault], saved as a text file wherever Filet's save picker says. */
fun BrowserViewModel.saveRecoveryKeyFile(vault: LockerVault, code: String) {
    val lockerName = lockers.nameOf(vault.id)
    pick(
        PickSpec(
            title = "Save the recovery key",
            want = PickSpec.Want.SAVE,
            accept = PickFilter.Extensions(setOf("txt"), "a .txt file"),
            confirmLabel = "Save",
            name = recoveryFileName(lockerName),
            saveExtension = "txt",
            verb = "save",
            subject = "the recovery key",
        ),
    ) { r ->
        val target = (r as? PickResult.Picked)?.first
        if (target == null) {
            toast("Not saved. If the key is not written down, make a new one in Locker settings.")
            return@pick
        }
        writeOutRefusal(target, writeBlockReason(target.parent))?.let {
            toast(it)
            return@pick
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                // print this. no really, print it
                runCatching { filetGraph.vfs.openWrite(target).useWhole { it.write(recoveryFileText(code).toByteArray()) } }.isSuccess
            }
            if (ok) {
                filetGraph.wrote(listOf(target))
                refreshPanes()
                toast("Recovery key saved as ${target.name}.")
            } else {
                toast("The recovery key could not be saved there.")
            }
        }
    }
}

/**
 * The whole Locker, saved as a backup file wherever Filet's save picker says, opened later by
 * [password] on any phone. [password] is zeroed whichever way it ends.
 */
fun BrowserViewModel.saveLockerBackup(vault: LockerVault, password: CharArray) {
    val lockerName = lockers.nameOf(vault.id)
    pick(
        PickSpec(
            title = "Save the Locker backup",
            want = PickSpec.Want.SAVE,
            accept = PickFilter.Extensions(setOf(LockerBackup.EXT), "a Locker backup"),
            confirmLabel = "Save",
            name = backupFileName(lockerName, LocalDate.now()),
            saveExtension = LockerBackup.EXT,
            verb = "save",
            subject = "the Locker backup",
        ),
    ) { r ->
        val target = (r as? PickResult.Picked)?.first
        if (target == null) {
            password.fill(' ')
            return@pick
        }
        exportLockerBackup(vault, target, password)
    }
}

/**
 * Writes the whole Locker to [target] as an Activity job. Written beside it under a hidden name
 * first and moved into place only once whole, so a backup cut short never takes the name, and a
 * backup already there is kept until the new one has replaced it.
 */
fun BrowserViewModel.exportLockerBackup(vault: LockerVault, target: VPath, password: CharArray) {
    val folder = target.parent
    val refusal = if (folder == null) "There is nowhere to save this." else writeOutRefusal(target, writeBlockReason(folder))
    if (folder == null || refusal != null) {
        password.fill(' ')
        toast(refusal)
        return
    }
    val total = runCatching { vault.sealedCount() }.getOrNull()
    val id = ledger.start("Backing up the Locker", target.name, kind = JobKind.SAVE, totalItems = total)
    viewModelScope.launch {
        val vfs = filetGraph.vfs
        val part = folder.child(".filet-saving-" + target.name)
        val result = withContext(Dispatchers.IO) {
            try {
                vfs.openWrite(part).useWhole { out ->
                    // Its name sealed inside, so it comes back under it when added as a Locker.
                    vault.exportBackup(out, password, name = lockers.nameOf(vault.id)) { done, all ->
                        ledger.progress(id, if (all > 0) done.toFloat() / all else null, doneItems = done)
                    }
                }
            } catch (e: Exception) {
                Backup.FAILED
            } finally {
                password.fill(' ')
            }
        }
        val placed = result == Backup.DONE && withContext(Dispatchers.IO) { placeWhole(part, target) }
        val problem = if (result == Backup.DONE && !placed) backupProblem(Backup.FAILED, export = true) else backupProblem(result, export = true)
        if (problem == null) {
            ledger.finish(id)
            filetGraph.wrote(listOf(target))
            refreshPanes()
            toast("Locker backup saved as ${target.name}.")
        } else {
            // half a backup is worse than none
            withContext(Dispatchers.IO) { runCatching { vfs.delete(part) } }
            ledger.fail(id, problem)
            toast(problem)
        }
    }
}

/**
 * Moves the finished [part] to [target]'s name. A file already there is set aside first and
 * deleted only once the new one has its name, and put back if the rename fails.
 */
private suspend fun BrowserViewModel.placeWhole(part: VPath, target: VPath): Boolean {
    val vfs = filetGraph.vfs
    val folder = target.parent ?: return false
    val old = vfs.stat(target)
    val aside = folder.child(".filet-original-" + target.name)
    if (old != null && runCatching { vfs.rename(target, aside.name) }.isFailure) return false
    return if (runCatching { vfs.rename(part, target.name) }.isSuccess) {
        if (old != null) runCatching { vfs.delete(aside) }
        true
    } else {
        if (old != null) runCatching { vfs.rename(aside, target.name) }
        false
    }
}

/** Asks for a backup file with Filet's picker; the gate then asks for its password. */
fun BrowserViewModel.pickLockerBackup() {
    pick(
        PickSpec(
            title = "Choose a Locker backup",
            want = PickSpec.Want.FILE,
            accept = PickFilter.Extensions(setOf(LockerBackup.EXT), "a Locker backup"),
            verb = "open",
        ),
    ) { r -> (r as? PickResult.Picked)?.first?.let { LockerBackupPick.file.value = it } }
}

/** Said when a backup that is not on this phone is to be looked inside. */
internal const val LOOK_LOCAL_ONLY = "Only a backup on this phone can be opened. Copy it to the phone first."

/** What a look inside that did not open says, by how it went. Null when it opened. */
internal fun lookProblem(result: LockerLook.Result): String? = when (result) {
    LockerLook.Result.OPEN -> null
    LockerLook.Result.WRONG_PASSWORD -> backupProblem(Backup.WRONG_PASSWORD, export = false)
    LockerLook.Result.NOT_A_BACKUP -> backupProblem(Backup.NOT_A_BACKUP, export = false)
    LockerLook.Result.FAILED -> backupProblem(Backup.FAILED, export = false)
}

/**
 * Opens the backup at [path] read only with [password], as a Locker until it is closed: hub
 * 6a05f1fc116b8019. Only a backup on this phone ([LOOK_LOCAL_ONLY]). [done] hears how it went and
 * the id it opened as. [password] is zeroed whichever way it ends.
 */
fun BrowserViewModel.lookInsideBackup(lockers: Lockers, path: VPath, password: CharArray, done: (LockerLook.Result, String?) -> Unit) {
    val opener = LockerLook.opener(appContext, path, password)
    if (opener == null) {
        password.fill(' ')
        toast(LOOK_LOCAL_ONLY)
        done(LockerLook.Result.FAILED, null)
        return
    }
    viewModelScope.launch {
        val (r, id) = withContext(Dispatchers.IO) {
            try {
                lockers.openLook(path, opener)
            } catch (e: Exception) {
                LockerLook.Result.FAILED to null
            } finally {
                password.fill(' ')
            }
        }
        if (r == LockerLook.Result.OPEN) refreshPanes()
        done(r, id)
    }
}
