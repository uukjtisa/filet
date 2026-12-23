package dev.niccc2007.filet.sizes

/**
 * What a kept record is worth, held against the folder as it is now. Section 2.4 of the plan.
 *
 * A folder's modified time moves when an entry in it is added, removed or renamed, so an unchanged
 * time and inode mean its own listing is still right and one stat replaces a listing. The honest
 * limit is a file rewritten in place to a new size, which moves no folder's time; a record older
 * than [MAX_AGE_MS] is therefore listed again whatever its time says.
 */
object DirCheck {
    // two weeks old. count it again
    const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000

    enum class Verdict {
        /** Still right: marked checked, nothing read. */
        KEEP,

        /** Changed, or too old to trust: listed again. */
        RELIST,

        /** Not there any more. */
        GONE,
    }

    /** [stat] is the folder's time and inode now, or null when it is not there. */
    fun decide(record: SizeRecord, stat: Stat?, now: Long): Verdict {
        if (stat == null) return Verdict.GONE
        if (record.state != DirState.LISTED) return Verdict.RELIST
        if (now - record.listedAt > MAX_AGE_MS || record.listedAt > now) return Verdict.RELIST
        // A backend with no times (zero) cannot vouch for anything.
        if (stat.mtime == 0L || stat.mtime != record.facts.mtime) return Verdict.RELIST
        if (stat.inode != 0L && record.facts.inode != 0L && stat.inode != record.facts.inode) return Verdict.RELIST
        return Verdict.KEEP
    }

    data class Stat(val mtime: Long, val inode: Long)
}

/**
 * How often the folders under a figure on screen are checked for deletes by other apps, which
 * nothing reports: one stat per folder, so a small folder is checked every time it is shown and a
 * whole drive at most every [DRIVE_MS], sooner when the media store said something changed that
 * its own changes do not explain ([hint]).
 */
object Recheck {
    const val SMALL = 200L
    // drives change. phones change more
    const val DRIVE_MS = 30L * 60 * 1000
    const val HINTED_MS = 60L * 1000

    /** [folders] beneath, checked last at [checkedAt] (0 = never). */
    fun due(folders: Long, checkedAt: Long, now: Long, hint: Boolean): Boolean {
        if (checkedAt <= 0L || checkedAt > now) return true
        if (folders <= SMALL) return true
        val gap = now - checkedAt
        return gap >= DRIVE_MS || (hint && gap >= HINTED_MS)
    }
}
