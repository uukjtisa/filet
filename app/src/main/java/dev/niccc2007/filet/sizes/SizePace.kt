package dev.niccc2007.filet.sizes

/**
 * How fast the size engine may work right now: how many folders it reads at once, which classes
 * of work it takes, and how much of each second it may spend. Section 2.6 of the plan.
 *
 * A figure somebody is looking at ([SizeClass.EXPLICIT], [SizeClass.VISIBLE]) is urgent; the rest
 * is background, run by one reader at most and at a fraction of the time, and the first thing to
 * stop when the phone is warm, on battery saver or low.
 */
data class SizePace(
    /** Folders read at once for urgent work. Background work never takes more than one. */
    val workers: Int,
    val allowed: Set<SizeClass>,
    /** The share of time an urgent reader may spend reading, 0 to 1. */
    val urgentDuty: Float = 1f,
    /** The same for the background reader. */
    val backgroundDuty: Float = BACKGROUND_DUTY,
) {
    companion object {
        // use 20 percent. leave some phone for the user
        const val BACKGROUND_DUTY = 0.2f

        private val URGENT = setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE)
        private val ALL = SizeClass.entries.toSet()

        /** Nothing new starts; what is running finishes and its result is kept. */
        val HELD = SizePace(0, emptySet())

        fun of(c: Conditions): SizePace {
            // A list in motion, or a folder being listed for the screen, owns the storage: the
            // figures come from memory until it settles.
            if (c.scrolling || c.listing) return HELD
            // Nothing runs while Filet is off screen, except a measure started by hand.
            if (!c.started) return SizePace(1, setOf(SizeClass.EXPLICIT))
            // phone's hot. slow down
            return when (c.thermal) {
                Thermal.SEVERE, Thermal.CRITICAL, Thermal.EMERGENCY, Thermal.SHUTDOWN -> SizePace(1, setOf(SizeClass.EXPLICIT))
                Thermal.MODERATE -> SizePace(1, URGENT, urgentDuty = 0.25f)
                Thermal.NONE, Thermal.LIGHT, Thermal.UNKNOWN -> when {
                    c.powerSave || (c.battery in 0 until LOW_BATTERY && !c.charging) -> SizePace(1, URGENT)
                    else -> SizePace(2, ALL)
                }
            }
        }

        /** Under this percentage, and not charging, background work stops. */
        const val LOW_BATTERY = 20

        /** How long a reader rests after a read that took [tookMs], to keep to [duty]. */
        fun restMs(tookMs: Long, duty: Float): Long {
            if (duty >= 1f || tookMs <= 0) return 0
            val d = duty.coerceIn(0.01f, 1f)
            return (tookMs * (1f - d) / d).toLong()
        }
    }

    data class Conditions(
        val started: Boolean,
        val scrolling: Boolean = false,
        val listing: Boolean = false,
        val powerSave: Boolean = false,
        /** Percent, or -1 when unknown. */
        val battery: Int = -1,
        val charging: Boolean = false,
        val thermal: Thermal = Thermal.UNKNOWN,
    )
}

/** The phone's own thermal status, as `PowerManager` reports it (Android 10 and later). */
enum class Thermal { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN, UNKNOWN }

/** Why a folder is being read, in the order the engine serves them. Section 2.5 of the plan. */
enum class SizeClass {
    /** A measure started by hand. */
    EXPLICIT,

    /** Folder rows on screen. */
    VISIBLE,

    /** The rest of the open folder, and the siblings up its parent chain. */
    NEAR,

    /** Bookmarks, drive tops, recent folders. */
    PLACES,

    /** The rest of each local drive. */
    SWEEP,
    ;

    val urgent: Boolean get() = this == EXPLICIT || this == VISIBLE
}
