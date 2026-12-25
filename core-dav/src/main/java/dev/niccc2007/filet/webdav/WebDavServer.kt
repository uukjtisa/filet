package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.HttpDigest
import dev.niccc2007.filet.vfs.DrivePicture
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking

/** One computer that has this phone mounted. */
data class DavClient(
    val address: String,
    val agent: String,
    val since: Long,
    var lastSeen: Long,
    var reads: Int = 0,
    var writes: Int = 0,
)

/** One share, as the card draws it: what it is set to, and what it is doing. */
data class DavShareState(
    val share: DavShare,
    val running: Boolean = false,
    /**
     * The code it is answering on, or empty when it is not running.
     *
     * Not the same as `share.code`: that is the pinned one, which may be null, and a running share
     * always has a code whether it was pinned or minted.
     */
    val code: String = "",
    val writable: Boolean = false,
    val clients: List<DavClient> = emptyList(),
    val lastActivity: Long = 0,
) {
    val id: Long get() = share.id
}

/** What the hosting card draws itself from. */
data class DavState(
    /** The port every running share is served on. Zero when nothing is listening. */
    val port: Int = 0,
    /** The port that will be tried on the next start. */
    val preferredPort: Int = 0,
    val shares: List<DavShareState> = emptyList(),
    /** Shares whose pinned codes collide, so the card can say which rows are in conflict. */
    val clashes: Set<Long> = emptySet(),
) {
    /** True when anything at all is listening. */
    val running: Boolean get() = shares.any { it.running }

    val liveShares: List<DavShareState> get() = shares.filter { it.running }

    /**
     * Every desktop on every share.
     *
     * One address can be mounted on two shares and counts once: the question this answers is how
     * many machines are looking at this phone, not how many mounts exist.
     */
    val clients: List<DavClient> get() = liveShares.flatMap { it.clients }.distinctBy { it.address }
}

/** How much of the phone the computer can see. */
enum class DavScope(val label: String) {
    /** `Filet/Shared` only. The default, and the one worth defaulting to. */
    SHARED_FOLDER("Filet/Shared"),

    /** Everything Filet itself can reach. */
    WHOLE_PHONE("Whole phone"),
}

/**
 * Filet as a WebDAV server, so the phone appears in Windows Explorer.
 *
 * WebDAV rather than SMB, and that is not a preference. SMB listens on port 445, ports below
 * 1024 are privileged on Android, and nothing without root may bind one - so an SMB server in
 * this app is not a thing that can be written, at any level of effort. WebDAV is HTTP plus
 * about six verbs, runs on any port, and Explorer, Finder and every Linux file manager speak
 * it natively. Nothing is bought, nothing is hosted for anyone, and no account exists: the
 * phone is the server and the network is the only thing in between.
 *
 * Security, in the order it is enforced:
 *
 *  1. Nothing listens until the user presses the button, and it stops itself when idle.
 *  2. **The access code is in the path**, because Explorer's credential prompt is a poor place
 *     to put a per-session secret and refusing without one makes the drive un-mappable. Every
 *     request re-checks it in constant time; there is no cookie and no session to steal.
 *  3. **Read-only by default.** PUT, DELETE, MKCOL, MOVE and COPY answer 403 until writing is
 *     turned on for that session, and the switch does not persist.
 *  4. **Every path goes through [DavPath]**, which has tests, and nothing else builds one.
 *
 * Written on `ServerSocket` for the same reason the Nearby server is: the one component in
 * this app that listens should be small enough to read in an afternoon.
 */
