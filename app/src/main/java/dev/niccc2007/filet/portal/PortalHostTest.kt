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

        /** The hosts whose test failed within [FRESH_MS] of [now]: tried last by a new send. */
        fun tiredNow(tests: Map<PortalHost, HostTest>, now: Long): Set<PortalHost> =
            tests.filterValues { !it.ok && now - it.at in 0 until FRESH_MS }.keys

        private fun why(e: Throwable): String = when {
            e is TimedOut -> "No answer in ${LIMIT_MS / 1000} s"
            e is HttpStatusException -> "Answered ${e.code}"
            e is java.net.UnknownHostException -> "Can't be found from this network"
            e is java.net.SocketTimeoutException -> "Stopped answering"
            e is java.net.ConnectException -> "Refused the connection"
            e is javax.net.ssl.SSLException -> "Its secure connection failed"
            e.message?.endsWith(GAVE_NO_LINK) == true -> "Took it, but gave no link back"
            else -> "Failed: " + (e.message ?: e.javaClass.simpleName).take(60)
        }

        /** The end of the error [Portal]'s upload throws when a host's answer holds no link. */
        const val GAVE_NO_LINK = "gave no link"

        private fun seconds(ms: Long): String =
            if (ms < 10_000) "%.1f s".format(java.util.Locale.US, ms / 1000.0) else "${ms / 1000} s"
    }

    /** The test ran out of [LIMIT_MS]: kept apart from a cancel, which is not a verdict. */
    class TimedOut : java.io.IOException("no answer in time")
}
