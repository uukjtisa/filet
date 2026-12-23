package dev.niccc2007.filet.locker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * The Locker on disk, and whether it is open.
 *
 * ```
 * <app files>/locker/
 *   key        the file key, sealed once per way in: the password, the recovery key (see LockerKeyFile)
 *   key.bak    the same, kept so one damaged or missing file does not cost every sealed file
 *   bio        the file key, sealed under a fingerprint-held key, when that is on
 *   index      every name, folder and origin, sealed under the file key
 *   index.log  the changes since `index` was written, one sealed record each
 *   index.bak  the index as it was at the last unlock that read it whole
 *   files/     one sealed file per id, random names, nothing else
 * ```
 *
 * The folder is Filet's private storage, which no other app can read on a phone that is not
 * rooted. On one that is, anything with root can read it, and what it finds is the list above:
 * random names and sealed bytes. The password is the protection there, not the folder - which is
 * what the root warning at set-up says.
 *
 * Open means the file key is in memory. [lock] wipes it, drops the index, empties [scratch] - the
 * private folder anything opened from the Locker was read into - and cuts off every file still
 * being read out. A copy into or out of the Locker is let finish first ([hold]), so a lock never
 * leaves a file cut in half at either end; until it does, [pending] says so.
 *
 * Nothing here deletes a sealed file it cannot account for unless the index it holds is the
 * current one. See [health] and [sweep].
 *
 * ## The journal
 *
 * A change appends one sealed record to `index.log` and syncs it, instead of sealing and writing
 * the whole index; see [LockerIndex] for what that cost. The index itself is written again at
 * every unlock and lock, and when the journal passes [LOG_LIMIT]. Each snapshot carries a random
 * generation, and every record is sealed with that generation and its own number, so a record
 * cannot be dropped from the middle, moved, or replayed onto another snapshot without the read
 * stopping there. A record cut short by the phone dying is the last one, and is dropped: its file
 * was not finished either, because a move deletes its source only after the record is on disk.
 */
