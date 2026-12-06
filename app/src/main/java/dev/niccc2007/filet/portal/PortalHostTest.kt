package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.transfer.HttpStatusException

/**
 * How a host did when it was last tested: a small `test.txt` uploaded to it through the same
 * upload a send's piece goes through ([Portal.test]).
 *
 * A test proves what a send needs from a host right now: it answers, it takes an upload, it hands
 * back a link, and it does so in a time worth waiting for. A host that fails one is tried last by
 * the sends that start in the next [FRESH_MS] ([tiredNow]), so a send moves past it from its first
 * piece instead of finding out on it.
 *
 * Judged by the whole time to the host's answer, never by a rate: [SIZE] bytes go into the phone's
 * own send buffer at once, so a rate over them measures the phone, not the host. A host that takes
 * bytes at a trickle (0x0.st at 3 to 4 kbit/s) runs out [LIMIT_MS] on them all the same.
 *
 * @param ms the whole upload, from connecting to the host's answer.
 * @param said the result in a few words, for the host's row.
 */
data class HostTest(val at: Long, val ok: Boolean, val ms: Long, val said: String) {

    /** A host that took the test file and did not give the same bytes back ([readBack]). */
    class GaveBack(why: String) : java.io.IOException(why)

    companion object {
        /** The name the host is given, and the file's size: small, and still a real upload. */
        const val NAME = "test.txt"
        const val SIZE = 64 * 1024

        /** How long a test counts for new sends. */
        const val FRESH_MS = 30 * 60_000L

        /** How long a test waits for the host's answer before it fails it. */
        const val LIMIT_MS = 60_000L

        /** Answered, but slower than this, for a file this small, fails it: a send would wait on it. */
        const val SLOW_MS = 20_000L

        /** What is in `test.txt`: says what it is, padded to [SIZE]. */
        val TEXT: ByteArray by lazy {
            val head = "Filet host test\nThis file checks that the host takes an upload. It holds nothing else.\n"
            val pad = "Filet host test, padding so the upload is a real one.\n"
            val b = StringBuilder(head)
            while (b.length < SIZE) b.append(pad)
            b.substring(0, SIZE).toByteArray()
        }

        /**
         * The verdict on one test that took [ms] and ended with [error], or with a link when
         * [error] is null. A null [error] past [LIMIT_MS] cannot happen (the test is cut there);
         * a [TimedOut] [error] is that cut.
         */
        fun of(at: Long, ms: Long, error: Throwable?): HostTest = when {
            error != null -> HostTest(at, false, ms, why(error))
            ms > SLOW_MS -> HostTest(at, false, ms, "Took $NAME, but only after ${seconds(ms)}")
            else -> HostTest(at, true, ms, "Took $NAME in ${seconds(ms)}")
        }

        /**
         * [tests] after a send that left the [benched] hosts for refusing it or cutting its
         * uploads: each gets a failed result at [now], so new sends try it last for [FRESH_MS],
         * as after a failed test, and the Hosts card says why and until when.
         *
         * Bug identified here: a send forgot a refusal when it ended, so the next send went to the
         * same host first. A host behind a firewall that bans an address for a burst of errors
         * (Litterbox's, 2026-12-03) took a few more refused uploads from every new send, and each
         * could start its ban over.
         */
        fun afterSend(tests: Map<PortalHost, HostTest>, benched: Map<PortalHost, String>, now: Long): Map<PortalHost, HostTest> =
            tests + benched.mapValues { (_, said) -> HostTest(now, false, 0, said) }

        /** The hosts whose test failed within [FRESH_MS] of [now]: tried last by a new send. */
        fun tiredNow(tests: Map<PortalHost, HostTest>, now: Long): Set<PortalHost> =
            tests.filterValues { !it.ok && it.fresh(now) }.keys

        /**
         * What a test says when the host took the file and did not keep it: an empty file, other
         * bytes, or nothing a moment later. A piece sent there is lost, not just slow.
         */
        val LOSES: Set<String> by lazy { setOf(GONE_AT_ONCE, OTHER_BACK, EMPTY_BACK) }

        /** The hosts whose test within [FRESH_MS] of [now] proved they lose what they take ([LOSES]). */
        fun losingNow(tests: Map<PortalHost, HostTest>, now: Long): Set<PortalHost> =
            tests.filterValues { !it.ok && it.fresh(now) && it.said in LOSES }.keys

        /**
         * The hosts a new send may use: [on] without the ones [losingNow]. Empty when every host
         * that is on lost its test file; the send then stops and says so ([NONE_KEEPS]).
         *
         * Bug identified here: a host that kept no bytes was only tried last, so a send that
         * filled the other hosts put pieces on it and they were lost. catbox.moe stored every
         * upload as an empty file on 2026-12-06 and answered each with a link; its test said so,
         * and a send would still have used it.
         */
        fun keepers(on: List<PortalHost>, tests: Map<PortalHost, HostTest>, now: Long): List<PortalHost> {
            val losing = losingNow(tests, now)
            return on.filterNot { it in losing }
        }

        const val NONE_KEEPS = "Every host that is on lost its test file in the last half hour. Test again, or turn another host on."

        /**
         * The line under a host on the Hosts card: the test going ([testingSince], wall clock), or
         * the last [test]'s result and how long ago, or, for a host that is [on] and failed, until
         * when sends try it last ([timeOf] writes a time as the phone does). Null with no test.
         */
        fun line(test: HostTest?, testingSince: Long?, on: Boolean, now: Long, timeOf: (Long) -> String): String? = when {
            testingSince != null -> "Uploading $NAME… ${((now - testingSince).coerceAtLeast(0)) / 1000} s"
            test == null -> null
            !test.ok && on && test.fresh(now) && test.said in LOSES -> "${test.said} · not used until ${timeOf(test.at + FRESH_MS)}"
            !test.ok && on && test.fresh(now) -> "${test.said} · tried last until ${timeOf(test.at + FRESH_MS)}"
            else -> "${test.said} · ${ago(now - test.at, test.at, timeOf)}"
        }

        /**
         * What Test all says when every host has answered: how many took the file, and which of
         * the hosts that are [on] sends now try last. A failed host that is off is only counted:
         * no send uses it.
         */
        fun summary(results: Map<PortalHost, HostTest>, on: Set<PortalHost>): String {
            val took = results.count { it.value.ok }
            val head = if (took == results.size) "All ${results.size} hosts took $NAME."
            else "$took of ${results.size} hosts took $NAME."
            val last = PortalHost.entries.filter { it in on && results[it]?.ok == false }.map { it.label }
            return when (last.size) {
                0 -> head
                1 -> "$head ${last[0]} is tried last for ${FRESH_MS / 60_000} minutes."
                else -> "$head ${last.dropLast(1).joinToString(", ")} and ${last.last()} are tried last for ${FRESH_MS / 60_000} minutes."
            }
        }

        private fun ago(ms: Long, at: Long, timeOf: (Long) -> String): String = when {
            ms < 60_000 -> "just now"
            ms < 60 * 60_000 -> "${ms / 60_000} min ago"
            else -> "at ${timeOf(at)}"
        }

        private fun why(e: Throwable): String = when {
            e is TimedOut -> "No answer in ${LIMIT_MS / 1000} s"
            e is HttpStatusException -> "Answered ${e.code}"
            PortalUpload.notFound(e) -> PortalUpload.UNFOUND
            e is GaveBack -> e.message.orEmpty()
            e is java.net.SocketTimeoutException -> "Stopped answering"
            e is java.net.ConnectException -> "Refused the connection"
            e is javax.net.ssl.SSLException -> "Its secure connection failed"
            e.message?.endsWith(GAVE_NO_LINK) == true -> "Took it, but gave no link back"
            else -> "Failed: " + (e.message ?: e.javaClass.simpleName).take(60)
        }

        /** The end of the error [Portal]'s upload throws when a host's answer holds no link. */
        const val GAVE_NO_LINK = "gave no link"

        /**
         * The test's second half: [link], the address the host gave, read back the way a piece is
         * read ([PortalHttp]) and compared with what went up. Null when it came back whole; else
         * why not, for [of].
         *
         * Bug identified here: a test passed on the link alone, so a host that keeps the upload and
         * then answers its address with a page passed too. temp.sh does that to a GET and
         * filebin.net to a first read, and tmpfiles did it to every saved link (2026-12-02); a
         * send put there would have been lost. A test now passes only on the same bytes back.
         */
        fun readBack(link: String): Exception? = try {
            backWas(PortalHttp.fetchBytes(link, SIZE.toLong() + 1))
        } catch (e: Exception) {
            e
        }

        /** What [got], the bytes read back (null: the host said it has no such file), says about the test. */
        fun backWas(got: ByteArray?): Exception? = when {
            got == null -> GaveBack(GONE_AT_ONCE)
            got.isEmpty() -> GaveBack(EMPTY_BACK)
            !got.contentEquals(TEXT) -> GaveBack(OTHER_BACK)
            else -> null
        }

        const val GONE_AT_ONCE = "Took it, but had lost it a moment later"
        const val EMPTY_BACK = "Took it, but gave back an empty file"
        const val OTHER_BACK = "Took it, but gave back something else"

        private fun seconds(ms: Long): String =
            if (ms < 10_000) "%.1f s".format(java.util.Locale.US, ms / 1000.0) else "${ms / 1000} s"
    }

    /** Whether this test still speaks for its host at [now]: within [FRESH_MS], never ahead of it. */
    fun fresh(now: Long): Boolean = now - at in 0 until FRESH_MS

    /** The test ran out of [LIMIT_MS]: kept apart from a cancel, which is not a verdict. */
    class TimedOut : java.io.IOException("no answer in time")
}