class WebDavServer(
    private val vfs: Vfs,
    /** Where the share is rooted, resolved fresh per session from the chosen scope. */
    private val rootFor: (DavScope) -> VPath?,
    private val onEvent: (DavState) -> Unit,
    /**
     * What the index knows under a share's root, for the flat views.
     *
     * A lambda rather than the index itself, so this class keeps knowing only about the VFS
     * and the caller decides what the answer costs. It is given the root so that it looks there; what
     * it answers is still held to the root here ([DavViews.within]), whoever wrote it.
     */
    private val indexed: ((VPath) -> List<DavViews.Entry>)? = null,
    /**
     * Who this host is, for `GET /.well-known/filet`; see [FiletHello]. Read per request, so a
     * renamed device answers with its new name. Null leaves the path a 404.
     */
    private val identity: (() -> FiletHello.Identity)? = null,
    private val limits: Limits = Limits(),
    /**
     * A JPEG of the video at a path, about this many pixels on its long edge, or null when it has
     * none. Null when this host makes no pictures, and then none are offered. See [DrivePicture].
     */
    private val pictures: ((VPath, Int) -> ByteArray?)? = null,
    /** This device's own list of files, for the Filets that keep a copy of it. Null has none; see [Hive]. */
    private val hive: Hive.Source? = null,
) {
    /** How long a connection may be quiet, and how many there may be. Settable so a test needn't wait minutes. */
    class Limits(val requestMs: Int = SOCKET_TIMEOUT_MS, val idleMs: Int = KEEPALIVE_IDLE_MS, val connections: Int = MAX_CONNECTIONS)

    /**
     * One thread per live connection, created on demand and reaped when idle.
     *
     * This was `newFixedThreadPool(4)`, and it was the single worst bug in hosting - it looked
     * exactly like the network being slow and it was neither the network nor the protocol.
     *
     * Windows' redirector opens a **new connection per request** and leaves the old ones open.
     * Every connection holds its worker for the whole session, up to [SOCKET_TIMEOUT_MS]. Four
     * workers, minus one permanently consumed by the accept loop, left THREE. A single folder
     * listing in Explorer opens nine connections; the fourth onwards sat in the queue untouched
     * until an earlier connection hit its 30-second timeout and let go.
     *
     * Measured on the wire through a logging proxy: every reply arrived within milliseconds of a
     * previous connection closing, after waits of 29.81s, 29.96s and 29.82s. One `Get-ChildItem`
     * of a six-entry folder took 59,998ms - two full timeout rounds - while the same PROPFIND
     * took 34ms over curl. Nothing was slow. Everything was queued.
     *
     * Cached rather than a bigger fixed number, because the right count is "however many the
     * client opened" and that is a property of the client, not something to guess. Bounded all
     * the same: this listens on a LAN, and an unbounded pool turns a rude client into an
     * out-of-memory kill.
     */
    private val pool: java.util.concurrent.ThreadPoolExecutor = java.util.concurrent.ThreadPoolExecutor(
        0,
        limits.connections,
        60L,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.SynchronousQueue(),
    ).apply {
        // Every place taken. Most of them are connections a client keeps and may never use again:
        // Windows holds dozens through a long copy. The one quiet the longest gives its place up.
        //
        // Bug identified here: the new connection was refused instead, and Windows told the person
        // copying that the drive was unreachable. Refusing is left for when every place is busy: a
        // client that is told no retries, where one left waiting hangs.
        setRejectedExecutionHandler { task, pool ->
            val placed = !pool.isShutdown && freePlace() &&
                runCatching { pool.queue.offer(task, 2, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
            if (!placed) (task as? CloseableTask)?.closeQuietly()
        }
    }

    /** Connections between requests, and since when. One that is in here may be closed; see [freePlace]. */
    private val quiet = ConcurrentHashMap<Socket, Long>()

    /** Close the connection that has been quiet the longest. Taking it out of [quiet] is what decides it. */
    private fun freePlace(): Boolean {
        while (true) {
            val oldest = quiet.entries.minByOrNull { it.value }?.key ?: return false
            // too many idle connections. oldest one gets the boot
            if (quiet.remove(oldest) != null) { runCatching { oldest.close() }; return true }
        }
    }

    /** So the rejection handler can close the socket it was never going to serve. */
    private class CloseableTask(private val client: Socket, private val body: () -> Unit) : Runnable {
        override fun run() = body()
        fun closeQuietly() { runCatching { client.close() } }
    }
    private var socket: ServerSocket? = null
    private val generation = AtomicLong(0)
    @Volatile private var running = false

    /**
     * The shares that are listening right now, by share id.
     *
     * One socket carries all of them. [DavPath] has always resolved `/a/<code>/rest`, so the code
     * is the first thing every request names and is therefore the share selector - nothing had to
     * be invented to serve more than one. A socket per share would cost a port to open, an
     * announcement and a lifecycle each, and buy nothing the code was not already doing.
     */
    private val live = ConcurrentHashMap<Long, LiveShare>()

    /**
     * Keyed uploads being written right now, by key ([DavResume]). A client only tries again once
     * it has given up on its connection, but this side may not know yet: the old connection's
     * thread can still be appending to the part until its socket times out. Two writers on one
     * part make a file that is wrong without any error, so a new request for a key first cuts the
     * old one and waits for it to finish ([settle]).
     */
    private val uploads = ConcurrentHashMap<String, Upload>()

    private class Upload(val cut: () -> Unit) {
        val done = java.util.concurrent.CountDownLatch(1)
    }

    /**
     * Keeps the phone awake while files move, until what it hands back is closed. Set by the app
     * (its transfer keep-alive); null leaves the phone to sleep. Taken through [awake] only, which
     * also holds it across the gap between two files.
     */
    @Volatile var transferHold: (() -> AutoCloseable?)? = null

    private val awake = AwakeBetween({ transferHold?.invoke() })

    /** When each folder was last checked for stale parts, so a folder is listed once an hour. */
    private val swept = ConcurrentHashMap<String, Long>()

    private val locks = DavLocks()
    private val random = SecureRandom()

    /**
     * What this server's sign-in nonces are made under (`HttpDigest.nonce`). One per server
     * object, so a restart of the app makes old nonces stale and clients re-ask without a prompt.
     */
    private val digestSecret = ByteArray(32).also { random.nextBytes(it) }

    /**
     * The configured shares, running or not. Persisted.
     *
     * Assigning this keeps whatever is already live untouched: editing a share's label while a
     * desktop has it mounted must not drop the mount. A setting that only takes effect on the next
     * start says so in the card rather than being applied under a live client.
     */
    @Volatile var shares: List<DavShare> = listOf(DavShares.default())
        set(value) {
            field = value
            store?.shares = DavShares.encode(value)
            onEvent(state())
        }

    /**
     * Called after something mounted on this phone changed a file.
     *
     * No filesystem watcher is involved and none is wanted: this server PERFORMED the write, so
     * it knows precisely what changed and when, with no polling, no inotify registrations across
     * a whole volume, and no window in which a change is missed. A watcher would be strictly less
     * accurate and strictly more expensive for the one case that matters here.
     *
     * Fired for writes only. A desktop merely reading the share must not be able to make the
     * phone re-list folders.
     *
     * ## It carries the paths, and that is the second thing it is for
     *
     * Reported: files sent to the phone over a network drive were on the disk and missing
     * from the gallery and the music player. Nothing was wrong with the transfer. Android has
     * not background-scanned storage for years - a gallery reads MediaStore, and MediaStore
     * only learns about a file when something announces it. Filet's own copies have been
     * announced for a while; a write that arrived through THIS server never was, because
     * this module is pure JVM and cannot reach `MediaScannerConnection`.
     *
     * So the server reports what it touched and the app decides what to do about it. A
     * DELETE is reported too: scanning a path that has gone is what removes a stale thumbnail
     * from the gallery, and the scanner does both jobs from the same call.
     */
    var onRemoteWrite: ((List<VPath>) -> Unit)? = null

    /**
     * Told of each block of a file as it goes out (`true`) or comes in, with the file it is of, for a
     * host that shows its traffic. On the connection's own thread, so it has to be quick.
     */
    @Volatile
    var onBytes: ((path: VPath, bytes: Int, out: Boolean) -> Unit)? = null

    /** [sink], reporting what is written to it as part of [path] to [onBytes]. */
    private fun counted(sink: OutputStream, path: VPath): OutputStream {
        val tell = onBytes ?: return sink
        return object : java.io.FilterOutputStream(sink) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
                tell(path, len, false)
            }
        }
    }

    /**
     * Announces each running share on the local network, or null in a test.
     *
     * Set from the graph. Without it hosting still works and is simply silent, which is what it
     * was - the address had to be read off one phone and typed into another.
     *
     * The interface rather than a concrete beacon, because this server runs on a phone and on a
     * PC and those are the one place the two differ: `NsdManager` exists only on Android, and a
     * desktop JVM has no discovery API at all. Everything else about hosting is the same code.
     */
    var beacon: DavAnnouncer? = null

    /**
     * Where the shares and the port are remembered between launches, or null in a test.
     *
     * The endpoint a desktop mounts is `http://<ip>:<port>/a/<code>`, and a mapped network drive
     * stores that whole string. Holding any part of it only in memory meant the URL moved every
     * time the app started and the mapping on the PC silently stopped resolving.
     */
    var store: DavSettingsStore? = null
        set(value) {
            field = value
            value?.let {
                preferredPort = it.port
                // Reads the stored list, and folds a pre-list installation into it. Without the
                // migration an upgrade would forget a pinned code and a chosen folder - which is
                // the mapped-drive breakage this persistence was added to stop.
                field = it
                shares = DavShares.migrate(it.shares, it.code, it.root)
            }
        }

    /** The port to try first. Zero means let the system choose. */
    @Volatile var preferredPort: Int = DEFAULT_PORT
        set(value) {
            field = value
            store?.port = value
        }

    var port: Int = 0
        private set

    /** One share as it is actually listening: its settings, where it landed, and who is on it. */
    inner class LiveShare(
        /**
         * The settings this share is running on.
         *
         * A var, so a policy change reaches a running share instead of waiting for a restart -
         * but [top] and [code] below are captured at start and are NOT re-read from it. Those two
         * are the endpoint a desktop has mounted; moving them under a live mount leaves it holding
         * paths that no longer resolve. See `DavShares.needsRestart`.
         */
        @Volatile var share: DavShare,
        val top: DavTop,
        /** The code this share answers on, which may be pinned or freshly minted. */
        val code: String,
    ) {
        val id: Long get() = share.id
        val clients = ConcurrentHashMap<String, DavClient>()
        val lastActivity = AtomicLong(System.currentTimeMillis())

        /**
         * Whether the desktop may change files, for this session only.
         *
         * Deliberately not read back from storage - see `DavShares.decode`. Turning a phone into a
         * writable network drive is a decision for the session in front of you.
         */
        @Volatile var writable: Boolean = share.writable

        val views: Boolean get() = share.views
    }

    fun state(): DavState = DavState(
        port = port,
        preferredPort = preferredPort,
        shares = shares.map { s ->
            val l = live[s.id]
            DavShareState(
                share = s,
                running = l != null,
                code = l?.code.orEmpty(),
                writable = l?.writable ?: false,
                clients = l?.clients?.values?.sortedBy { it.since } ?: emptyList(),
                lastActivity = l?.lastActivity?.get() ?: 0L,
            )
        },
        clashes = DavShares.codeClashes(shares),
    )

    /**
     * Start one share, opening the socket if this is the first.
     *
     * The code is settled here rather than at bind time because a pinned code has to survive and a
     * fresh one has to not collide with a share already up.
     */
    fun start(id: Long): DavState {
        val share = shares.firstOrNull { it.id == id } ?: return state()
        if (live.containsKey(id)) return state()
        // The scope only where no folder was ever picked. One that can't be read shares nothing: falling back
        // to the scope would share the whole phone in its place.
        val roots = if (share.folders.isEmpty()) listOfNotNull(rootFor(share.scope))
            else share.folders.mapNotNull { runCatching { VPath.parse(it) }.getOrNull() }
        val top = DavTop.of(roots) ?: return state()
        if (!openSocket()) return state()

        // Short and unambiguous: it is typed into an address bar by hand, sometimes read off a
        // screen across a room. No vowels, so it cannot spell anything, and no characters that
        // look like each other in the fonts Explorer uses.
        val taken = live.values.map { it.code }.toSet()
        val wanted = share.code?.takeIf(AccessCode::acceptable)
        val code = when {
            // A pinned code that another running share already answers on cannot be honoured -
            // the first one would shadow this one and this share would be silently unreachable.
            wanted != null && wanted !in taken -> wanted
            else -> generateSequence { mint() }.first { it !in taken }
        }
        live[id] = LiveShare(share, top, code)
        announce(live.getValue(id))
        onEvent(state())
        return state()
    }

    /** Start every share that asked to come up on its own. */
    fun startAutoShares(): DavState {
        for (s in DavShares.autoStarting(shares)) start(s.id)
        return state()
    }

    /** Stop one share, closing the socket when it was the last. */
    fun stop(id: Long): DavState {
        val l = live.remove(id) ?: return state()
        runCatching { beacon?.stopAdvertising(l.id) }
        if (live.isEmpty()) closeSocket()
        onEvent(state())
        return state()
    }

    /** Stop everything. What the notification's Stop button and a teardown mean. */
    fun stop(): DavState {
        for (id in live.keys.toList()) {
            live.remove(id)
            runCatching { beacon?.stopAdvertising(id) }
        }
        closeSocket()
        onEvent(state())
        return state()
    }

    /**
     * Push changed settings onto a share that is already listening.
     *
     * Everything except the root and the code, which are the endpoint - see
     * `DavShares.needsRestart` for why those two alone wait.
     */
    fun applyLive(share: DavShare) {
        val l = live[share.id] ?: return
        l.share = share
        l.writable = share.writable
        runCatching { announce(l) }
        onEvent(state())
    }

    /**
     * Turn writing on or off for a share that is already listening.
     *
     * The only per-share setting that reaches a live share. Everything else is part of the endpoint
     * and changing it under a mounted drive would leave the desktop holding paths that no longer
     * resolve - but revoking write access has to be instant or it is not worth having.
     */
    fun setWritable(id: Long, on: Boolean) {
        live[id]?.writable = on
        runCatching { live[id]?.let { announce(it) } }
        onEvent(state())
    }

    /** Whether any share is up. The one question the foreground service asks. */
    fun isRunning(): Boolean = live.isNotEmpty()

    private fun openSocket(): Boolean {
        if (running && socket != null) return true
        val s = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(preferredPort), 16)
            }
        } catch (e: Exception) {
            // Any free port rather than failing: the preferred one being taken is common and
            // recoverable, and the address is copied from the card rather than memorised.
            try {
                ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0), 16) }
            } catch (e2: Exception) {
                return false
            }
        }
        socket = s
        port = s.localPort
        running = true
        val mine = generation.incrementAndGet()
        // Its own thread, never a worker. Taking one from the pool meant the accept loop sat on a
        // worker for the entire life of the server, so a pool of four served three connections.
        Thread({ accept(s, mine) }, "filet-dav-accept").apply { isDaemon = true }.start()
        return true
    }

    private fun closeSocket() {
        running = false
        generation.incrementAndGet()
        runCatching { socket?.close() }
        socket = null
        awake.stop()
        locks.clear()
        while (freePlace()) Unit
    }

    private fun mint(): String =
        (1..4).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    /**
     * Announce a share, so another phone can add it without anybody reading out an address.
     *
     * The code is NOT in the announcement - see [DavDiscovery]. What travels is where to knock.
     * Called once the port is settled, because the announcement carries it and the preferred port
     * is often taken.
     */
    private fun announce(l: LiveShare) {
        val b = beacon ?: return
        runCatching {
            b.advertise(
                id = l.id,
                label = l.share.label,
                port = port,
                basePath = "/a/",
                scope = l.share.rootLabel,
                writable = l.writable,
                signIn = l.share.signIn,
            )
        }
    }

    /**
     * Close any share that nothing has touched for its own idle window.
     *
     * Per share, not per socket: one share being busy must not hold another open, which is why
     * activity is attributed after the code is resolved rather than when the connection arrives.
     * A share whose window is zero or less never closes itself - that is what "stays up while
     * Filet runs" means, and the socket lives as long as the process does.
     */
    fun stopIfIdle(now: Long = System.currentTimeMillis()) {
        for (l in live.values.toList()) {
            val window = l.share.idleMinutes
            if (window <= 0) continue
            if (now - l.lastActivity.get() >= window * 60_000L) stop(l.id)
        }
    }

    fun kick(address: String) {
        for (l in live.values) l.clients.remove(address)
        onEvent(state())
    }


    private fun accept(server: ServerSocket, mine: Long) {
        while (running && generation.get() == mine && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: Exception) {
                // A closed socket during shutdown is the expected way out, not a fault.
                if (!running || generation.get() != mine) return
                continue
            }
            pool.execute(
                CloseableTask(client) {
                    runCatching { serve(client) }
                    runCatching { client.close() }
                },
            )
        }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = limits.requestMs
        var served = 0
        val input = PushbackInputStream(socket.getInputStream().buffered(), 8)
        val out = BufferedOutputStream(socket.getOutputStream())
        val address = socket.inetAddress?.hostAddress.orEmpty()

        // One connection carries many requests: Explorer opens a socket and walks the tree
        // down it. Closing after one turns a folder listing into a hundred handshakes.
        while (running) {
            // Waiting for a request and reading one are two waits with two limits.
            //
            // Bug identified here: the wait for a second request was cut to five seconds and never
            // set back, so it also held for that request's body. An upload on a reused connection
            // that paused for five seconds, while Windows read its own disk, was dropped, and the
            // copy stopped with the drive "unreachable".
            if (served > 0) socket.soTimeout = limits.idleMs
            quiet[socket] = System.nanoTime()
            val first = try { input.read() } catch (e: java.io.IOException) { -1 }
            // Not in the map any more: its place went to another connection while it was quiet.
            if (quiet.remove(socket) == null || first < 0) return
            input.unread(first)
            socket.soTimeout = limits.requestMs
            val line = readLine(input) ?: return
            if (line.isBlank()) return
            served++
            val parts = line.split(' ')
            if (parts.size < 3) { status(out, 400, "Bad Request"); out.flush(); return }
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = readHeaders(input) ?: return
            // Who reads this body is DavBody's decision, not a length comparison here. The
            // loop used to buffer anything under 256 KB - including a PUT, whose handler was then
            // given an empty stream after it had already truncated the file.
            val plan = DavBody.plan(method, headers, MAX_BODY_READ)
            val length = DavBody.declaredLength(headers) ?: 0L
            val body = when (plan) {
                is DavBody.Plan.Buffer -> readExactly(input, plan.length)
                else -> ""
            }
            if (plan is DavBody.Plan.Drain) {
                if (!drainBody(input, plan.length)) return
            }

            // No touch here. Which share this request is for is not known until its code has
            // been resolved, and attributing traffic to the wrong share is how a per-share idle
            // clock stops meaning anything.
            handle(method, target, headers, body, input, out, address, length, plan)
            out.flush()
            if (headers["connection"]?.lowercase() == "close") return
        }
    }

    private fun handle(
        method: String,
        target: String,
        headers: Map<String, String>,
        body: String,
        input: InputStream,
        out: OutputStream,
        address: String,
        contentLength: Long,
        plan: DavBody.Plan,
    ) {
        // OPTIONS is answered before the path is resolved. Explorer sends it at the root of
        // the server to find out whether it speaks WebDAV at all, and a 403 there ends the
        // conversation before the mount is ever attempted.
        if (method == "OPTIONS") return options(out)
        // Outside `/a/` and before any code is asked for: the answer is what the beacon already
        // broadcasts, for a client that could not hear the beacon.
        FiletHello.route(target)?.let { return hello(it, method, target, address, input, headers, out) }

        when (val r = DavPath.resolve(target, live.values.map { it.code })) {
            is DavPath.Resolved.Forbidden -> return refuse(out, input, headers, 403, "Forbidden")
            is DavPath.Resolved.Refused -> return refuse(out, input, headers, 400, "Bad Request")
            is DavPath.Resolved.Ok -> {
                // The code named a share, and every per-share decision below comes off THAT share
                // rather than off the server. This is the whole of what makes several shares safe:
                // a request cannot reach a root, or a write permission, other than its own.
                val sh = live.values.firstOrNull { it.code == r.code }
                    ?: return status(out, 503, "Service Unavailable")

                // A share with a sign-in asks for it here: after the code named the share, so a
                // wrong code is still a plain 403, and before anything counts as activity, so a
                // request that cannot sign in neither keeps the share up nor lists as a client.
                val signIn = sh.share
                if (signIn.signIn) {
                    val verdict = HttpDigest.check(
                        method, target, headers["authorization"], signIn.user.orEmpty(), signIn.ha1.orEmpty(), digestSecret,
                    )
                    if (verdict != HttpDigest.Verdict.OK) {
                        return refuse(
                            out, input, headers, 401, "Unauthorized",
                            extra = listOf(
                                "WWW-Authenticate: " + HttpDigest.challenge(
                                    HttpDigest.nonce(digestSecret, System.currentTimeMillis()),
                                    stale = verdict == HttpDigest.Verdict.STALE,
                                ),
                            ),
                        )
                    }
                }

                // Before anything counts as activity: other Filets listen for as long as they are open, and a
                // share that closes itself when nobody uses it would never close.
                Hive.ask(r.rel)?.let { ask ->
                    if (method in WRITE_METHODS) return refuse(out, input, headers, 403, "Forbidden")
                    return serveHive(sh, ask, method, target, headers, out)
                }

                // Activity is attributed here, after the share is known - not when the connection
                // arrived. One share being busy must not hold another open, and a request with a
                // wrong code must not hold anything open at all.
                sh.lastActivity.set(System.currentTimeMillis())
                touch(sh, address, headers["user-agent"].orEmpty())

                val needsWrite = method in WRITE_METHODS
                // The write gate is unchanged and still comes before anything touches the file.
                // What changed is that a refusal now clears the body off the connection, instead
                // of leaving it to be read as the next request line.
                if (needsWrite && !sh.writable) return refuse(out, input, headers, 403, "Forbidden")

                // The flat views are read-only by construction: they are a rendering of where
                // files are, not a place files can be put. A write aimed at one would have to
                // invent a destination.
                if (sh.views && r.rel.split('/').firstOrNull() == DavViews.ROOT) {
                    if (needsWrite) return refuse(out, input, headers, 403, "Forbidden")
                    return serveView(sh, method, out, r.rel, headers, body)
                }

                val path = sh.top.at(r.rel)
                // Which folders are shared is not another device's to change. See [DavTop].
                if (path != null && method in TAKES_AWAY && sh.top.guards(path)) return refuse(out, input, headers, 403, "Forbidden")
                if (path == null) {
                    if (needsWrite || method == "LOCK") return refuse(out, input, headers, 403, "Forbidden")
                    if (r.rel.isNotEmpty()) return status(out, 404, "Not Found")
                    return if (method == "PROPFIND") propfind(sh, out, null, r.rel, headers, body) else status(out, 403, "Forbidden")
                }
                // A client asking about its own cut upload's part gets the part as it is once the
                // old connection is done writing it, never midway (see [uploads]).
                DavResume.keyOf(DavPath.nameOf(r.rel))?.let { settle(it) }
                when (method) {
                    "PROPFIND" -> propfind(sh, out, path, r.rel, headers, body)
                    "HEAD" -> get(out, path, r.rel, headers, headOnly = true)
                    "GET" -> get(out, path, r.rel, headers, headOnly = false)
                    "PUT" -> put(sh, out, path, input, headers, plan, address)
                    "DELETE" -> delete(out, path)
                    "MKCOL" -> mkcol(out, path)
                    "MOVE" -> moveOrCopy(sh, out, path, headers, move = true)
                    "COPY" -> moveOrCopy(sh, out, path, headers, move = false)
                    "LOCK" -> lock(sh, out, r.rel, headers, body)
                    "UNLOCK" -> unlock(out, r.rel, headers)
                    // Explorer PROPPATCHes timestamps on every file it writes. Refusing makes
                    // a copy into the drive report failure after the bytes already landed, so
                    // the honest answer is that the request was understood and the property is
                    // not stored - which is what a 207 of 403s says.
                    "PROPPATCH" -> proppatch(sh, out, r.rel)
                    else -> status(out, 405, "Method Not Allowed")
                }
            }
        }
    }

    // ── verbs ───────────────────────────────────────────────────────────────────────────

    private fun hello(
        route: FiletHello.Route,
        method: String,
        target: String,
        address: String,
        input: InputStream,
        headers: Map<String, String>,
        out: OutputStream,
    ) {
        if (route == FiletHello.Route.REACH) return reach(method, target, address, input, headers, out)
        val me = identity?.invoke()
        if (route == FiletHello.Route.NOT_FOUND || me == null) return refuse(out, input, headers, 404, "Not Found")
        if (method != "GET" && method != "HEAD") {
            return refuse(out, input, headers, 405, "Method Not Allowed")
        }
        val shares = live.values.sortedBy { it.id }.map { it.share to it.writable }
        val body = FiletHello.json(me, port, shares, hive != null).toByteArray(Charsets.UTF_8)
        status(
            out, 200, "OK",
            listOf("Content-Type: application/json; charset=utf-8", "Content-Length: ${body.size}", "Cache-Control: no-store"),
        )
        if (method == "GET") out.write(body)
    }

    /**
     * Network check's two-way test: dial back the address this request came from, at the port it
     * names, and say its token. Never any other address; see [ReachBack].
     */
    private fun reach(method: String, target: String, address: String, input: InputStream, headers: Map<String, String>, out: OutputStream) {
        if (method != "GET") return refuse(out, input, headers, 405, "Method Not Allowed")
        val ask = ReachBack.parse(target.substringAfter('?', "")) ?: return refuse(out, input, headers, 400, "Bad Request")
        if (!reachGate.take()) return refuse(out, input, headers, 429, "Too Many Requests")
        val from = runCatching { java.net.InetAddress.getByName(address) }.getOrNull()
            ?: return refuse(out, input, headers, 400, "Bad Request")
        val body = ReachBack.answer(ReachBack.dial(from, ask)).toByteArray(Charsets.UTF_8)
        status(
            out, 200, "OK",
            listOf("Content-Type: application/json; charset=utf-8", "Content-Length: ${body.size}", "Cache-Control: no-store"),
        )
        out.write(body)
    }

    private val reachGate = ReachBack.Gate()

    private fun options(out: OutputStream) {
        status(
            out, 200, "OK",
            listOf(
                // Class 2 and not 1. Explorer will mount a class-1 share read-only whatever
                // else it is told, because it assumes it cannot lock and refuses to write.
                "DAV: 1, 2",
                "MS-Author-Via: DAV",
                "Allow: OPTIONS, GET, HEAD, PROPFIND, PROPPATCH, PUT, DELETE, MKCOL, MOVE, COPY, LOCK, UNLOCK",
                "Content-Length: 0",
            ),
        )
    }

    private fun propfind(
        sh: LiveShare,
        out: OutputStream,
        /** Null for the level several shared folders stand on. */
        path: VPath?,
        rel: String,
        headers: Map<String, String>,
        body: String,
    ) {
        val node = (if (path == null) VNode(sh.top.key, isDir = true, size = 0, mtime = System.currentTimeMillis()) else runCatching { runBlocking { vfs.stat(path) } }.getOrNull())
            ?: return status(out, 404, "Not Found")
        // Depth "infinity" is answered as 1. A recursive PROPFIND over a phone's whole storage
        // is a denial of service that the protocol invites politely, and every client that
        // matters copes with the shallower answer by walking.
        val depth = headers["depth"] ?: "1"
        val entries = ArrayList<DavXml.Entry>()
        entries.add(
            DavXml.Entry(
                DavPath.href(sh.code, rel, node.isDir), node.isDir, node.size, node.mtime,
                if (rel.isEmpty()) sh.share.label else DavPath.nameOf(rel),
                quota = if (node.isDir) quotaFor(if (path == null) sh.top.parts.first() else sh.top.partOf(path)) else null,
            )
        )
        if (node.isDir && depth != "0") {
            // At the share root, the views appear as one more folder. Without this entry
            // Explorer never learns the path exists, because a client only walks what it is
            // told about - it cannot guess a name.
            if (rel.isEmpty() && sh.views && indexed != null) {
                entries.add(
                    DavXml.Entry(
                        DavPath.href(sh.code, DavViews.ROOT, true), true, 0,
                        System.currentTimeMillis(), DavViews.ROOT,
                    )
                )
            }
            val kids = if (path != null) {
                runCatching { runBlocking { vfs.list(path) } }.getOrDefault(emptyList()).map { it.name to it }
            } else {
                // One on a card that is out isn't there, and comes back with the card.
                sh.top.parts.mapNotNull { p -> runCatching { runBlocking { vfs.stat(p.root) } }.getOrNull()?.let { p.name to it } }
            }
            for ((name, k) in kids) {
                val childRel = if (rel.isEmpty()) name else "$rel/$name"
                entries.add(
                    DavXml.Entry(
                        DavPath.href(sh.code, childRel, k.isDir), k.isDir, k.size, k.mtime, name,
                    )
                )
            }
        }
        val unknown = if (DavXml.isAllProp(body)) emptyList() else DavXml.unknownProps(body)
        val xml = DavXml.multiStatus(entries, unknown).toByteArray(Charsets.UTF_8)
        status(
            out, 207, "Multi-Status",
            listOf(
                "Content-Type: text/xml; charset=\"utf-8\"",
                "Content-Length: ${xml.size}",
                // Which share answered, by its id: what lets a saved remote, which holds only the
                // code, be matched to the share announced under the same id (DavDiscovery
                // ATTR_SHARE). Sent only to a request that already named the code.
                DavDiscovery.SHARE_HEADER + ": " + sh.share.id,
            ) + if (pictures != null) listOf("${DrivePicture.HEADER}: ${DrivePicture.VERSION}") else emptyList(),
        )
        out.write(xml)
    }

    private fun get(
        out: OutputStream,
        path: VPath,
        rel: String,
        headers: Map<String, String>,
        headOnly: Boolean,
    ) {
        val node = runCatching { runBlocking { vfs.stat(path) } }.getOrNull()
            ?: return status(out, 404, "Not Found")
        if (node.isDir) return status(out, 403, "Forbidden")
        // Asked for here and not at an address of its own: by now the code, the sign-in and the
        // path have all been through what the file itself goes through.
        val picture = pictures
        if (!headOnly && picture != null) DrivePicture.asked(headers[DrivePicture.HEADER.lowercase()])?.let { px ->
            // The phone kept awake for it, as for the file itself.
            val moving = awake.begin(AwakeBetween.AFTER_READ_MS)
            val jpeg = try { runCatching { picture(path, px) }.getOrNull() } finally { moving.close() }
                ?: return status(out, 404, "Not Found", listOf("Content-Length: 0", "${DrivePicture.HEADER}: ${DrivePicture.VERSION}"))
            status(
                out, 200, "OK",
                listOf("Content-Type: image/jpeg", "Content-Length: ${jpeg.size}", "${DrivePicture.HEADER}: ${DrivePicture.VERSION}"),
            )
            out.write(jpeg)
            return
        }

        val total = node.size
        val range = DavRange.parse(headers["range"], total)
        val type = DavXml.contentType(DavPath.nameOf(rel))
        val common = mutableListOf(
            "Content-Type: $type",
            "Last-Modified: ${DavXml.httpDate(node.mtime)}",
            // Advertised so a client will even try a partial request, which is what makes a
            // large file resumable rather than restarting from zero on a dropped connection.
            "Accept-Ranges: bytes",
        )
        if (range == null) {
            common.add("Content-Length: ${total.coerceAtLeast(0)}")
            status(out, 200, "OK", common)
            if (!headOnly) stream(path, out, 0, total)
        } else if (!range.satisfiable) {
            status(out, 416, "Range Not Satisfiable", listOf("Content-Range: bytes */$total"))
        } else {
            common.add("Content-Length: ${range.length}")
            common.add("Content-Range: bytes ${range.start}-${range.end}/$total")
            status(out, 206, "Partial Content", common)
            if (!headOnly) stream(path, out, range.start, range.length)
        }
    }

    /**
     * Answer with a status, and take the request's body off the connection first.
     *
     * A refused write still has its body on the wire unless the client was holding it back behind
     * `Expect: 100-continue`. Leaving it there desynchronises the connection: the next request
     * line gets read out of the file contents, so one 403 corrupts the request after it.
     *
     * The refusal is deliberately sent WITHOUT a `100 Continue` first, which is what stops the
     * bytes ever being sent in the case where the client asked.
     */
    private fun refuse(
        out: OutputStream,
        input: InputStream,
        headers: Map<String, String>,
        code: Int,
        reason: String,
        extra: List<String> = emptyList(),
    ) {
        status(out, code, reason, listOf("Content-Length: 0") + extra)
        val plan = DavBody.drainAfterRefusal(headers)
        if (plan is DavBody.Plan.Drain) drainBody(input, plan.length)
    }

    /**
     * Take a body off the connection. Returns false when the connection cannot be trusted after.
     *
     * A null length is a chunked body, which has to be walked frame by frame - there is no count
     * to skip.
     */
    private fun drainBody(input: InputStream, length: Long?): Boolean {
        if (length == null) return runCatching { readChunked(input, null) }.isSuccess
        if (length <= 0) return true
        return runCatching { drain(input, length); true }.getOrDefault(false)
    }

    /**
     * Read a chunked body, optionally writing it out.
     *
     * Each frame is a hex length, CRLF, that many bytes, CRLF, ending with a zero-length frame.
     * A null [sink] walks the frames and discards them, which is how a chunked body gets drained.
     *
     * Throws when it ends before the last frame. Bug identified here: a connection lost between two
     * frames read as the end of the body, so the part that had arrived was kept as the whole file,
     * over the good one if there was one. With no length declared, the last frame is the only sign
     * that a chunked body is complete.
     */
    private fun readChunked(input: InputStream, sink: OutputStream?): Long {
        var total = 0L
        val buf = ByteArray(64 * 1024)
        while (true) {
            val line = readLine(input) ?: throw java.io.EOFException("cut between frames")
            // A chunk extension after a semicolon is legal and ignorable.
            val size = line.substringBefore(';').trim().toLongOrNull(16) ?: throw java.io.IOException("not a chunk length")
            if (size == 0L) {
                // Trailers, then the terminating blank line.
                while (true) {
                    val t = readLine(input) ?: break
                    if (t.isEmpty()) break
                }
                break
            }
            var remaining = size
            while (remaining > 0) {
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, want)
                if (n < 0) throw java.io.EOFException("cut inside a frame")
                sink?.write(buf, 0, n)
                remaining -= n
                total += n
            }
            // The CRLF that closes the frame.
            readLine(input)
        }
        return total
    }

    /**
     * Free and used for a share, as RFC 4331 wants it.
     *
     * Read from the volume the share is rooted on, and cached briefly per share: Explorer asks
     * for it on every folder it opens, and reading free space is a syscall each time. Per share,
     * because two shares on two volumes have two answers; see [QuotaCache].
     */
    private fun quotaFor(of: DavTop.Part): DavQuota.Report? =
        quotas.get(of.root.toString(), System.currentTimeMillis()) {
            runCatching {
                runBlocking {
                    DavQuota.of(
                        totalBytes = vfs.totalSpace(of.root),
                        usableBytes = vfs.freeSpace(of.root),
                    )
                }
            }.getOrNull()
        }

    private val quotas = QuotaCache(QUOTA_CACHE_MS)

    private fun stream(path: VPath, out: OutputStream, skip: Long, length: Long) {
        val moving = awake.begin(AwakeBetween.AFTER_READ_MS)
        runCatching {
            runBlocking { vfs.openRead(path) }.use { input ->
                var toSkip = skip
                while (toSkip > 0) {
                    val n = input.skip(toSkip)
                    if (n <= 0) break
                    toSkip -= n
                }
                val buf = ByteArray(64 * 1024)
                var remaining = if (length >= 0) length else Long.MAX_VALUE
                while (remaining > 0) {
                    val want = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    onBytes?.invoke(path, n, true)
                    remaining -= n
                }
            }
        }
        moving.close()
    }

    /**
     * Write a file the client is sending.
     *
     * Reached only after the write gate in [handle] has passed, so by here the share permits
     * writing. Three things this has to get right that it previously did not:
     *
     *  1. **It owns the stream.** The connection loop no longer reads the body - see [DavBody].
     *  2. **All three framings.** A counted body, a chunked body, and an empty one.
     *  3. **The original survives a failure.** The bytes go to a temporary sibling and are moved
     *     into place only once they have all arrived. `openWrite(append = false)` truncates on
     *     the spot, so writing straight to the target destroyed the existing file before knowing
     *     whether the new one would arrive - which is how a dropped connection used to leave a
     *     half-written or empty file where a good one had been.
     */
    private fun put(
        sh: LiveShare,
        out: OutputStream,
        path: VPath,
        input: InputStream,
        headers: Map<String, String>,
        plan: DavBody.Plan,
        address: String,
    ) {
        val existed = runCatching { runBlocking { vfs.stat(path) } }.getOrNull() != null

        // Only now, after the gate. Telling a client to proceed and then refusing it would mean
        // the body is on the wire for nothing.
        if (DavBody.expectsContinue(headers)) {
            runCatching {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }

        val declared = (plan as? DavBody.Plan.Stream)?.length
        val parent = path.parent ?: return status(out, 409, "Conflict")
        sweepParts(parent)

        // A keyed upload is one another Filet phone can continue if this try is cut: its part has
        // a name the client knows, and it outlives a failed try. See [DavResume].
        val key = DavResume.keyIn(headers)
        val tempName = if (key != null) DavResume.partName(key)
            else ".filet-part-" + java.lang.Long.toHexString(System.nanoTime())
        val temp = parent.child(tempName)

        val start = if (key == null) 0L else DavResume.startOf(headers["content-range"], declared)
            ?: return cutResume(out, input, -1)
        if (key != null) {
            settle(key)
            if (start > 0) {
                // The rest of a part that must already hold exactly [start] bytes. Anything else
                // means the client's idea of the part is wrong, and appending would put bytes in
                // the wrong place; the client starts again from the first byte instead.
                val have = runCatching { runBlocking { vfs.stat(temp) } }.getOrNull()?.size ?: -1
                if (have != start) return cutResume(out, input, have)
            }
        }

        // Opened before anything is registered: a backend that cannot append (some document
        // providers) refuses here, and the client is told to start this file again rather than
        // retry an append that will never work.
        val sink = runCatching { runBlocking { vfs.openWrite(temp, append = start > 0) } }.getOrElse {
            // half an upload. not keeping that
            if (start > 0) runCatching { runBlocking { vfs.delete(temp) } }
            return if (start > 0) cutResume(out, input, -1) else status(out, 500, "Internal Server Error")
        }
        val upload = key?.let { k -> Upload(cut = { runCatching { input.close() } }).also { uploads[k] = it } }
        val moving = awake.begin(AwakeBetween.AFTER_WRITE_MS)
        val written = try {
            runCatching {
                counted(sink, path).use { if (declared == null) readChunked(input, it) else copyExactly(input, it, declared) }
            }.getOrNull()
        } finally {
            moving.close()
            if (key != null && upload != null) {
                uploads.remove(key, upload)
                upload.done.countDown()
            }
        }

        // A short body is a failed transfer, not a small file. Accepting it would replace a good
        // file with a truncated one and report success. A keyed part is kept for its client to
        // continue; a plain one is nobody's and goes.
        val complete = written != null && (declared == null || written == declared)
        if (!complete) {
            if (key == null) runCatching { runBlocking { vfs.delete(temp) } }
            return status(out, 500, "Internal Server Error")
        }

        val moved = runCatching {
            runBlocking {
                if (existed) vfs.delete(path)
                vfs.move(temp, parent, rename = DavPath.nameOf(path.path))
            }
        }.isSuccess
        if (!moved) {
            runCatching { runBlocking { vfs.delete(temp) } }
            return status(out, 500, "Internal Server Error")
        }

        sh.clients[address]?.let { it.writes++ }
        onRemoteWrite?.invoke(listOf(path))
        // 201 for a new resource, 204 for one that was replaced. Explorer uses the difference
        // when it decides whether its copy dialog succeeded.
        status(out, if (existed) 204 else 201, if (existed) "No Content" else "Created",
            listOf("Content-Length: 0"))
    }

    /**
     * Refuse a keyed upload's continuation, so its client starts the file again from the first
     * byte. Says how much the part holds ([have], -1 for none). The body is NOT drained: it can
     * be gigabytes, so the connection is closed instead.
     */
    private fun cutResume(out: OutputStream, input: InputStream, have: Long) {
        status(out, 416, "Range Not Satisfiable",
            listOf("X-Filet-Upload-Offset: ${have.coerceAtLeast(0)}", "Content-Length: 0", "Connection: close"))
        runCatching { out.flush() }
        runCatching { input.close() }
    }

    /** Cut the connection still writing upload [key], if any, and wait for it to stop. */
    private fun settle(key: String) {
        val u = uploads[key] ?: return
        u.cut()
        u.done.await(10, java.util.concurrent.TimeUnit.SECONDS)
    }

    /**
     * Remove the parts in [folder] nobody is coming back for: older than [DavResume.STALE_MS] and
     * not being written. A folder is checked at most once an hour, because a check lists it, and
     * Explorer copying a thousand files is a thousand uploads into one folder.
     */
    private fun sweepParts(folder: VPath) {
        val now = System.currentTimeMillis()
        val last = swept[folder.toString()]
        if (last != null && now - last < DavResume.SWEEP_EVERY_MS) return
        swept[folder.toString()] = now
        runCatching {
            runBlocking {
                for (n in vfs.list(folder)) {
                    if (n.isDir || !DavResume.isPart(n.name) || !DavResume.stale(n.mtime, now)) continue
                    val key = DavResume.keyOf(n.name)
                    if (key != null && uploads.containsKey(key)) continue
                    runCatching { vfs.delete(n.path) }
                }
            }
        }
    }

    /** Copy exactly [length] bytes, returning how many actually arrived. */
    private fun copyExactly(input: InputStream, sink: OutputStream, length: Long): Long {
        val buf = ByteArray(64 * 1024)
        var remaining = length
        var total = 0L
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n < 0) break
            sink.write(buf, 0, n)
            remaining -= n
            total += n
        }
        return total
    }

    private fun delete(out: OutputStream, path: VPath) {
        val node = runCatching { runBlocking { vfs.stat(path) } }.getOrNull()
            ?: return status(out, 404, "Not Found")
        val failed = runCatching { runBlocking { vfs.delete(path, recursive = node.isDir) } }.exceptionOrNull()
        if (failed == null) {
            onRemoteWrite?.invoke(listOf(path))
            return status(out, 204, "No Content", listOf("Content-Length: 0"))
        }
        // Part of a folder may be gone already, so whatever went is announced.
        if (node.isDir) onRemoteWrite?.invoke(listOf(path))
        // Why, so the phone can say so: a bare 500 read there as an IO error. See [DavRefusal].
        val no = DavRefusal.of(failed)
        status(out, no.code, no.reason, listOfNotNull("Content-Length: 0", no.header))
    }

    private fun mkcol(out: OutputStream, path: VPath) {
        if (runCatching { runBlocking { vfs.stat(path) } }.getOrNull() != null) {
            return status(out, 405, "Method Not Allowed")
        }
        val ok = runCatching { runBlocking { vfs.create(path, isDir = true) } }.isSuccess
        if (ok) onRemoteWrite?.invoke(listOf(path))
        status(out, if (ok) 201 else 409, if (ok) "Created" else "Conflict",
            listOf("Content-Length: 0"))
    }

    private fun moveOrCopy(
        sh: LiveShare,
        out: OutputStream,
        from: VPath,
        headers: Map<String, String>,
        move: Boolean,
    ) {
        val dest = headers["destination"] ?: return status(out, 400, "Bad Request")
        // The Destination header is an absolute URL. Only its path matters, and it goes
        // through the same resolver as everything else - a MOVE is otherwise a way to write
        // outside the share using a header nobody checked.
        val destPath = dest.substringAfter("://").substringAfter('/').let { "/$it" }
        // Resolved against THIS share's code alone, not against every live code. A MOVE whose
        // Destination names a different share would otherwise write across a share boundary using
        // a header, which is exactly the hole this resolver exists to close.
        val r = DavPath.resolve(destPath, sh.code)
        if (r !is DavPath.Resolved.Ok) return status(out, 403, "Forbidden")
        val target = sh.top.at(r.rel)
        if (target == null || sh.top.guards(target)) return status(out, 403, "Forbidden")
        if (runCatching { runBlocking { vfs.stat(from) } }.getOrNull() == null) {
            return status(out, 404, "Not Found")
        }
        val existed = runCatching { runBlocking { vfs.stat(target) } }.getOrNull() != null
        if (existed && headers["overwrite"]?.uppercase() == "F") {
            return status(out, 412, "Precondition Failed")
        }
        val parent = DavPath.parentOf(r.rel)?.let(sh.top::at) ?: return status(out, 409, "Conflict")
        // Bug identified here: onto a folder the source is in, the source went with the folder it was to replace.
        if (existed && !from.path.equals(target.path, ignoreCase = true) && DavTop.within(target, from)) return status(out, 409, "Conflict")
        // Bug identified here: a MOVE or COPY onto an existing item with Overwrite T (the default) went
        // straight to the move, which on a name already taken renamed nothing or made a second copy, and
        // still answered 204. A program saving by writing a new file and renaming it over the old one
        // kept the old one. RFC 4918 9.9.3: the destination is deleted first. Never when it is the source
        // under another case (`B.txt` for `b.txt`): a phone's storage takes the two for one name.
        if (existed && !from.path.equals(target.path, ignoreCase = true)) {
            val stuck = runCatching { runBlocking { vfs.delete(target, recursive = true) } }.exceptionOrNull()
            if (stuck != null) {
                val no = DavRefusal.of(stuck, target.name)
                return status(out, if (no.code == 500) 423 else no.code, if (no.code == 500) "Locked" else no.reason,
                    listOfNotNull("Content-Length: 0", no.header))
            }
        }
        // The new NAME goes through as a rename rather than being assumed equal to the old
        // one. Explorer renames a file by MOVEing it onto a different name in the same folder,
        // so a move that ignores the destination name renames nothing and silently no-ops.
        val newName = DavPath.nameOf(r.rel)
        val failed = runCatching {
            runBlocking {
                if (move) vfs.move(from, parent, rename = newName)
                else vfs.copy(from, parent, rename = newName)
            }
        }.exceptionOrNull()
        // Refused by the system: 423 or 403 with the reason, as a refused DELETE answers. See [DavRefusal].
        if (failed != null) {
            val no = DavRefusal.of(failed, from.name)
            return status(out, no.code, no.reason, listOfNotNull("Content-Length: 0", no.header))
        }
        // BOTH ends. The old path has to be scanned so it stops being a thumbnail of
        // something that is no longer there, and the new one so it starts being one.
        onRemoteWrite?.invoke(if (move) listOf(from, parent.child(newName)) else listOf(parent.child(newName)))
        status(out, if (existed) 204 else 201, if (existed) "No Content" else "Created", listOf("Content-Length: 0"))
    }

    private fun lock(
        sh: LiveShare,
        out: OutputStream,
        rel: String,
        headers: Map<String, String>,
        body: String,
    ) {
        if (!sh.writable) {
            // A read-only share still has to answer LOCK, because Explorer asks before it will
            // show the drive as anything other than broken. Refusing the lock is the honest
            // answer and it maps to a drive that opens and will not accept writes.
            return status(out, 403, "Forbidden")
        }
        val timeout = DavLocks.timeoutSeconds(headers["timeout"])
        // The token the client says it already holds. A LOCK carrying one is a REFRESH, not a
        // new lock, and refusing it is what made every large Windows copy fail part way.
        val presented = DavLocks.tokenIn(headers["if"])
        val token = locks.acquire(rel, timeout, presented)
            ?: return status(out, 423, "Locked", listOf("Content-Length: 0"))
        val xml = DavXml.lockResponse(token, headers["depth"] ?: "0", timeout, "Filet")
            .toByteArray(Charsets.UTF_8)
        status(
            out, 200, "OK",
            listOf(
                "Content-Type: text/xml; charset=\"utf-8\"",
                "Lock-Token: <$token>",
                "Content-Length: ${xml.size}",
            ),
        )
        out.write(xml)
    }

    private fun unlock(out: OutputStream, rel: String, headers: Map<String, String>) {
        val token = headers["lock-token"]?.trim()?.removePrefix("<")?.removeSuffix(">")
        locks.release(rel, token)
        status(out, 204, "No Content", listOf("Content-Length: 0"))
    }

    private fun proppatch(sh: LiveShare, out: OutputStream, rel: String) {
        // Understood, not stored. The VFS has no timestamp writer, and claiming success would
        // make Explorer believe it had set a date it can then read back differently.
        val xml = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<D:multistatus xmlns:D=\"DAV:\">\n<D:response>\n" +
                "<D:href>" + DavXml.esc(DavPath.href(sh.code, rel, false)) + "</D:href>\n" +
                "<D:propstat>\n<D:prop/>\n" +
                "<D:status>HTTP/1.1 403 Forbidden</D:status>\n</D:propstat>\n" +
                "</D:response>\n</D:multistatus>\n"
            ).toByteArray(Charsets.UTF_8)
        status(
            out, 207, "Multi-Status",
            listOf("Content-Type: text/xml; charset=\"utf-8\"", "Content-Length: ${xml.size}"),
        )
        out.write(xml)
    }

    /** The device's own list, as the holder of this share's code may see it. See [Hive]. */
    private fun serveHive(sh: LiveShare, ask: Hive.Ask, method: String, target: String, headers: Map<String, String>, out: OutputStream) {
        val source = hive ?: return status(out, 404, "Not Found")
        if (method != "GET") return status(out, 405, "Method Not Allowed")
        val q = Hive.query(target)
        val since = q["since"]?.toLongOrNull() ?: 0L
        val limit = q["limit"]?.toIntOrNull()
        val top = sh.top
        // A device has one list, whatever part of it a share shows: any of the folders asks for it.
        val any = top.parts.first().root
        val epoch = Hive.epochIn(top.key, q["epoch"])
        if (ask == Hive.Ask.WAIT) {
            val ms = (q["ms"]?.toLongOrNull() ?: Hive.MOST_WAIT_MS).coerceIn(0, Hive.MOST_WAIT_MS)
            // A few at a time: each holds a connection, and the drives need theirs.
            if (hiveWaits.incrementAndGet() > MAX_WAITS) { hiveWaits.decrementAndGet(); return status(out, 503, "Service Unavailable") }
            try { runCatching { source.await(epoch, since, ms) } } finally { hiveWaits.decrementAndGet() }
        }
        val text = runCatching {
            when (ask) {
                Hive.Ask.INDEX -> source.since(any, epoch, since, (limit ?: Hive.MOST).coerceIn(1, Hive.MOST)).let { Hive.write(it.copy(epoch = Hive.epochFor(top.key, it.epoch)), top::shown) }
                // What changed is asked for next, from the list itself: a wait only says that it is worth asking.
                // So it answers with the cursor it was given. The page's own is past the row it leaves out,
                // and whoever went on from there would never hear of that file.
                Hive.Ask.WAIT -> source.since(any, epoch, since, 1).let { p ->
                    val news = p.full || p.more || p.rows.isNotEmpty() || p.gone.isNotEmpty()
                    Hive.write(p.copy(epoch = Hive.epochFor(top.key, p.epoch), cursor = since, full = false, more = news, rows = emptyList(), gone = emptyList()), top::shown)
                }
                Hive.Ask.FIND -> {
                    val words = q["q"].orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(8)
                    if (words.isEmpty()) return status(out, 400, "Bad Request")
                    val most = (limit ?: Hive.MOST_FOUND).coerceIn(1, Hive.MOST_FOUND)
                    Hive.writeFound(top.parts.flatMap { source.find(it.root, words, most) }.distinctBy { it.path }.take(most), top::shown)
                }
            }
        }.getOrNull() ?: return status(out, 503, "Service Unavailable")
        val plain = text.toByteArray(Charsets.UTF_8)
        // Names under the same few folders: a sixth of the size, over a Wi-Fi the films are on too.
        val packed = plain.size > 1_400 && "gzip" in headers["accept-encoding"].orEmpty()
        val body = if (packed) java.io.ByteArrayOutputStream().also { b -> java.util.zip.GZIPOutputStream(b).use { it.write(plain) } }.toByteArray() else plain
        status(
            out, 200, "OK",
            listOfNotNull("Content-Type: application/x-ndjson; charset=utf-8", "Content-Encoding: gzip".takeIf { packed }, "Content-Length: ${body.size}", "Cache-Control: no-store"),
        )
        out.write(body)
    }

    private val hiveWaits = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Serve the flat views.
     *
     * Three shapes: the views root, which lists the views as folders; a view, which lists the
     * files in it; and a file inside a view, which is the real file wherever it lives. The
     * third is what makes this a path renderer rather than a listing - opening it opens the
     * file, from a name that was never in that folder.
     *
     * Bug identified here: "wherever it lives" was taken at its word. The views were built from the
     * whole index, so a share of one folder listed and served files from all over the phone, and from
     * any network drive it had indexed, to whoever had that folder's code.
     */
    private fun serveView(
        sh: LiveShare,
        method: String,
        out: OutputStream,
        rel: String,
        headers: Map<String, String>,
        body: String,
    ) {
        val source = indexed ?: return status(out, 404, "Not Found")
        val now = System.currentTimeMillis()

        if (DavViews.isRoot(rel)) {
            if (method != "PROPFIND") return status(out, 405, "Method Not Allowed")
            val entries = ArrayList<DavXml.Entry>()
            entries.add(DavXml.Entry(DavPath.href(sh.code, rel, true), true, 0, now, DavViews.ROOT))
            if ((headers["depth"] ?: "1") != "0") {
                for (k in DavViews.Kind.entries) {
                    val childRel = DavViews.ROOT + "/" + k.folder
                    entries.add(
                        DavXml.Entry(DavPath.href(sh.code, childRel, true), true, 0, now, k.folder)
                    )
                }
            }
            return multi(out, entries, body)
        }

        val kind = DavViews.viewOf(rel) ?: return status(out, 404, "Not Found")
        val built = DavViews.build(kind, sh.top.parts.flatMap { p -> DavViews.within(p.root, runCatching { source(p.root) }.getOrDefault(emptyList())) }.distinctBy { it.path })
        val file = DavViews.fileIn(rel)

        if (file == null) {
            if (method != "PROPFIND") return status(out, 405, "Method Not Allowed")
            val entries = ArrayList<DavXml.Entry>()
            entries.add(DavXml.Entry(DavPath.href(sh.code, rel, true), true, 0, now, kind.folder))
            if ((headers["depth"] ?: "1") != "0") {
                for (e in built) {
                    entries.add(
                        DavXml.Entry(
                            DavPath.href(sh.code, "$rel/${e.name}", false),
                            false, e.size, e.mtime, e.name,
                        )
                    )
                }
            }
            return multi(out, entries, body)
        }

        // Matched on the name the view gave it, which after disambiguation is not the name on
        // disk - so the entry carries the real path and the lookup goes through the entry.
        val entry = built.firstOrNull { it.name == file }
            ?: return status(out, 404, "Not Found")
        when (method) {
            "PROPFIND" -> multi(
                out,
                listOf(
                    DavXml.Entry(
                        DavPath.href(sh.code, rel, false), false, entry.size, entry.mtime, entry.name,
                    )
                ),
                body,
            )
            "HEAD" -> get(out, entry.path, entry.name, headers, headOnly = true)
            "GET" -> get(out, entry.path, entry.name, headers, headOnly = false)
            else -> status(out, 405, "Method Not Allowed")
        }
    }

    private fun multi(out: OutputStream, entries: List<DavXml.Entry>, body: String) {
        val unknown = if (DavXml.isAllProp(body)) emptyList() else DavXml.unknownProps(body)
        val xml = DavXml.multiStatus(entries, unknown).toByteArray(Charsets.UTF_8)
        status(
            out, 207, "Multi-Status",
            listOf("Content-Type: text/xml; charset=\"utf-8\"", "Content-Length: ${xml.size}"),
        )
        out.write(xml)
    }

    // ── plumbing ────────────────────────────────────────────────────────────────────────

    private fun touch(sh: LiveShare, address: String, agent: String) {
        val now = System.currentTimeMillis()
        val existing = sh.clients[address]
        if (existing == null) {
            sh.clients[address] = DavClient(address, agent.ifBlank { "unknown" }, now, now)
            onEvent(state())
        } else {
            existing.lastSeen = now
            existing.reads++
        }
    }

    private fun status(
        out: OutputStream,
        code: Int,
        reason: String,
        headers: List<String> = listOf("Content-Length: 0"),
    ) {
        val b = StringBuilder("HTTP/1.1 $code $reason\r\n")
        for (h in headers) b.append(h).append("\r\n")
        b.append("\r\n")
        out.write(b.toString().toByteArray(Charsets.UTF_8))
    }

    private fun readLine(input: InputStream): String? {
        val b = StringBuilder()
        while (true) {
            val c = try { input.read() } catch (e: Exception) { return null }
            if (c < 0) return if (b.isEmpty()) null else b.toString()
            if (c == '\n'.code) return b.toString().trimEnd('\r')
            b.append(c.toChar())
            if (b.length > MAX_LINE) return null
        }
    }

    private fun readHeaders(input: InputStream): Map<String, String>? {
        val out = HashMap<String, String>()
        var count = 0
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) return out
            if (++count > MAX_HEADERS) return null
            val i = line.indexOf(':')
            if (i <= 0) continue
            out[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
    }

    private fun readExactly(input: InputStream, n: Int): String {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val got = try { input.read(buf, read, n - read) } catch (e: Exception) { -1 }
            if (got < 0) break
            read += got
        }
        return String(buf, 0, read, Charsets.UTF_8)
    }

    private fun drain(input: InputStream, n: Long) {
        var remaining = n
        val buf = ByteArray(8192)
        while (remaining > 0) {
            val got = try {
                input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            } catch (e: Exception) { -1 }
            if (got < 0) return
            remaining -= got
        }
    }

    companion object {
        /**
         * Above 1024 because Android forbids a privileged bind without root, and deliberately
         * not 80 or 8080 - both are commonly taken by something else on a phone.
         */
        const val DEFAULT_PORT = 8321

        /** No vowels, and nothing that looks like anything else in Explorer's address bar. */
        private const val ALPHABET = "23456789bcdfghjkmnpqrstvwxz"

        /** How long a free-space reading is reused. Explorer asks per folder. */
        private const val QUOTA_CACHE_MS = 5_000L

        private const val SOCKET_TIMEOUT_MS = 30_000

        /**
         * How long an already-served connection waits for another request before letting go.
         *
         * A minute, since one that is wanted elsewhere gives its place up at once (`freePlace`).
         * Closing it sooner races the client: the next file of a copy is sent down a connection
         * that has just gone.
         */
        private const val KEEPALIVE_IDLE_MS = 60_000

        /**
         * The ceiling on live connections.
         *
         * Comfortably above what any desktop opens for one listing (nine was measured) and low
         * enough that a misbehaving client on the LAN cannot exhaust memory.
         */
        internal const val MAX_CONNECTIONS = 64

        /** How many Filets may listen for changes at once, of those connections. */
        internal const val MAX_WAITS = 12
        private const val MAX_LINE = 8192
        private const val MAX_HEADERS = 64

        /** Bodies above this are drained rather than held: only PUT streams, and it streams. */
        private const val MAX_BODY_READ = 256 * 1024
    }

    /** What would remove or replace the item it names. */
    private val TAKES_AWAY = setOf("PUT", "DELETE", "MOVE")

    private val WRITE_METHODS = setOf("PUT", "DELETE", "MKCOL", "MOVE", "COPY", "PROPPATCH")
}

/**
 * Where the endpoint's three parts are kept between launches.
 *
 * An interface rather than a Prefs reference, so `WebDavServer` keeps knowing only about the VFS
 * and its own protocol - the same reason its index access is a lambda. A unit test leaves it null
 * and the server behaves exactly as it did before.
 */
interface DavSettingsStore {
    /** The whole share list, encoded. Null or blank on a fresh install. */
    var shares: String?

    var code: String?
    var port: Int
    var root: dev.niccc2007.filet.vfs.VPath?
}
