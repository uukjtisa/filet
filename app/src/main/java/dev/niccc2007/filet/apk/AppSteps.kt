package dev.niccc2007.filet.apk

/**
 * The parts of an app job, in order, each with how it went and how long it took: what the app work
 * dialogue lists ([AppWorkDialog]). Pure, so the order things are ticked in is tested off a phone.
 */
object AppSteps {
    enum class At { WAIT, NOW, OK, BAD }

    /**
     * [since] is when it began and [took] how long it ran, both in ms; [why] is the reason a bad one
     * stopped. [note] is a line under the running step that says what it waits on ("Confirm on
     * Android's screen"); it goes when the step ends.
     */
    data class Step(val name: String, val at: At = At.WAIT, val since: Long = 0, val took: Long? = null, val why: String? = null, val note: String? = null)

    fun plan(names: List<String>): List<Step> = names.map { Step(it) }

    /** The steps still to come, changed: what has begun stays. Going back a version is known only once the app is read. */
    fun replan(steps: List<Step>, names: List<String>): List<Step> = steps.filter { it.at != At.WAIT } + plan(names)

    /**
     * On to [name]: the one running is done, and steps before [name] that never ran are dropped.
     * A step nobody planned (putting the old version back after a failure) goes after the last
     * that began.
     */
    fun on(steps: List<Step>, name: String, now: Long): List<Step> {
        // we're already here. relax
        if (steps.any { it.at == At.NOW && it.name == name }) return steps
        val begun = ended(steps, now).filter { it.at != At.WAIT }
        val waiting = steps.filter { it.at == At.WAIT }
        val at = waiting.indexOfFirst { it.name == name }
        return begun + Step(name, At.NOW, since = now) + if (at >= 0) waiting.drop(at + 1) else waiting
    }

    /** The running step is done. */
    fun ended(steps: List<Step>, now: Long): List<Step> =
        steps.map { if (it.at == At.NOW) it.copy(at = At.OK, took = now - it.since, note = null) else it }

    /** [note] under the running step, or none. */
    fun noted(steps: List<Step>, note: String?): List<Step> =
        steps.map { if (it.at == At.NOW) it.copy(note = note) else it }

    /**
     * A step that was already true before the job began ("Install unknown apps granted"), ticked
     * ahead of the steps still to come and after those that have begun, with no time.
     */
    fun did(steps: List<Step>, name: String): List<Step> =
        steps.filter { it.at != At.WAIT } + Step(name, At.OK) + steps.filter { it.at == At.WAIT }

    /**
     * Try again after Android's screen was backed out of: what went well before the failed step
     * stays ticked, and the failed step and everything after it is planned afresh. Keeping the
     * failed one beside its replacement would list "Install" twice, once crossed, and so would a
     * copy that succeeded before the install failed and is done again.
     */
    fun retry(steps: List<Step>, names: List<String>): List<Step> =
        steps.takeWhile { it.at == At.OK }.filter { it.name !in names } + plan(names)

    /**
     * The running step is where it stopped. One already marked keeps the mark and gets the reason:
     * the install that failed, with the old version put back after it. With nothing running, the
     * reason stands as a step of its own.
     */
    fun failed(steps: List<Step>, now: Long, why: String?): List<Step> {
        // find who ruined it
        val bad = steps.indexOfLast { it.at == At.BAD }
        if (bad >= 0) return ended(steps, now).mapIndexed { i, s -> if (i == bad) s.copy(why = why ?: s.why) else s }
        // green dot good. red dot bad
        if (steps.none { it.at == At.NOW }) return steps + Step(why.orEmpty(), At.BAD)
        return steps.map { if (it.at == At.NOW) it.copy(at = At.BAD, took = now - it.since, why = why, note = null) else it }
    }
}