class LockerVault(
    private val dir: File,
    /** Where things opened from the Locker are read into; emptied at every lock. */
    val scratch: File,
    private val rounds: Int = LockerCrypto.ROUNDS,
    private val now: () -> Long = System::currentTimeMillis,
    /** This phone's secure chip, for a Locker tied to it; null where there is none to ask. */
    private val bind: LockerBind? = null,
    /** The clock that counts from the phone's start, which a Keep unlocked is timed on. */
    private val elapsed: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** Where an Everywhere hold keeps the key while Filet is closed; null keeps it in memory only. */
    private val holdSeal: HoldSeal? = null,
    /** How many times the phone has started, or -1 where it cannot say. A restart ends a hold. */
    private val boots: () -> Int = { -1 },
    /** Which Locker this is: its first segment in every path (`LockerPaths.rootOf`). */
    val id: String = LockerPaths.MAIN,
    /** A backup being looked inside: everything reads, nothing writes. */
    val readOnly: Boolean = false,
    /**
     * Where its sealed files are read from when not from its own folder: a backup being looked
     * inside ([LockerLook]), read where it is. Null for a Locker of this phone.
     */
    private val source: BlobSource? = null,
) {

    /** Where a Locker's sealed files are read from, other than its own folder. */
    interface BlobSource : java.io.Closeable {
        fun open(id: String): InputStream
        fun sealed(id: String): LockerCrypto.SealedSource

        /** The sealed size of [id], or -1 when there is no such file. */
        fun length(id: String): Long

        /** Every sealed file's id. */
        fun ids(): List<String>
    }

    private fun blobIds(): List<String> =
        source?.ids() ?: blobs.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.map { it.name }.orEmpty()

    private fun blobLength(id: String): Long = source?.length(id) ?: File(blobs, id).let { if (it.isFile) it.length() else -1L }

    /** Done with a backup being looked inside: its file is let go. */
    fun release() {
        runCatching { source?.close() }
    }
    private val keyFile = File(dir, "key")
    private val keyBak = File(dir, "key.bak")
    private val bioFile = File(dir, "bio")
    private val indexFile = File(dir, "index")
    private val indexBak = File(dir, "index.bak")
    private val indexLog = File(dir, "index.log")
    private val blobs = File(dir, "files")
    private val triesFile = File(dir, "tries")
    private val holdFile = File(dir, "hold")
    private val metaFile = File(dir, "meta")

    private val gate = Any()
    @Volatile private var key: ByteArray? = null
    private var index: LockerIndex? = null

    /** The generation of the snapshot on disk, which every journal record is sealed with. */
    private var gen: ByteArray? = null

    /** The number the next journal record gets. */
    private var seq = 0

    private val _open = MutableStateFlow(false)

    /** Whether the Locker is open. Everything showing a Locker path redraws on this. */
    val open: StateFlow<Boolean> = _open.asStateFlow()

    /**
     * Which opening this is: a new word each time it opens, null while locked. A file handed to
     * another app through Android's file picker is named with it (`pick/DocId`), so what an app
     * was given ends when the Locker locks rather than coming back with the next unlock.
     */
    @Volatile
    var opening: String? = null
        private set

    private val _pending = MutableStateFlow(false)

    /** A lock was asked for while a copy into the Locker runs: it locks when the copy ends. */
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private var sends = 0
    private val _sending = MutableStateFlow(false)

    /**
     * Whether one of its files is being sent out right now (a Fast share or Nearby download, a
     * Portal upload): a lock asked for meanwhile waits for it, and says so as a send, not a copy.
     */
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /** Moves on every change to the index, for the card's count. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /**
     * Whether this phone has a secure chip a Locker can be tied to: set-up offers the tie only
     * then. Asked of the keystore once, off a throwaway key; a software-only keystore says no.
     */
    val canTie: Boolean by lazy { bind?.available() == true }

    private val _hold = MutableStateFlow<Hold?>(null)

    /** The Keep unlocked running now, or null. Any lock ends it. See [HoldRule] for what it holds off. */
    val hold: StateFlow<Hold?> = _hold.asStateFlow()

    /**
     * Keeps the open Locker open for [ms] in [mode]. False when it is not open, or [ms] is not a
     * time: a hold is never what opens it.
     */
    fun keepUnlocked(mode: HoldMode, ms: Long): Boolean {
        val held = synchronized(gate) {
            val k = key ?: return false
            if (ms <= 0L) return false
            val start = elapsed()
            val h = Hold(mode, start, start + ms)
            dropHoldFile()
            if (mode == HoldMode.EVERYWHERE) writeHoldFile(h, k)
            h
        }
        _hold.value = held
        return true
    }

    /** Ends a Keep unlocked early. The Locker stays open, under the usual rules again. */
    fun stopHold() {
        synchronized(gate) { dropHoldFile() }
        _hold.value = null
    }

    /**
     * After Filet was closed during an Everywhere hold: opens the Locker again with the key the
     * hold sealed, if the phone has not restarted and the time is not up. Anything else - a
     * restart, the time gone, a file that will not open - removes the hold for good. Called once,
     * as Filet starts.
     */
    fun resumeHold(): Boolean {
        val seal = holdSeal ?: return false
        // All of it under the gate, opening included (the gate is re-entrant): a Lock now that
        // lands between reading the file and opening must find either nothing open yet, and
        // remove the file, or the Locker open, and lock it. Never the file read and then gone
        // while the Locker opens from what was read.
        synchronized(gate) {
            if (!holdFile.isFile) return false
            val saved = runCatching { holdFile.readBytes() }.getOrNull()?.let(HoldFile::read)
            val keyBytes = saved?.takeIf { HoldFile.stillGood(it, elapsed(), boots(), wallBoot()) }
                ?.let { seal.open(it.sealed, it.header) }
            if (saved == null || keyBytes == null) {
                dropHoldFile()
                return false
            }
            try {
                val opened = unlockWith(keyBytes)
                if (opened) _hold.value = saved.hold else dropHoldFile()
                return opened
            } finally {
                keyBytes.fill(0)
            }
        }
    }

    /** When the phone started, by the wall clock: the stand-in for a start count it will not give. */
    private fun wallBoot(): Long = now() - elapsed()

    private fun writeHoldFile(h: Hold, fileKey: ByteArray) {
        val seal = holdSeal ?: return
        val header = HoldFile.header(h, boots(), wallBoot())
        val sealed = runCatching { seal.seal(fileKey, header) }.getOrNull() ?: return
        runCatching {
            dir.mkdirs()
            writeAtomically(holdFile, HoldFile.write(header, sealed))
        }
    }

    private fun dropHoldFile() {
        holdFile.delete()
        runCatching { holdSeal?.clear() }
    }

    // ── wrong tries ──
    //
    // Two lists, kept in one small plain file because a wait that Filet being closed could reset
    // would be no wait. They hold times only, no password and nothing about the files.

    private val _tries: MutableStateFlow<List<Long>>
    private val _triesBefore: MutableStateFlow<List<Long>>

    init {
        val (since, before) = readTries()
        _tries = MutableStateFlow(since)
        _triesBefore = MutableStateFlow(before)
    }

    /** When each wrong try since the last open was made, oldest first. The wait is worked from it. */
    val tries: StateFlow<List<Long>> = _tries.asStateFlow()

    /**
     * The wrong tries made before the Locker was last opened: what the Home's line reports
     * ("3 wrong tries since it was last opened"), until [dismissTries].
     */
    val triesBeforeOpen: StateFlow<List<Long>> = _triesBefore.asStateFlow()

    /** Milliseconds before another try is taken; 0 when one may be made now. See [LockerAttempts]. */
    fun waitLeftMs(at: Long = now()): Long {
        val t = _tries.value
        return LockerAttempts.left(t.size, t.lastOrNull() ?: 0L, at)
    }

    /** The Home's line about wrong tries is put away. */
    fun dismissTries() {
        _triesBefore.value = emptyList()
        writeTries()
    }

    private fun failedTry() {
        _tries.value = _tries.value + now()
        writeTries()
    }

    /** A good open: the tries before it become the Home's line, and the wait starts again from none. */
    private fun openedTries() {
        if (_tries.value.isEmpty()) return
        _triesBefore.value = (_triesBefore.value + _tries.value).takeLast(TRIES_KEPT)
        _tries.value = emptyList()
        writeTries()
    }

    private fun readTries(): Pair<List<Long>, List<Long>> {
        val lines = runCatching { triesFile.readLines() }.getOrNull() ?: return emptyList<Long>() to emptyList()
        fun parse(i: Int) = lines.getOrNull(i).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        return parse(0) to parse(1)
    }

    private fun writeTries() {
        runCatching {
            val text = _tries.value.joinToString(",") + "\n" + _triesBefore.value.joinToString(",") + "\n"
            dir.mkdirs()
            writeAtomically(triesFile, text.toByteArray())
        }
    }

    /** Copies into or out of the Locker that have not finished. They hold a lock off. */
    private var busy = 0
    private var lockWhenIdle = false

    /** Files being read out of the Locker. A lock cuts them; on their own they never hold it off. */
    private val readers = HashSet<Reader>()

    /** The same for files read at any offset ([openSealed]). */
    private val sealedReaders = HashSet<LockerCrypto.SealedReader>()

    /** Where things about to arrive came from, by their path in the Locker. See [expectOrigin]. */
    private val expected = ConcurrentHashMap<String, String>()

    /**
     * The index this open came from was not the current one - the copy, or one rebuilt from the
     * sealed files - so [sweep] keeps what it does not know of instead of deleting it.
     */
    private var adopt = false

    /** Called after every lock, for the caches that hold Locker content in memory. */
    var onLocked: () -> Unit = {}

    /** Why the last [unlock] that failed did. */
    enum class Failure {
        WRONG_PASSWORD,
        KEY_DAMAGED,

        /** Too many wrong tries: no try is taken until [waitLeftMs] runs out. */
        WAITING,

        /** The password slot is tied to a secure chip this phone does not have: another phone's. */
        TIED_ELSEWHERE,
    }

    @Volatile var failure: Failure? = null
        private set

    /** Said once after an unlock that had to mend something; see [takeNotice]. */
    @Volatile private var notice: String? = null

    /** What is on disk, read before the set-up form or the password is offered. */
    enum class Health {
        /** No Locker on this phone. */
        NONE,
        OK,

        /**
         * Sealed files with no key file to open them. Setting a new Locker up over them would
         * orphan them for good, so it is refused until they are erased by hand.
         */
        KEY_MISSING,
    }

    /**
     * What is on disk. A key file that has gone is put back from its copy first.
     *
     * Bug identified here: with the key file gone, [made] read false, the set-up form came up,
     * and the first unlock of the new Locker ran [sweep] - which deleted every sealed file of the
     * old one as unknown. A missing file cost everything, silently.
     */
    fun health(): Health = synchronized(gate) {
        if (!keyFile.isFile && keyBak.isFile) runCatching { writeAtomically(keyFile, keyBak.readBytes()) }
        when {
            keyFile.isFile -> Health.OK
            sealedCount() > 0 -> Health.KEY_MISSING
            else -> Health.NONE
        }
    }

    /** Whether a Locker has been set up on this phone. */
    val made: Boolean get() = health() == Health.OK

    /** Sealed files on disk, whether the index knows them or not. */
    fun sealedCount(): Int = blobIds().size

    /**
     * The sealed files' bytes on disk, what a locked Locker can say about its size without the
     * key. A little over the plain size (a header and a tag per chunk), which is honest enough
     * for a card; a copy still being written in (.part) is left out, like in [sealedCount].
     */
    fun sealedBytes(): Long = blobIds().sumOf { blobLength(it).coerceAtLeast(0L) }

    /**
     * Sets the Locker up with [password]. Refuses when one exists, and when sealed files of an
     * earlier one are still here: either way the new key would orphan them.
     */
    fun create(password: CharArray, tie: Boolean = false) = synchronized(gate) {
        check(!keyFile.isFile) { "a Locker already exists" }
        check(sealedCount() == 0) { "sealed files from an earlier Locker are still here" }
        check(!tie || bind != null) { "no secure chip to tie to" }
        blobs.mkdirs()
        // A fingerprint key sealed for an earlier Locker opens nothing here.
        bioFile.delete()
        if (tie) bind!!.create()
        val k = LockerCrypto.newKey()
        writeKey(password, k, tie, keep = emptyList())
        key = k
        index = LockerIndex()
        adopt = false
        writeSnapshot()
        _open.value = true
    }

    /** How a backup export or import went. */
    enum class Backup { DONE, LOCKED, BUSY, WRONG_PASSWORD, NOT_A_BACKUP, EXISTS, FAILED }

    /**
     * Writes the whole Locker to [out] as a backup file (see [LockerBackup]): opened by
     * [password] on any phone, never tied, and by the recovery key where the Locker has one.
     * Open only. A lock asked for meanwhile waits for it, as it does for a copy, and the list is
     * written fresh first so the backup holds everything added up to now.
     */
    fun exportBackup(
        out: java.io.OutputStream,
        password: CharArray,
        /** Its name, sealed into the backup's record: what it is called again when it is added back. */
        name: String? = null,
        onFile: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Backup {
        val held = hold() ?: return Backup.LOCKED
        try {
            val keyBytes: ByteArray
            val indexBytes: ByteArray
            val metaBytes: ByteArray
            val files: List<File>
            synchronized(gate) {
                val k = key ?: return Backup.LOCKED
                writeSnapshot()
                val salt = LockerCrypto.randomBytes(16)
                val r = rounds
                val wrap = LockerCrypto.derive(password, salt, r)
                val aad = LockerKeyFile.aadOf(LockerKeyFile.Kind.PASSWORD, false, r, salt)
                val slot = LockerKeyFile.Slot(LockerKeyFile.Kind.PASSWORD, false, r, salt, LockerCrypto.seal(wrap, k, aad))
                wrap.fill(0)
                // A recovery slot is never tied, so it opens the backup anywhere too.
                val recovery = runCatching { slots() }.getOrDefault(emptyList())
                    .filter { it.kind == LockerKeyFile.Kind.RECOVERY && !it.tied && !it.legacy }
                keyBytes = LockerKeyFile.encode(listOf(slot) + recovery)
                indexBytes = indexFile.readBytes()
                // Its record with its name, sealed under the same key as the list: the backup
                // shows a zip program nothing of either.
                val record = LockerMeta.decode(readMeta()).let { if (name != null) it.withName(name) else it }
                metaBytes = LockerCrypto.seal(k, record.encode().toByteArray(Charsets.UTF_8), META_AAD)
                files = blobs.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }.orEmpty().sortedBy { it.name }
            }
            LockerBackup.write(out, keyBytes, indexBytes, files, metaBytes) { onFile(it, files.size) }
            return Backup.DONE
        } catch (e: java.io.IOException) {
            return Backup.FAILED
        } finally {
            held.close()
        }
    }

    /**
     * Brings a backup file in as this phone's Locker, opened by [password] (the backup's), and
     * leaves it open. Where a Locker is already here it is refused ([Backup.EXISTS]) unless
     * [replace]: then the Locker here is set aside whole, in a folder beside it, never deleted -
     * its files may be newer than the backup's, and whoever finds its password again can still
     * open them. Unpacked beside the Locker's folder first and swapped in by a rename, so a
     * backup that is cut short or will not open leaves the Locker here as it was.
     */
    fun importBackup(
        input: java.io.InputStream,
        password: CharArray,
        replace: Boolean = false,
        /** Its record as the backup carried it (its name in it), once it is in: the defaults for an older backup. */
        onMeta: (LockerMeta) -> Unit = {},
        onFile: (Int) -> Unit = {},
    ): Backup {
        if (readOnly) return Backup.FAILED
        if (synchronized(gate) { keyFile.isFile || sealedCount() > 0 } && !replace) return Backup.EXISTS
        if (inUse) return Backup.BUSY
        // A Locker added from a backup has a folder that does not exist yet, nor its parent.
        dir.parentFile?.mkdirs()
        val stage = File(dir.parentFile, dir.name + ".importing")
        stage.deleteRecursively()
        try {
            // unpack the backup and hope nobody touched it
            val got = runCatching { LockerBackup.read(input, stage, onFile) }.getOrNull() ?: return Backup.NOT_A_BACKUP
            val slots = runCatching { LockerKeyFile.decode(got.key) }.getOrNull() ?: return Backup.NOT_A_BACKUP
            val k = slots.filter { it.kind == LockerKeyFile.Kind.PASSWORD && !it.tied }.firstNotNullOfOrNull { s ->
                val wrap = LockerCrypto.derive(password, s.salt, s.rounds)
                try {
                    LockerCrypto.open(wrap, s.sealed, s.aad())
                } finally {
                    wrap.fill(0)
                }
            } ?: return Backup.WRONG_PASSWORD
            try {
                if (LockerCrypto.open(k, got.index, INDEX2_AAD) == null) return Backup.NOT_A_BACKUP
                for (name in listOf("key", "key.bak")) File(stage, name).writeBytes(got.key)
                for (name in listOf("index", "index.bak")) File(stage, name).writeBytes(got.index)
                // Its record comes in without the Share-page entries, whose links were the other
                // phone's: its name, rules and view stay.
                val record = LockerMeta.decode(got.meta?.let { LockerCrypto.open(k, it, META_AAD) }?.toString(Charsets.UTF_8))
                File(stage, "meta").writeBytes(LockerCrypto.seal(k, record.forAdded().encode().toByteArray(Charsets.UTF_8), META_AAD))
                lock()
                synchronized(gate) {
                    if (busy > 0) return Backup.BUSY
                    if (dir.exists()) {
                        val here = keyFile.isFile || sealedCount() > 0
                        if (here && !replace) return Backup.EXISTS
                        if (here) {
                            val aside = File(dir.parentFile, dir.name + "-set-aside-" + now())
                            if (runCatching { moveOver(dir, aside) }.isFailure) return Backup.FAILED
                        } else {
                            // Nothing of a Locker here: only the wrong-try record, say.
                            dir.deleteRecursively()
                        }
                    }
                    if (runCatching { moveOver(stage, dir) }.isFailure) return Backup.FAILED
                    _tries.value = emptyList()
                    _triesBefore.value = emptyList()
                    _revision.value++
                }
                if (!openIndex(k, keyKnown = true)) return Backup.FAILED
                onMeta(record)
                return Backup.DONE
            } finally {
                k.fill(0)
            }
        } catch (e: java.io.IOException) {
            return Backup.FAILED
        } finally {
            stage.deleteRecursively()
        }
    }

    /**
     * Erases the Locker: the key, its copy, the index and every sealed file. Only ever called
     * after the word in [ERASE_WORD] has been typed; nothing calls it on its own.
     */
    fun erase() {
        lock()
        synchronized(gate) {
            // Its keys in the phone's secure chip go with it: a Locker made later under another id
            // makes its own, and one under this id (the first Locker set up again) a fresh one.
            runCatching { bind?.delete() }
            runCatching { holdSeal?.clear() }
            dir.deleteRecursively()
            _tries.value = emptyList()
            _triesBefore.value = emptyList()
            _revision.value++
        }
    }

    /** Opens with [password]. False when it is wrong; [failure] says why. */
    fun unlock(password: CharArray): Boolean {
        // Before the key is worked out: a try during the wait costs a guesser nothing to learn.
        if (waitLeftMs() > 0L) {
            failure = Failure.WAITING
            return false
        }
        val k = try {
            keyFrom(password)
        } catch (e: TiedElsewhere) {
            failure = Failure.TIED_ELSEWHERE
            return false
        } catch (e: IllegalArgumentException) {
            failure = Failure.KEY_DAMAGED
            return false
        } ?: run {
            failure = Failure.WRONG_PASSWORD
            failedTry()
            return false
        }
        return try {
            // The password is right, so a list that will not open is damaged, not a wrong guess.
            openIndex(k, keyKnown = true)
        } finally {
            k.fill(0)
        }
    }

    /**
     * Whether [password] is this Locker's, without opening it: Erase's check when it asks first.
     * A wrong one counts as a wrong try and the wait is honoured, exactly as [unlock] does, so a
     * second door that takes a password is not a way round the waits.
     */
    fun passwordRight(password: CharArray): Boolean {
        if (waitLeftMs() > 0L) {
            failure = Failure.WAITING
            return false
        }
        val k = try {
            keyFrom(password)
        } catch (e: TiedElsewhere) {
            failure = Failure.TIED_ELSEWHERE
            return false
        } catch (e: IllegalArgumentException) {
            failure = Failure.KEY_DAMAGED
            return false
        } ?: run {
            failure = Failure.WRONG_PASSWORD
            failedTry()
            return false
        }
        k.fill(0)
        return true
    }

    /**
     * Opens with the file key itself, as a fingerprint hands it back. False when it is not this
     * Locker's key - checked by opening the index, which only the right key can.
     */
    fun unlockWith(fileKey: ByteArray): Boolean = openIndex(fileKey, keyKnown = false)

    /**
     * Opens the index under [fileKey]: the file, else its copy, else - only when the key is known
     * to be right - a new one holding every sealed file under Recovered.
     *
     * Bug identified here: a damaged index read as "That is not the password", so a right password
     * looked wrong forever and nothing pointed at the real fault.
     */
    private fun openIndex(fileKey: ByteArray, keyKnown: Boolean): Boolean = synchronized(gate) {
        val current = sealedIndex(indexFile, fileKey)
        var fromCurrent = false
        val opened: LockerIndex = when {
            current != null -> {
                adopt = false
                fromCurrent = true
                current.second.also { replay(fileKey, current.first, it) }
            }
            else -> {
                val copy = sealedIndex(indexBak, fileKey)
                when {
                    copy != null -> {
                        adopt = true
                        notice = "The Locker's list was damaged and its copy was used. Files added since then are under Recovered."
                        // The journal still belongs to the copy when no snapshot was written
                        // after it, and then it brings the names back too.
                        copy.second.also { replay(fileKey, copy.first, it); dropMissing(it) }
                    }
                    keyKnown -> {
                        adopt = true
                        // Over an older index.damaged, if one was kept before.
                        if (indexFile.isFile) runCatching { moveOver(indexFile, File(dir, "index.damaged")) }
                        notice = "The Locker's list was damaged. Its files are under Recovered, without their names."
                        LockerIndex()
                    }
                    else -> return false
                }
            }
        }
        index = opened
        key = fileKey.copyOf()
        lockWhenIdle = false
        _pending.value = false
        failure = null
        opening = java.util.UUID.randomUUID().toString()
        _open.value = true
        openedTries()
        if (adopt) adoptUnknown()
        // Folded in now, so the journal starts empty and the copy below is the whole index.
        runCatching { writeSnapshot() }
        // The copy is the last index read whole.
        if (fromCurrent && !adopt) runCatching { writeAtomically(indexBak, indexFile.readBytes()) }
        true
    }

    /**
     * Applies the journal written after the snapshot of generation [snapshotGen] to [into], and
     * leaves [seq] after its last good record. A record that does not open stops the replay: the
     * last one is a write the phone did not finish; one before the last is damage, and then what
     * the index does not know is kept under Recovered rather than swept.
     */
    private fun replay(fileKey: ByteArray, snapshotGen: ByteArray?, into: LockerIndex) {
        gen = snapshotGen
        seq = 0
        val raw = runCatching { indexLog.readBytes() }.getOrNull() ?: return
        if (snapshotGen == null || raw.size < LOG_HEAD || !raw.copyOfRange(0, 4).contentEquals(LOG_MAGIC) ||
            !raw.copyOfRange(4, LOG_HEAD).contentEquals(snapshotGen)
        ) {
            // Another snapshot's journal: a snapshot was written and the journal not yet cleared.
            return
        }
        var at = LOG_HEAD
        var good = LOG_HEAD
        while (at < raw.size) {
            if (raw.size - at < 4) break
            val len = java.nio.ByteBuffer.wrap(raw, at, 4).int
            if (len <= 0 || len > raw.size - at - 4) break
            val plain = LockerCrypto.open(fileKey, raw.copyOfRange(at + 4, at + 4 + len), logAad(snapshotGen, seq))
            val ops = plain?.let { runCatching { LockerIndex.decodeOps(it) }.getOrNull() }
            if (ops == null) {
                if (at + 4 + len < raw.size) {
                    adopt = true
                    notice = "Part of the Locker's list was damaged. Files added after that are under Recovered."
                }
                break
            }
            ops.forEach { runCatching { into.apply(it) } }
            seq++
            at += 4 + len
            good = at
        }
        into.drain()
        if (good < raw.size) {
            runCatching { java.io.RandomAccessFile(indexLog, "rw").use { it.setLength(good.toLong()) } }
        }
    }

    /** What to say after an unlock that mended something, once; null when it mended nothing. */
    fun takeNotice(): String? = notice.also { notice = null }

    /**
     * Locks now, or as soon as the copy running in or out has finished. Any Keep unlocked ends at
     * once either way, its file included: a lock asked for from the notification with Filet not
     * running finds the Locker locked in memory, and the hold file left behind would open it
     * again on the next start.
     */
    fun lock() {
        val cut = synchronized(gate) {
            _hold.value = null
            dropHoldFile()
            if (key == null) return
            if (busy > 0) {
                lockWhenIdle = true
                _pending.value = true
                return
            }
            lockNow()
        }
        cut.forEach { it.cutNow() }
        onLocked()
    }

    /** Wipes the key and returns the readers to cut, which is done outside the gate. */
    private fun lockNow(): List<Reader> {
        // The journal folded into the index while the key is still here to seal it.
        if (seq > 0 || indexLog.isFile) runCatching { writeSnapshot() }
        key?.fill(0)
        key = null
        index = null
        gen = null
        seq = 0
        expected.clear()
        lockWhenIdle = false
        _pending.value = false
        _hold.value = null
        dropHoldFile()
        scratch.deleteRecursively()
        opening = null
        _open.value = false
        sealedReaders.toList().forEach { it.cut() }
        sealedReaders.clear()
        return readers.toList().also { readers.clear() }
    }

    /** Whether something is being copied in or out right now, which holds a lock off. */
    val inUse: Boolean get() = synchronized(gate) { busy > 0 }

    /**
     * Holds the Locker open for a copy into or out of it, from its first file to its last; close
     * it when the copy ends. Null when the Locker is locked.
     *
     * Decision: a whole batch, not a file at a time. Held per file, a lock asked for in the middle
     * of a folder landed between two files and the rest of the folder failed as locked; and a copy
     * out reads, and reads are otherwise cut by a lock.
     *
     * @param send it holds a send out of the Locker rather than a copy, which the lock's line names.
     */
    fun hold(send: Boolean = false): AutoCloseable? = synchronized(gate) {
        if (key == null) return null
        busy++
        if (send) {
            sends++
            _sending.value = true
        }
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        AutoCloseable {
            if (!once.compareAndSet(false, true)) return@AutoCloseable
            if (send) synchronized(gate) { sends--; _sending.value = sends > 0 }
            end()
        }
    }

    /**
     * Whether [password] is this open Locker's, changing nothing: the ask before a file leaves it.
     * A wrong one is not counted as a try, since the Locker is already open and nothing is learnt.
     * False while locked, and for a damaged key file or a slot tied to another phone.
     */
    fun confirm(password: CharArray): Boolean {
        val open = key ?: return false
        val k = runCatching { keyFrom(password) }.getOrNull() ?: return false
        return try { k.contentEquals(open) } finally { k.fill(0) }
    }

    /** Whether [fileKey], as a fingerprint hands it back, is this open Locker's key. */
    fun confirmWith(fileKey: ByteArray): Boolean = key?.contentEquals(fileKey) == true

    /**
     * The Locker's own small record, sealed under its key: its settings and its files on the Share
     * page. Null while locked, when none was written, or when it does not open.
     */
    fun readMeta(): String? = synchronized(gate) {
        val k = key ?: return null
        val sealed = runCatching { metaFile.readBytes() }.getOrNull() ?: return null
        LockerCrypto.open(k, sealed, META_AAD)?.toString(Charsets.UTF_8)
    }

    /**
     * This Locker's record, read as it opens and written through as it changes ([LockerMetaStore]).
     * The vault's own, so each Locker brings its settings with it and nothing has to wire it up.
     */
    val record: LockerMetaStore by lazy {
        LockerMetaStore(this, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
    }

    /** Seals [text] as the Locker's record, in place of the last; written beside and swapped in. */
    fun writeMeta(text: String) = synchronized(gate) {
        val k = key ?: throw Locked()
        writeAtomically(metaFile, LockerCrypto.seal(k, text.toByteArray(Charsets.UTF_8), META_AAD))
    }

    /**
     * True when [old] is right; the files are untouched, only the password's slot is written again.
     * It stays tied if it was, and every other way in is kept.
     */
    fun changePassword(old: CharArray, new: CharArray): Boolean {
        // wrong old password. nice try
        val k = runCatching { keyFrom(old) }.getOrNull() ?: return false
        try {
            synchronized(gate) {
                val slots = slots()
                writeKey(new, k, tie = slots.any { it.kind == LockerKeyFile.Kind.PASSWORD && it.tied }, keep = slots)
            }
        } finally {
            k.fill(0)
        }
        return true
    }

    // ── the recovery key ──

    /** Whether a recovery key can open this Locker. */
    fun hasRecovery(): Boolean = runCatching { slots().any { it.kind == LockerKeyFile.Kind.RECOVERY } }.getOrDefault(false)

    /**
     * A new recovery key, replacing any earlier one, which stops opening the Locker. Returned once
     * and kept nowhere: only its seal of the file key is written. Needs the Locker open.
     */
    fun makeRecovery(): String = synchronized(gate) {
        val k = key ?: throw Locked()
        val code = LockerRecovery.newCode()
        val salt = LockerCrypto.randomBytes(16)
        val wrap = LockerRecovery.keyOf(LockerRecovery.normalize(code)!!, salt)
        val aad = LockerKeyFile.aadOf(LockerKeyFile.Kind.RECOVERY, false, 0, salt)
        val slot = LockerKeyFile.Slot(LockerKeyFile.Kind.RECOVERY, tied = false, rounds = 0, salt = salt, sealed = LockerCrypto.seal(wrap, k, aad))
        wrap.fill(0)
        writeSlots(slots().filter { it.kind != LockerKeyFile.Kind.RECOVERY } + slot)
        code
    }

    /** Stops the recovery key opening the Locker. */
    fun removeRecovery() = synchronized(gate) {
        val left = slots().filter { it.kind != LockerKeyFile.Kind.RECOVERY }
        if (left.isNotEmpty()) writeSlots(left)
    }

    /** Opens with the recovery key [typed]. False when it is not this Locker's. */
    fun unlockWithRecovery(typed: String): Boolean {
        if (waitLeftMs() > 0L) {
            failure = Failure.WAITING
            return false
        }
        val k = recoveryKey(typed) ?: run {
            failure = Failure.WRONG_PASSWORD
            failedTry()
            return false
        }
        return try {
            openIndex(k, keyKnown = true)
        } finally {
            k.fill(0)
        }
    }

    /**
     * Opens with the recovery key and sets [password] in place of the old one, tied to this phone
     * when [tie]. What a forgotten password, or a Locker carried from another phone, comes to.
     */
    fun resetPassword(typed: String, password: CharArray, tie: Boolean = false): Boolean {
        val k = recoveryKey(typed) ?: return false
        try {
            synchronized(gate) {
                if (tie) bind!!.create()
                writeKey(password, k, tie, keep = slots())
            }
            return openIndex(k, keyKnown = true)
        } finally {
            k.fill(0)
        }
    }

    private fun recoveryKey(typed: String): ByteArray? {
        val code = LockerRecovery.normalize(typed) ?: return null
        for (slot in runCatching { slots() }.getOrDefault(emptyList())) {
            if (slot.kind != LockerKeyFile.Kind.RECOVERY) continue
            val wrap = LockerRecovery.keyOf(code, slot.salt)
            try {
                LockerCrypto.open(wrap, slot.sealed, slot.aad())?.let { return it }
            } finally {
                wrap.fill(0)
            }
        }
        return null
    }

    /** Whether the password is tied to this phone's secure chip. */
    fun tied(): Boolean = runCatching { slots().any { it.kind == LockerKeyFile.Kind.PASSWORD && it.tied } }.getOrDefault(false)

    /** A copy of the file key while open, for sealing under a fingerprint. Null when locked. */
    fun fileKey(): ByteArray? = key?.copyOf()

    fun saveBio(sealed: ByteArray) = writeAtomically(bioFile, sealed)

    fun bio(): ByteArray? = bioFile.takeIf { it.isFile }?.readBytes()

    fun clearBio() {
        bioFile.delete()
    }

    /** Reads the index while open. Throws [Locked] when it is not. */
    fun <T> read(block: (LockerIndex) -> T): T = synchronized(gate) { block(index ?: throw Locked()) }

    /** Changes the index while open and writes it, sealed, before returning. */
    fun <T> change(block: (LockerIndex) -> T): T = synchronized(gate) {
        val i = index ?: throw Locked()
        val out = try {
            block(i)
        } catch (e: Throwable) {
            // What the block did before it failed is in memory, so it goes to disk as well.
            runCatching { commit() }
            throw e
        }
        commit()
        out
    }

    /** The plain bytes of blob [id], from [offset]. Cut off by the next [lock]. */
    fun openBlob(id: String, offset: Long = 0): InputStream {
        val k = key ?: throw Locked()
        val raw = source?.open(id) ?: FileInputStream(File(blobs, id))
        val plain = try {
            if (offset == 0L) LockerCrypto.decrypting(k, raw, id) else LockerCrypto.decryptingAt(k, raw, offset, id)
        } catch (e: Throwable) {
            raw.close()
            throw e
        }
        val r = Reader(plain, raw)
        val kept = synchronized(gate) { if (key != null) readers.add(r) else false }
        if (!kept) {
            r.close()
            throw Locked()
        }
        return r
    }

    /**
     * Blob [id] for reads at any offset, as Android's media and PDF readers make them. Cut off by
     * the next [lock] like any other read, its kept chunks forgotten.
     */
    fun openSealed(id: String): LockerCrypto.SealedReader {
        val k = key ?: throw Locked()
        val channel = source?.sealed(id) ?: LockerCrypto.ChannelSource(java.io.RandomAccessFile(File(blobs, id), "r").channel)
        val r = try {
            LockerCrypto.SealedReader(k, channel, id, onClose = { synchronized(gate) { sealedReaders.remove(it) } })
        } catch (e: Throwable) {
            channel.close()
            throw e
        }
        val kept = synchronized(gate) { if (key != null) sealedReaders.add(r) else false }
        if (!kept) {
            r.cut()
            throw Locked()
        }
        return r
    }

    /**
     * A new sealed blob. [done] hears its id and plain size once the stream is closed, and only
     * then: a stream abandoned half way leaves a `.part` that the next open sweeps away.
     */
    fun newBlob(done: (id: String, size: Long) -> Unit): OutputStream {
        val k = key ?: throw Locked()
        blobs.mkdirs()
        val id = LockerCrypto.randomBytes(16).joinToString("") { "%02x".format(it) }
        val part = File(blobs, "$id.part")
        val sealing = LockerCrypto.encrypting(k, FileOutputStream(part), id = id)
        var size = 0L
        val counting = object : FilterOutputStream(sealing) {
            override fun write(b: Int) { sealing.write(b); size++ }
            override fun write(b: ByteArray, off: Int, len: Int) { sealing.write(b, off, len); size += len }
            override fun close() {
                sealing.close()
                if (!part.renameTo(File(blobs, id))) {
                    part.delete()
                    throw java.io.IOException("could not keep the file in the Locker")
                }
                done(id, size)
            }
        }
        return held(counting)
    }

    fun deleteBlobs(ids: Collection<String>) {
        for (id in ids) File(blobs, id).delete()
    }

    /** The plain size of blob [id] as it is on disk, without opening it. */
    fun blobSize(id: String): Long = LockerCrypto.plainSize(blobLength(id).coerceAtLeast(0L))

    /** [origin] is about to arrive at [lockerPath]: it is noted on the entry when it does. */
    fun expectOrigin(lockerPath: String, origin: String) {
        expected[LockerIndex.norm(lockerPath)] = origin
    }

    /** The origin noted for [lockerPath], taken so it is used once. */
    fun takeOrigin(lockerPath: String): String? = expected.remove(LockerIndex.norm(lockerPath))

    /** Bytes free where the Locker keeps its files. */
    fun free(): Long = dir.usableSpace

    fun total(): Long = dir.totalSpace

    /**
     * Clears blobs left half written by a copy that was cut off. Called at unlock. A sealed file
     * the index does not know is deleted only when the index is the current one - there it is a
     * file whose removal did not finish. Under an index from the copy it may be a file added since,
     * and it is kept under Recovered instead (see [openIndex]).
     */
    fun sweep() {
        // A backup being looked inside is never tidied: nothing of it is written.
        if (source != null) return
        blobs.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        if (synchronized(gate) { adopt }) return
        val known = runCatching { read { i -> i.files().map { it.blob }.toSet() } }.getOrNull() ?: return
        blobs.listFiles()?.filter { !it.name.endsWith(".part") && it.name !in known }?.forEach { it.delete() }
    }

    /** Every sealed file the index does not know, put under Recovered with a plain name. */
    private fun adoptUnknown() {
        if (source != null) return
        val i = index ?: return
        val known = i.files().map { it.blob }.toSet()
        val unknown = blobs.listFiles()?.filter { !it.name.endsWith(".part") && it.name !in known }.orEmpty()
        if (unknown.isEmpty()) return
        // A file of the owner's already called Recovered is left alone: the folder takes a number.
        val folder = generateSequence(1) { it + 1 }
            .map { if (it == 1) RECOVERED else "$RECOVERED $it" }
            .first { i.get(it)?.dir != false }
        if (i.get(folder) == null) i.put(LockerIndex.Entry(folder, dir = true, mtime = now(), added = now()))
        var n = 0
        for (f in unknown.sortedBy { it.lastModified() }) {
            // Never over a name already there: put replaces, and that would lose the entry.
            do n++ while (i.get(LockerIndex.childOf(folder, "Recovered file $n")) != null)
            i.put(
                LockerIndex.Entry(
                    LockerIndex.childOf(folder, "Recovered file $n"),
                    dir = false,
                    blob = f.name,
                    size = LockerCrypto.plainSize(f.length()),
                    mtime = f.lastModified(),
                    added = now(),
                ),
            )
        }
    }

    /** Entries of an older index whose sealed file has gone since: nothing would open. */
    private fun dropMissing(i: LockerIndex) {
        for (e in i.files()) if (blobLength(e.blob) < 0) i.remove(e.path)
    }

    /** The snapshot in [file] with its generation; null generation for one written before the journal. */
    private fun sealedIndex(file: File, fileKey: ByteArray): Pair<ByteArray?, LockerIndex>? {
        val sealed = runCatching { file.readBytes() }.getOrNull() ?: return null
        LockerCrypto.open(fileKey, sealed, INDEX2_AAD)?.let { plain ->
            if (plain.size < GEN) return null
            // decrypt the list of lists
            val index = runCatching { LockerIndex.decode(plain.copyOfRange(GEN, plain.size)) }.getOrNull() ?: return null
            return plain.copyOfRange(0, GEN) to index
        }
        val plain = LockerCrypto.open(fileKey, sealed, INDEX_AAD) ?: return null
        return runCatching { LockerIndex.decode(plain) }.getOrNull()?.let { null to it }
    }

    /**
     * The file key under [password], from the key file or its copy. Null when the password is
     * wrong; throws [IllegalArgumentException] when neither file can be read as a key at all.
     */
    /**
     * The file key under [password], from the key file or its copy. Null when the password is
     * wrong; throws [IllegalArgumentException] when neither file can be read as a key at all, and
     * [TiedElsewhere] when the password's slot needs a secure chip this phone does not have.
     */
    private fun keyFrom(password: CharArray): ByteArray? {
        var damaged = 0
        for (f in listOf(keyFile, keyBak)) {
            val raw = runCatching { f.readBytes() }.getOrNull() ?: continue
            val slots = runCatching { LockerKeyFile.decode(raw) }.getOrNull()
            if (slots == null) {
                damaged++
                continue
            }
            // The first readable file decides: the copy is the same key, so a wrong password
            // is wrong for both and is not stretched twice.
            for (slot in slots.filter { it.kind == LockerKeyFile.Kind.PASSWORD }) {
                val derived = LockerCrypto.derive(password, slot.salt, slot.rounds)
                val wrap = if (slot.tied) {
                    bind?.mix(derived).also { derived.fill(0) } ?: throw TiedElsewhere()
                } else {
                    derived
                }
                try {
                    LockerCrypto.open(wrap, slot.sealed, slot.aad())?.let { return it }
                } finally {
                    wrap.fill(0)
                }
            }
            return null
        }
        require(damaged == 0) { "the Locker's key file is damaged" }
        return null
    }

    /** The slots of the key file, else of its copy. */
    private fun slots(): List<LockerKeyFile.Slot> {
        for (f in listOf(keyFile, keyBak)) {
            val raw = runCatching { f.readBytes() }.getOrNull() ?: continue
            runCatching { LockerKeyFile.decode(raw) }.getOrNull()?.let { return it }
        }
        throw IllegalArgumentException("the Locker's key file is damaged")
    }

    /**
     * Writes [password]'s slot in place of the old password slot, keeping the other ways in from
     * [keep]. The first-format file is replaced by the slotted one here.
     */
    private fun writeKey(password: CharArray, fileKey: ByteArray, tie: Boolean, keep: List<LockerKeyFile.Slot>) {
        val salt = LockerCrypto.randomBytes(16)
        val r = rounds
        val derived = LockerCrypto.derive(password, salt, r)
        val wrap = if (tie) {
            bind?.mix(derived).also { derived.fill(0) } ?: throw TiedElsewhere()
        } else {
            derived
        }
        val aad = LockerKeyFile.aadOf(LockerKeyFile.Kind.PASSWORD, tie, r, salt)
        val slot = LockerKeyFile.Slot(LockerKeyFile.Kind.PASSWORD, tie, r, salt, LockerCrypto.seal(wrap, fileKey, aad))
        wrap.fill(0)
        writeSlots(listOf(slot) + keep.filter { it.kind != LockerKeyFile.Kind.PASSWORD })
    }

    private fun writeSlots(slots: List<LockerKeyFile.Slot>) {
        val bytes = LockerKeyFile.encode(slots)
        writeAtomically(keyFile, bytes)
        writeAtomically(keyBak, bytes)
    }

    /** The whole index sealed under a new generation, and the journal cleared. */
    private fun writeSnapshot() {
        val k = key ?: throw Locked()
        val i = index ?: throw Locked()
        i.drain()
        val g = LockerCrypto.randomBytes(GEN)
        writeAtomically(indexFile, LockerCrypto.seal(k, g + i.encode(), INDEX2_AAD))
        // After the snapshot, never before: a phone that dies between the two leaves a journal of
        // the old generation, which the next open sees is not this snapshot's and leaves alone.
        indexLog.delete()
        gen = g
        seq = 0
        _revision.value++
    }

    /** The changes made since the last call, onto the journal; synced before this returns. */
    private fun commit() {
        val i = index ?: throw Locked()
        val ops = i.drain()
        if (ops.isEmpty()) return
        val k = key ?: throw Locked()
        val g = gen
        if (g == null) {
            // A snapshot from before the journal has no generation to seal records with.
            writeSnapshot()
            return
        }
        val record = LockerCrypto.seal(k, LockerIndex.encodeOps(ops), logAad(g, seq))
        val head = if (seq == 0 || !indexLog.isFile) LOG_MAGIC + g else ByteArray(0)
        if (head.isNotEmpty()) indexLog.delete()
        FileOutputStream(indexLog, true).use { o ->
            o.write(head + java.nio.ByteBuffer.allocate(4).putInt(record.size).array() + record)
            o.fd.sync()
        }
        seq++
        _revision.value++
        if (indexLog.length() > LOG_LIMIT) writeSnapshot()
    }

    private fun logAad(g: ByteArray, n: Int): ByteArray = LOG_AAD + g + java.nio.ByteBuffer.allocate(4).putInt(n).array()

    /** Written beside and renamed, so a phone that dies mid-write keeps the old one whole. */
    private fun writeAtomically(target: File, bytes: ByteArray) {
        dir.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        FileOutputStream(part).use { it.write(bytes); it.fd.sync() }
        try {
            moveOver(part, target)
        } catch (e: java.io.IOException) {
            part.delete()
            throw java.io.IOException("could not write ${target.name}", e)
        }
    }

    /**
     * [from] renamed to [to], replacing what is there. Not File.renameTo: on Windows, where the unit
     * tests run, it refuses to replace an existing file, which rename(2) on the phone does; so every
     * second write of the key or the index failed there. java.nio.file is there from API 26, our minSdk.
     */
    private fun moveOver(from: File, to: File) {
        java.nio.file.Files.move(
            from.toPath(), to.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }

    private fun begin() = synchronized(gate) { busy++ }

    private fun end() {
        val cut = synchronized(gate) {
            busy--
            if (busy == 0 && lockWhenIdle) lockNow() else null
        } ?: return
        cut.forEach { it.cutNow() }
        onLocked()
    }

    /**
     * A file being read out of the Locker, which a lock cuts off.
     *
     * Bug identified here: every reader held the lock off exactly as a copy in did. A Locker track
     * playing in the background, or a player paused on a Locker video, kept the key in memory and
     * the Locker reading Open after Lock was pressed, for as long as it stayed open - and a stalled
     * connection could keep it open indefinitely. A read for viewing has nothing to lose by being
     * cut; a copy out holds the Locker for itself through [hold].
     */
    private inner class Reader(input: InputStream, private val raw: InputStream) : FilterInputStream(input) {
        @Volatile private var cut = false
        private var closed = false

        fun cutNow() {
            cut = true
            runCatching { raw.close() }
        }

        private fun live() {
            if (cut) throw Locked()
        }

        override fun read(): Int {
            live()
            return super.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            live()
            return super.read(b, off, len)
        }

        override fun skip(n: Long): Long {
            live()
            return super.skip(n)
        }

        override fun available(): Int {
            live()
            return super.available()
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                super.close()
            } finally {
                synchronized(gate) { readers.remove(this) }
            }
        }
    }

    private fun held(output: OutputStream): OutputStream {
        begin()
        return object : FilterOutputStream(output) {
            private var closed = false
            override fun write(b: Int) = output.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = output.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                try { output.close() } finally { end() }
            }
        }
    }

    /** The Locker is locked; open it first. */
    class Locked : java.io.IOException("the Locker is locked")

    /** The password's slot is tied to a secure chip that is not on this phone. */
    class TiedElsewhere : Exception("the Locker is tied to another phone")

    companion object {
        /** Typed to erase a Locker that cannot be opened. A word, so it cannot be tapped by accident. */
        const val ERASE_WORD = "erase"

        /** Wrong tries the Home's line remembers, newest kept. */
        const val TRIES_KEPT = 50

        /** Whether [typed] is the erase word, however it is cased or spaced. */
        fun eraseConfirmed(typed: String): Boolean = typed.trim().equals(ERASE_WORD, ignoreCase = true)

        /** Where files the index did not know are put back, by an unlock that mended the index. */
        const val RECOVERED = "/Recovered"

        /**
         * The phone's Locker. [scratch] is emptied here as well as at each lock: a process that
         * died while the Locker was open left whatever it had read out, and nothing in it is
         * wanted by the next one.
         */
        fun at(context: android.content.Context, id: String = LockerPaths.MAIN): LockerVault {
            // Its own folder of the private cache: FiletStore.dirFor, RemoteStaging and
            // RangedArchives read a file of this Locker out into it (FiletStore.lockerScratchFor), so
            // its lock empties all of it and nothing of another open Locker's.
            val scratch = dev.niccc2007.filet.data.FiletStore.lockerScratch(dev.niccc2007.filet.data.FiletStore.privateRoot(context), id)
            scratch.deleteRecursively()
            return LockerVault(
                dirOf(context.filesDir, id), scratch,
                bind = KeystoreBind(aliasFor(KeystoreBind.ALIAS, id)),
                holdSeal = KeystoreHoldSeal(aliasFor(KeystoreHoldSeal.ALIAS, id)),
                boots = {
                    android.provider.Settings.Global.getInt(
                        context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
                    )
                },
                id = id,
            )
        }

        /**
         * Where the Locker [id] keeps its files under [filesDir]: the first one where it always
         * was, every other in a folder of its own beside it.
         */
        fun dirOf(filesDir: File, id: String): File =
            if (id == LockerPaths.MAIN) File(filesDir, "locker") else File(File(filesDir, "lockers"), id)

        /**
         * A key name in the phone's secure chip for the Locker [id]. The first Locker keeps the
         * names it always had, so its fingerprint and its tie still open it after the update.
         */
        fun aliasFor(base: String, id: String): String = if (id == LockerPaths.MAIN) base else "$base.$id"

        /**
         * Whether this phone looks rooted, for the warning beside the password. A file check
         * rather than asking the superuser shell, because asking raises its prompt and this runs
         * whenever the set-up form is drawn. It can miss a well-hidden root; the warning is a
         * courtesy, not the protection.
         */
        fun rooted(): Boolean = ROOT_MARKS.any { runCatching { File(it).exists() }.getOrDefault(false) }

        private val ROOT_MARKS = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk", "/data/adb/magisk",
        )

        private val INDEX_AAD = "filet-locker-index".toByteArray()

        /** A snapshot with its generation in front, written since the journal. */
        private val INDEX2_AAD = "filet-locker-index-2".toByteArray()
        private val LOG_AAD = "filet-locker-log".toByteArray()

        /** The Locker's own record ([readMeta]). */
        private val META_AAD = "filet-locker-meta".toByteArray()
        private val LOG_MAGIC = "FLKL".toByteArray()
        private const val GEN = 16
        private const val LOG_HEAD = 4 + GEN

        /** Past this the journal is folded into a new snapshot. */
        const val LOG_LIMIT = 256 * 1024L
    }
}
