package dev.niccc2007.filet.nearby

import android.content.Context
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import dev.niccc2007.filet.vfs.transfer.RestartTransfer
import dev.niccc2007.filet.vfs.transfer.RetryRule
import dev.niccc2007.filet.vfs.transfer.cutOnCancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** A file another Filet offers. */
data class PushFile(val name: String, val size: Long, val dir: Boolean)

/** What a fast share holds, read before fetching it: the sharing phone's name and its files. */
data class FastPeek(val device: String, val files: List<PushFile>)

/**
 * Keys with work running, so the same work is never started twice at once. Thread-safe: a fetch
 * ends on the IO pool and the next one is asked for on the main thread.
 */
internal class InFlight<K> {
    private val running = HashSet<K>()

    /** True, and [key] is now running; false when it already was, and nothing should start. */
    @Synchronized fun begin(key: K): Boolean = running.add(key)

    @Synchronized fun end(key: K) {
        running.remove(key)
    }
}

/**
 * Another Filet on this network offering files: a fast share of its own, which this phone fetches
 * with [key] from [base] once it is accepted.
 *
 * @param from the sender's name on the network, the one its Devices row is known by.
 * @param paired the sender proved it holds the pairing this phone made with it, so Always accept
 *   may be offered: a phone cannot borrow a trusted phone's name.
 */
data class PushOffer(
    val from: String,
    val name: String,
    val base: String,
    val key: String,
    val files: List<PushFile>,
    val at: Long,
    val paired: Boolean,
) {
    val id: String get() = "$from|$key"
    val title: String get() = files.singleOrNull()?.name ?: "${files.size} files"
}

/** Another Filet asking to pair: both phones show [code], and each person checks it matches. */
data class PairAsk(val from: String, val name: String, val token: String, val code: String)

/** Whether another Filet's push pops up. */
enum class Popups { ON, OFF_HOUR, OFF }

/** What happens to a push as it arrives. */
enum class PushAnswer { BLOCKED, ACCEPTED, ASK, HELD }

/**
 * How a waiting push left the list without being accepted, and the [word] the sending phone is
 * told it by. Every one is told as a decline, the one answer every Filet understands, with its
 * word beside it; an older sender ignores the word and reads Declined. [WITHDRAWN] is the sender's
 * own doing and is not told back.
 */
enum class OfferEnd(val word: String?) {
    /** Decline, on the ask or the notification. */
    DECLINED(null),
    /** Closed without an answer: beside the dialog, Back, the card's close or swipe, the notification swiped away. */
    DISMISSED("dismissed"),
    BLOCKED("blocked"),
    /** Ten minutes on the list with no answer ([PushRules.STALE_MS]). */
    EXPIRED("expired"),
    /** The sending phone stopped answering whether it still offers it ([PushRules.MISSES]). */
    GONE("gone"),
    /** A newer send from the same phone took its place ([PushRules.arrive]). */
    REPLACED("replaced"),
    /** Filet on this phone closed or was killed while it waited, and has started again. */
    RESTARTED("restarted"),
    /** The sender took it back. */
    WITHDRAWN(null),
    ;

    val told: Boolean get() = this != WITHDRAWN
}

/** What closing an ask without answering it does. See [PushRules.dismiss]. */
enum class Dismiss { DECLINE, BACK_TO_CARD, NOTHING }

/** The push rules, apart from the network so they can be tested. */
object PushRules {
    /** An unanswered push leaves the list after this at the latest, as AirDrop's Everyone mode does. */
    const val STALE_MS = 10 * 60 * 1000L

    /** How often a waiting push asks its sender whether it is still offered. */
    const val CHECK_MS = 15_000L

    /** Missed checks in a row that mean the sender cancelled, left the Wi-Fi or closed Filet. */
    const val MISSES = 2

    fun popups(stored: String?, now: Long): Popups = when {
        stored == null || stored == "on" -> Popups.ON
        stored == "off" -> Popups.OFF
        stored.startsWith("until:") -> if (now < (stored.removePrefix("until:").toLongOrNull() ?: 0)) Popups.OFF_HOUR else Popups.ON
        else -> Popups.ON
    }

    fun answer(blocked: Boolean, always: Boolean, paired: Boolean, popupsOn: Boolean): PushAnswer = when {
        blocked -> PushAnswer.BLOCKED
        always && paired -> PushAnswer.ACCEPTED
        popupsOn -> PushAnswer.ASK
        else -> PushAnswer.HELD
    }

    fun stale(at: Long, now: Long, misses: Int): Boolean = ended(at, now, misses) != null

    /** Why a waiting push leaves the list by itself: too long unanswered, or its sender gone; null while it stays. */
    fun ended(at: Long, now: Long, misses: Int): OfferEnd? = when {
        now - at > STALE_MS -> OfferEnd.EXPIRED
        misses >= MISSES -> OfferEnd.GONE
        else -> null
    }

    /**
     * Closing the ask on send [id] without answering it: beside the full dialog, Back, the card's
     * close or swipe, or the notification swiped away. Every one of them declines, and the sender
     * is told. A dialog opened from the card's Choose is a step of the card and goes back to it. A
     * send no longer waiting closes nothing: it was answered or withdrawn already, and declining
     * whichever ask is up now would answer one that was never looked at.
     *
     * Bug identified here: every one of these put the send off without a word. It vanished from
     * the screen, stayed on the list unseen, and the sending phone read "waiting for them to
     * accept" until its share ended.
     */
    fun dismiss(waiting: List<PushOffer>, id: String, choosing: String?): Dismiss = when {
        waiting.none { it.id == id } -> Dismiss.NOTHING
        choosing == id -> Dismiss.BACK_TO_CARD
        else -> Dismiss.DECLINE
    }

    /**
     * The waiting list once [incoming] has arrived: it replaces whatever the same phone had
     * waiting. A phone hands over one fast share at a time, and what it offered before is what
     * it has since moved on from.
     *
     * Bug identified here: every push stayed in the list for up to ten minutes, and answering one
     * put the next on screen. A new send from a phone therefore brought its earlier sends back the
     * moment Get was tapped, one after another, as though they had just been sent.
     */
    fun arrive(waiting: List<PushOffer>, incoming: PushOffer): List<PushOffer> =
        waiting.filterNot { it.from == incoming.from || it.id == incoming.id } + incoming

    /**
     * What asks next once one has been answered: the oldest still waiting that has not been put
     * off already. Closing an ask declines it now ([dismiss]), so nothing is put off by this
     * phone's own closing; [putOff] stays for a list that has such sends.
     */
    fun next(waiting: List<PushOffer>, putOff: Set<String> = emptySet()): PushOffer? = waiting.firstOrNull { it.id !in putOff }

    /**
     * The sends left waiting by a Filet that was closed with them, as written down
     * ([remembered]): what is needed to tell each sender. Read at the next start, told, and cleared.
     */
    fun remembered(offers: List<PushOffer>): String? =
        offers.takeIf { it.isNotEmpty() }?.let { list ->
            JSONArray(list.map { JSONObject().put("base", it.base).put("key", it.key).put("of", it.files.size) }).toString()
        }

    /** [remembered] read back: base, key, and how many files each offered. Bad entries are skipped. */
    fun leftWaiting(stored: String?): List<Triple<String, String, Int>> = runCatching {
        val a = JSONArray(stored ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val base = o.optString("base")
            val key = o.optString("key")
            val of = o.optInt("of")
            if (base.startsWith("http://") && key.isNotEmpty() && of > 0) Triple(base, key, of) else null
        }
    }.getOrElse { emptyList() }

    /** What a paired sender sends to prove it holds the pairing, without sending the pairing itself. */
    fun proof(token: String, key: String): String =
        MessageDigest.getInstance("SHA-256").digest("$token:$key".toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * Which of a send's files are taken, from the ones left unticked. Every file is ticked when a
     * send arrives, so a send nobody touched is taken whole.
     */
    fun taken(count: Int, skipped: Set<Int>): List<Int> = (0 until count).filter { it !in skipped }

    /**
     * The files of a fast share, by position in [names], that match [wanted]. Each wanted name is
     * used once, so two files of the same name are told apart by how many of them were asked for.
     */
    fun pick(names: List<String>, wanted: List<String>): List<Int> {
        val left = wanted.groupingBy { it }.eachCount().toMutableMap()
        return names.indices.filter { i ->
            val n = left[names[i]] ?: 0
            if (n > 0) left[names[i]] = n - 1
            n > 0
        }
    }

    /** [name] made safe to save, and kept clear of what is already there. */
    fun landName(name: String, taken: (String) -> Boolean): String {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().ifEmpty { "file" }.take(120)
        if (!taken(safe)) return safe
        val stem = safe.substringBeforeLast('.', safe)
        val ext = safe.substringAfterLast('.', "")
        for (i in 2..999) {
            val next = if (ext.isEmpty() || stem == safe) "$stem ($i)" else "$stem ($i).$ext"
            if (!taken(next)) return next
        }
        return "$stem (${System.currentTimeMillis()})" + (if (ext.isEmpty()) "" else ".$ext")
    }
}

/**
 * Pushes from other Filets: asked about in a pop-up, taken without asking from a paired phone set
 * to Always accept, turned away from a blocked one, and held in the Devices list while pop-ups are
 * off. What is accepted is fetched into Filet/Received as an Activity job, whose finished card
 * says where it landed and opens it.
 */
class PushInbox(
    private val context: Context,
    private val vfs: Vfs,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val received: VPath,
    private val ledger: JobLedger?,
    /** This phone's name, sent with every fetch so the sender's Activity says who downloaded. */
    private val selfName: () -> String,
) {
    private val _offers = MutableStateFlow<List<PushOffer>>(emptyList())

    /** Every push waiting for an answer, oldest first. */
    val offers: StateFlow<List<PushOffer>> = _offers.asStateFlow()

    private val _asking = MutableStateFlow<PushOffer?>(null)

    /** The push the pop-up is asking about now. */
    val asking: StateFlow<PushOffer?> = _asking.asStateFlow()

    private val _pairing = MutableStateFlow<PairAsk?>(null)

    /** Another Filet asking to pair, for its own pop-up. */
    val pairing: StateFlow<PairAsk?> = _pairing.asStateFlow()

    private val _popups = MutableStateFlow(PushRules.popups(prefs.getString(KEY_POPUPS), System.currentTimeMillis()))
    val popups: StateFlow<Popups> = _popups.asStateFlow()

    private val _blocked = MutableStateFlow(readSet(KEY_BLOCKED))
    val blocked: StateFlow<Set<String>> = _blocked.asStateFlow()

    private val _always = MutableStateFlow(readSet(KEY_ALWAYS))
    val always: StateFlow<Set<String>> = _always.asStateFlow()

    private val _skipped = MutableStateFlow<Map<String, Set<Int>>>(emptyMap())

    /** The files of each waiting send left unticked, by the send's id. Every file starts ticked. */
    val skipped: StateFlow<Map<String, Set<Int>>> = _skipped.asStateFlow()

    private val _choosing = MutableStateFlow<String?>(null)

    /** The send being chosen from, which asks with the full dialog whatever the look is. */
    val choosing: StateFlow<String?> = _choosing.asStateFlow()

    /**
     * Held for every change to the waiting list and what goes with it.
     *
     * Bug identified here: the list was changed from the main thread (an answer), the IO pool (the
     * liveness check, a push arriving on the server's thread) and a broadcast (the notification),
     * each reading the list and writing it back. Two at once lost one of the changes, and the
     * check's plain HashMap of misses could be read while another thread wrote it.
     */
    private val lock = Any()
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var checking: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            // Sends left waiting by a Filet that was closed with them: each sender is still
            // showing "waiting for them to accept". It is told, once, before the file is written
            // again. A file of this phone's own rather than a setting: it is no setting, and it
            // must not travel in an export or a backup to another phone.
            val files = dev.niccc2007.filet.data.AppFiles(context)
            val left = PushRules.leftWaiting(files.readPushWaiting())
            for ((base, key, of) in left) tellEnd(base, key, of, OfferEnd.RESTARTED)
            // From here the file follows the list, its latest state only.
            _offers.collect { list ->
                files.writePushWaiting(PushRules.remembered(list))
            }
        }
    }

    // ── settings ──

    /** On, off for an hour (back on by itself), or off. Covers every phone, paired ones too. */
    fun setPopups(p: Popups) {
        val stored = when (p) {
            Popups.ON -> null
            Popups.OFF -> "off"
            Popups.OFF_HOUR -> "until:${System.currentTimeMillis() + HOUR_MS}"
        }
        prefs.putString(KEY_POPUPS, stored)
        _popups.value = p
        if (p == Popups.ON) _asking.value = _asking.value ?: _offers.value.firstOrNull()
    }

    /** Pop-ups are on now: an hour's Off that has run out reads as On. */
    fun popupsOn(): Boolean {
        val now = PushRules.popups(prefs.getString(KEY_POPUPS), System.currentTimeMillis())
        if (now != _popups.value) _popups.value = now
        return now == Popups.ON
    }

    /** When an hour's Off turns itself back on, for the Devices line. */
    fun popupsBackAt(): Long = prefs.getString(KEY_POPUPS)?.removePrefix("until:")?.toLongOrNull() ?: 0

    fun block(from: String, on: Boolean) {
        _blocked.value = if (on) _blocked.value + from else _blocked.value - from
        writeSet(KEY_BLOCKED, _blocked.value)
        if (on) _offers.value.filter { it.from == from }.forEach { end(it, OfferEnd.BLOCKED) }
    }

    fun setAlways(from: String, on: Boolean) {
        _always.value = if (on) _always.value + from else _always.value - from
        writeSet(KEY_ALWAYS, _always.value)
    }

    // ── from the network ──

    /**
     * A request to the inbox, from either server: `/api/push`, `/api/push/cancel`, `/api/pair`, or
     * Network check's `/api/reach`. Answers the JSON to send back, or null for a path that is not
     * the inbox's.
     */
    fun handle(path: String, body: JSONObject, address: String): JSONObject? = when (path) {
        "/api/push" -> JSONObject().put("answer", offer(body, address).name.lowercase())
        dev.niccc2007.filet.webdav.ReachBack.NEARBY_PATH -> JSONObject().put("dialled", reachBack(body, address))
        "/api/push/cancel" -> { cancel(body.optString("from"), body.optString("key")); JSONObject().put("ok", true) }
        "/api/pair" -> { askPair(body); JSONObject().put("ok", true) }
        else -> null
    }

    private fun offer(o: JSONObject, address: String): PushAnswer {
        val from = o.optString("from").take(80)
        val key = o.optString("key").take(40)
        val port = o.optInt("port")
        if (from.isEmpty() || key.isEmpty() || port !in 1..65535) return PushAnswer.BLOCKED
        val files = o.optJSONArray("files") ?: JSONArray()
        val list = (0 until minOf(files.length(), 500)).map { i ->
            val f = files.getJSONObject(i)
            PushFile(f.optString("name").take(200), f.optLong("size"), f.optBoolean("dir"))
        }
        if (list.isEmpty()) return PushAnswer.BLOCKED
        // The address is the one the request came from, never one the request names, so a push
        // can only send this phone to fetch from the phone that sent it.
        val token = PairedPeers.tokenFor(context, from)
        val paired = token != null && o.optString("proof") == PushRules.proof(token, key)
        val offer = PushOffer(from, o.optString("name").ifEmpty { from.removePrefix("Filet-") }.take(40), "http://" + NetHost.authority(address, port), key, list, System.currentTimeMillis(), paired)
        val answer = PushRules.answer(from in _blocked.value, from in _always.value, paired, popupsOn())
        ShareTrace.line { "push from ${offer.name}: ${list.size} file(s), answer=$answer, popupsOn=${popupsOn()}" }
        when (answer) {
            PushAnswer.BLOCKED -> log("Turned away a push from ${offer.name}", "blocked on the Share page")
            PushAnswer.ACCEPTED -> {
                // Told as an answer too, so the sending phone knows a word saying the taking is
                // done will follow, and holds its share for it. See FastEnd.waitsOn.
                tell(offer, declined = false, taken = list.size)
                fetch(offer.base, offer.key, offer.name, asked = list.size to list.size)
            }
            PushAnswer.ASK, PushAnswer.HELD -> {
                val replaced = synchronized(lock) {
                    val before = _offers.value
                    _offers.value = PushRules.arrive(before, offer)
                    val gone = before - _offers.value.toSet()
                    gone.forEach { misses.remove(it.id); _skipped.value = _skipped.value - it.id }
                    // A newer send from the phone already on screen takes its place there.
                    val shown = _asking.value
                    if (answer == PushAnswer.ASK && (shown == null || shown.from == offer.from)) _asking.value = offer
                    gone
                }
                // The same send pushed again is the same ask, and its sender is not told it ended.
                replaced.filter { it.id != offer.id }.forEach { tellEnd(it.base, it.key, it.files.size, OfferEnd.REPLACED) }
                keepChecking()
            }
        }
        return answer
    }

    private val reachGate = dev.niccc2007.filet.webdav.ReachBack.Gate()

    /**
     * Another phone's Network check asking whether it can be reached from here: dial the address
     * the request came from, never one it names. See ReachBack.
     */
    private fun reachBack(o: JSONObject, address: String): Boolean {
        val rb = dev.niccc2007.filet.webdav.ReachBack
        val ask = rb.parse(rb.form(o.optInt("port"), o.optString("token"))) ?: return false
        if (!reachGate.take()) return false
        val to = runCatching { java.net.InetAddress.getByName(address) }.getOrNull() ?: return false
        return rb.dial(to, ask)
    }

    private fun cancel(from: String, key: String) {
        _offers.value.firstOrNull { it.from == from && it.key == key }?.let { end(it, OfferEnd.WITHDRAWN) }
    }

    private fun askPair(o: JSONObject) {
        val from = o.optString("from").take(80)
        val token = o.optString("token").take(100)
        if (from.isEmpty() || token.length < 16 || from in _blocked.value) return
        val self = PairedPeers.serviceName(context)
        _pairing.value = PairAsk(from, o.optString("name").ifEmpty { from.removePrefix("Filet-") }.take(40), token, PairedPeers.shortCode(self, from, token))
    }

    // ── answers ──

    /**
     * The pop-up's Accept: the ticked files. Always accept is kept only for a paired phone. A send
     * already answered, from another surface or a second tap, is not answered again.
     */
    fun accept(offer: PushOffer, always: Boolean) {
        val take = PushRules.taken(offer.files.size, _skipped.value[offer.id].orEmpty())
        if (take.isEmpty()) {
            decline(offer)
            return
        }
        if (!drop(offer)) return
        if (always && offer.paired) setAlways(offer.from, true)
        tell(offer, declined = false, taken = take.size)
        fetch(
            offer.base, offer.key, offer.name,
            only = if (take.size == offer.files.size) null else take.map { offer.files[it].name },
            asked = take.size to offer.files.size,
        )
    }

    fun decline(offer: PushOffer) {
        end(offer, OfferEnd.DECLINED)
    }

    /**
     * The ask on send [id] closed without an answer, from any surface: the full dialog's
     * surroundings or Back, the card's close or swipe, the card over other apps, the notification
     * swiped away. What that does is [PushRules.dismiss]'s, and every surface calls this one place.
     */
    fun dismiss(id: String) {
        when (PushRules.dismiss(_offers.value, id, _choosing.value)) {
            Dismiss.BACK_TO_CARD -> doneChoosing()
            Dismiss.DECLINE -> _offers.value.firstOrNull { it.id == id }?.let { end(it, OfferEnd.DISMISSED) }
            Dismiss.NOTHING -> Unit
        }
    }

    /**
     * [offer] leaves the list unaccepted, for [why]: taken off once, and its sender told, unless
     * the sender took it back itself.
     */
    private fun end(offer: PushOffer, why: OfferEnd) {
        if (!drop(offer)) return
        if (why.told) tellEnd(offer.base, offer.key, offer.files.size, why)
        when (why) {
            OfferEnd.DECLINED, OfferEnd.DISMISSED -> log("Declined ${offer.title} from ${offer.name}")
            OfferEnd.RESTARTED, OfferEnd.WITHDRAWN, OfferEnd.BLOCKED, OfferEnd.REPLACED -> Unit
            OfferEnd.EXPIRED -> log("No answer to ${offer.title} from ${offer.name}", "it waited 10 minutes")
            OfferEnd.GONE -> log("${offer.name} stopped sharing ${offer.title}")
        }
    }

    /**
     * The sender of the push [key] at [base], told it ended unaccepted: a decline, with [why]'s
     * word beside it. Uses only what the constructor gave, because [init] calls it for the sends a
     * closed Filet left waiting.
     */
    private fun tellEnd(base: String, key: String, of: Int, why: OfferEnd) {
        val body = JSONObject()
            .put("from", PairedPeers.serviceName(context))
            .put("key", key)
            .put("answer", "declined")
            .put("taken", 0)
            .put("of", of)
        why.word?.let { body.put("why", it) }
        scope.launch(Dispatchers.IO) { runCatching { post("$base/api/push/answer", body) } }
    }

    /**
     * The answer, told to the phone that sent the push, so its row can say Declined or how many
     * were taken.
     *
     * Bug identified here: a decline went nowhere. The sending phone went on saying it was
     * waiting for an answer that had already been given, and a send taken in part read the same
     * as one taken whole. Best effort: a Filet too old to have the door ignores it, and its row
     * reads as it did.
     */
    private fun tell(offer: PushOffer, declined: Boolean, taken: Int) {
        val body = JSONObject()
            .put("from", PairedPeers.serviceName(context))
            .put("key", offer.key)
            .put("answer", if (declined) "declined" else "accepted")
            .put("taken", taken)
            .put("of", offer.files.size)
        scope.launch(Dispatchers.IO) { post("${offer.base}/api/push/answer", body) }
    }

    /**
     * The second telling, once the taking is over: [got] of the [taken] arrived (of [of] in the
     * share), or it [stopped] early. The sending phone's row ends on it. Best effort, as [tell].
     */
    private fun tellLanded(base: String, key: String, taken: Int, of: Int, got: Int, stopped: Boolean) {
        val body = JSONObject()
            .put("from", PairedPeers.serviceName(context))
            .put("key", key)
            .put("answer", "received")
            .put("taken", taken)
            .put("of", of)
            .put("got", got)
            .put("stopped", stopped)
        scope.launch(Dispatchers.IO) { runCatching { post("$base/api/push/answer", body) } }
    }

    /** Ticks or unticks file [index] of [offer]. */
    fun toggle(offer: PushOffer, index: Int) {
        if (index !in offer.files.indices) return
        val now = _skipped.value[offer.id].orEmpty()
        _skipped.value = _skipped.value + (offer.id to if (index in now) now - index else now + index)
    }

    /**
     * The full dialog on the send [id], to choose its files: from the card's Choose or the
     * notification's. The card has room for three tiles; the dialog has every file.
     */
    fun choose(id: String) {
        val offer = _offers.value.firstOrNull { it.id == id } ?: return
        _choosing.value = id
        _asking.value = offer
    }

    /** The dialog opened to choose closed: the send asks with its own look again. */
    fun doneChoosing() {
        _choosing.value = null
    }

    /** A held push's row on the Share page, tapped: the pop-up for it. */
    fun show(offer: PushOffer) {
        if (_offers.value.none { it.id == offer.id }) return
        _asking.value = offer
    }

    fun answerPair(ask: PairAsk, ok: Boolean) {
        if (ok) PairedPeers.remember(context, ask.from, ask.name, ask.token)
        _pairing.value = null
    }

    /**
     * Takes [offer] off the list, once: false when it had left already, so whoever asked does not
     * answer it a second time. Two surfaces show the same ask (the card and the notification) and
     * a tap can land twice; the sender is told one answer.
     */
    private fun drop(offer: PushOffer): Boolean = synchronized(lock) {
        if (_offers.value.none { it.id == offer.id }) return false
        _offers.value = _offers.value.filterNot { it.id == offer.id }
        misses.remove(offer.id)
        _skipped.value = _skipped.value - offer.id
        if (_choosing.value == offer.id) _choosing.value = null
        if (_asking.value?.id == offer.id) _asking.value = if (popupsOn()) PushRules.next(_offers.value) else null
        true
    }

    /**
     * A waiting push leaves within about 30 s of its sender cancelling, leaving the Wi-Fi or
     * closing Filet (two missed checks), and after ten minutes at the latest. Its sender is told
     * either way ([OfferEnd.EXPIRED], [OfferEnd.GONE]).
     */
    private fun keepChecking() {
        synchronized(lock) {
            if (checking?.isActive == true) return
            checking = scope.launch(Dispatchers.IO) {
                while (isActive && _offers.value.isNotEmpty()) {
                    delay(PushRules.CHECK_MS)
                    val now = System.currentTimeMillis()
                    for (o in _offers.value) {
                        // knock before downloading
                        val alive = runCatching { get("${o.base}/api/fast?k=${enc(o.key)}").first == 200 }.getOrDefault(false)
                        val m = if (alive) 0 else (misses[o.id] ?: 0) + 1
                        val why = PushRules.ended(o.at, now, m)
                        if (why != null) end(o, why)
                        else if (_offers.value.any { it.id == o.id }) misses[o.id] = m
                    }
                }
            }
        }
    }

    // ── fetching ──

    private val fetching = InFlight<String>()

    /**
     * Fetch what a fast share at [base] with [key] offers into Filet/Received, as one Activity job:
     * from an accepted push, or from Filet's own scanner reading a fast share's QR. A folder
     * arrives as its zip.
     *
     * @param only the names of the files to take, when some were left unticked; null takes all.
     * @param asked for a push, how many were taken of how many offered, so a taking that fails
     *   before its first file still tells the sender how it ended; null for a scanned code.
     * @return false, having started nothing, when this share is already being fetched. A second
     *   copy of the same files is never what was meant - it was a repeated tap or a repeated scan.
     */
    fun fetch(base: String, key: String, fromName: String, only: List<String>? = null, asked: Pair<Int, Int>? = null): Boolean {
        val once = "$base|$key"
        if (!fetching.begin(once)) return false
        val l = ledger
        lateinit var job: Job
        job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var id = -1L
            // For the telling once it is over: how many were taken, of how many, and arrived.
            var taking = 0
            var share = 0
            var arrived = 0
            var keep: AutoCloseable? = null
            try {
                val (code, text) = get("$base/api/fast?k=${enc(key)}")
                if (code != 200) error("$fromName stopped sharing it")
                val m = JSONObject(text)
                val who = m.optString("device").ifEmpty { fromName }
                val arr = m.optJSONArray("files") ?: JSONArray()
                val all = (0 until arr.length()).map { arr.getJSONObject(it) }
                // The ticked files only, when some were left out. See PushRules.pick.
                val files = if (only == null) all else PushRules.pick(all.map { it.optString("name") }, only).map { all[it] }
                if (files.isEmpty()) error(if (only == null) "nothing is left in it" else "none of the chosen files are left in it")
                // A folder's zip is made as it goes, so its size isn't known: no bar, only the bytes so far.
                val total = if (files.any { it.optBoolean("dir") }) 0L else files.sumOf { it.optLong("size").coerceAtLeast(0) }
                val first = files.first().optString("name")
                runCatching { if (vfs.stat(received) == null) vfs.create(received, isDir = true) }
                // Every name chosen before the first byte, clear of what is there and of each other.
                val there = runCatching { vfs.list(received).map { it.name }.toHashSet() }.getOrElse { hashSetOf() }
                val targets = files.map { f ->
                    val name = f.optString("name") + if (f.optBoolean("dir")) ".zip" else ""
                    received.child(PushRules.landName(name) { it in there }.also { there += it })
                }
                id = l?.start(
                    title = if (files.size == 1) "Receiving $first" else "Receiving ${files.size} files",
                    subtitle = "from $who",
                    source = "Nearby",
                    cancel = job,
                    // One file opens where it is; several open the folder they landed in.
                    opened = (targets.singleOrNull() ?: received).toString(),
                    kind = JobKind.RECEIVED,
                    from = base,
                    to = received.toString(),
                    totalItems = files.size,
                ) ?: -1L
                // Every name is settled before the first byte, so the row knows what it makes
                // now: Open location selects them all where they land.
                if (id >= 0) l?.landed(id, received.toString(), targets.map { it.toString() to false })
                keep = dev.niccc2007.filet.transfer.TransferKeepAlive.of(context).hold(id)
                var done = 0L
                taking = files.size
                share = all.size
                files.forEachIndexed { i, f ->
                    val token = f.optString("token")
                    val dir = f.optBoolean("dir")
                    val target = targets[i]
                    val name = target.name
                    val url = if (dir) "$base/zd/${enc(token)}?k=${enc(key)}" else "$base/f/${enc(token)}?k=${enc(key)}"
                    // The bytes go to a part file and become the file only once they are all
                    // here. A dropped connection asks for the rest and appends (FetchResume); a
                    // receive that gives up or is stopped deletes the part, and the files that
                    // already arrived stay.
                    val part = received.child(".filet-part-" + java.lang.Long.toHexString(System.nanoTime()))
                    val got = Got()
                    try {
                        var tries = 0
                        var stuck = 0
                        while (true) {
                            tries++
                            val before = got.n
                            try {
                                pull(url, part, got, name) { n ->
                                    done += n
                                    if (id >= 0) l?.progress(id, if (total > 0) done.toFloat() / total else null, name, doneItems = i, doneBytes = done, totalBytes = total)
                                }
                                break
                            } catch (e: Throwable) {
                                stuck = if (got.n > before) 0 else stuck + 1
                                val next = if (tries >= FETCH_TRIES_MAX) RetryRule.Next.GiveUp
                                    else RetryRule.next(stuck.coerceAtLeast(1), e, FETCH_TRIES)
                                if (next !is RetryRule.Next.Again) throw e
                                if (id >= 0) l?.progress(id, if (total > 0) done.toFloat() / total else null, "$name: connection dropped, trying again", doneItems = i, doneBytes = done, totalBytes = total)
                                delay(next.afterMs)
                            }
                        }
                        vfs.rename(part, target.name)
                    } catch (e: Throwable) {
                        // cancelled halfway. clean up the crumbs
                        withContext(NonCancellable) { runCatching { vfs.delete(part) } }
                        throw e
                    }
                    // Bug identified here: a file written here reached the media index only as
                    // the row the storage layer makes when a file is created - no type, size 0 -
                    // so it showed in New files as 0 bytes and in no category, however often the
                    // category was refreshed. The upload route announced what it wrote; this one
                    // did not. Told once it is whole, as every other write Filet makes is.
                    dev.niccc2007.filet.FiletApp.graphOf(context).wrote(listOf(target))
                    arrived = i + 1
                }
                if (id >= 0) l?.finish(id, "Filet/Received")
                tellLanded(base, key, taking, share, arrived, stopped = false)
            } catch (e: Throwable) {
                val why = if (e is kotlinx.coroutines.CancellationException) "stopped" else e.message ?: "could not be fetched"
                if (id >= 0) l?.fail(id, why) else log("Could not fetch from $fromName", why)
                // Bug identified here: a taking that failed before its first file (the share gone,
                // nothing left in it, the folder not writable) told the sender nothing, and its row
                // stayed at "taking the files". A push knows what was asked for, so it is told.
                val told = if (taking > 0) taking to share else asked
                if (told != null && told.second > 0) tellLanded(base, key, told.first, told.second, arrived, stopped = true)
            } finally {
                keep?.close()
            }
        }
        // On completion rather than in a finally: a job cancelled before it starts never runs its
        // body, and the share would then count as fetching for as long as Filet lives.
        job.invokeOnCompletion { fetching.end(once) }
        job.start()
        return true
    }

    /** How many bytes of one file are in its part so far, across the tries. */
    private class Got {
        var n = 0L
    }

    /**
     * One try at one file: ask for what is missing from its [part] (the whole file when nothing
     * is), and write what comes back. [moved] hears every byte added, and a negative count when
     * the part starts over. A cancel cuts the connection at once (cutOnCancel), rather than at the
     * next read, which on a stalled connection never came.
     */
    private suspend fun pull(url: String, part: VPath, got: Got, name: String, moved: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 30_000
            setRequestProperty("X-Filet-Name", selfName())
            if (got.n > 0) setRequestProperty("Range", "bytes=${got.n}-")
        }
        cutOnCancel({ conn.disconnect() }) {
            try {
                val code = conn.responseCode
                val append = when (FetchResume.of(got.n, code, conn.getHeaderField("Content-Range"))) {
                    FetchResume.Start.APPEND -> true
                    FetchResume.Start.FROM_ZERO -> false
                    FetchResume.Start.RESTART -> {
                        moved(-got.n)
                        got.n = 0
                        throw RestartTransfer("$name: the other phone sent a different part; starting it again")
                    }
                    FetchResume.Start.FAIL -> throw HttpStatusException(code, "$name: $code")
                }
                if (!append && got.n > 0) {
                    moved(-got.n)
                    got.n = 0
                }
                val expected = conn.getHeaderField("Content-Length")?.toLongOrNull()
                val from = got.n
                conn.inputStream.use { input ->
                    vfs.openWrite(part, append = append).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got.n += n
                            moved(n.toLong())
                        }
                    }
                }
                // A connection that ends early without an error is a cut too, not a short file.
                if (expected != null && got.n - from < expected) {
                    throw java.io.EOFException("$name: the connection ended early")
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * What the fast share at [base] holds, asked of the sharing phone. Blocking; null when it has
     * stopped sharing, holds nothing, or cannot be reached.
     */
    fun peek(base: String, key: String): FastPeek? = runCatching {
        val (code, text) = get("$base/api/fast?k=${enc(key)}")
        if (code != 200) return null
        val m = JSONObject(text)
        val arr = m.optJSONArray("files") ?: JSONArray()
        val files = (0 until minOf(arr.length(), 500)).map { i ->
            val f = arr.getJSONObject(i)
            PushFile(f.optString("name").take(200), f.optLong("size"), f.optBoolean("dir"))
        }
        FastPeek(m.optString("device").take(40), files).takeIf { files.isNotEmpty() }
    }.getOrNull()

    private fun log(title: String, detail: String = "") {
        val l = ledger ?: return
        val id = l.start(title = title, subtitle = detail, source = "Nearby", kind = JobKind.OTHER)
        l.finish(id, detail)
    }

    private fun readSet(key: String): Set<String> = runCatching {
        val a = JSONArray(prefs.getString(key) ?: return emptySet())
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrElse { emptySet() }

    private fun writeSet(key: String, set: Set<String>) =
        prefs.putString(key, if (set.isEmpty()) null else JSONArray(set.sorted()).toString())

    companion object {
        const val KEY_POPUPS = "nearby.popups"
        const val KEY_BLOCKED = "nearby.blocked"
        const val KEY_ALWAYS = "nearby.alwaysAccept"
        private const val HOUR_MS = 60 * 60 * 1000L

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Tries per file in a row that get nowhere: the first and four more. See RetryRule. */
        private const val FETCH_TRIES = 5

        /** Tries per file in all, even when each one moves it forward. */
        private const val FETCH_TRIES_MAX = 20

        /** A GET's status and body, read whole: for the small JSON answers only. */
        fun get(url: String): Pair<Int, String> {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
            }
            return try {
                val code = conn.responseCode
                code to (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } finally {
                conn.disconnect()
            }
        }

        /** A POST of [body] as JSON; the answer's JSON, or null when the phone did not answer. */
        /** How a POST went: its reply, or which half of it failed. */
        sealed interface Posted {
            data class Reply(val json: JSONObject) : Posted
            /** The connection itself failed: nothing at that address took it. */
            data object Unreached : Posted
            /** Connected and sent; no reply that could be read came back. */
            data object Unanswered : Posted
        }

        /**
         * [post], telling a phone that was never reached from one that took the request and did
         * not reply in time - the second may well have acted on it.
         */
        fun postFor(url: String, body: JSONObject): Posted {
            val conn = runCatching {
                (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5_000
                    readTimeout = 8_000
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }.getOrElse { return Posted.Unreached }
            try {
                runCatching { conn.connect() }.onFailure { return Posted.Unreached }
                return runCatching {
                    conn.outputStream.use { it.write(body.toString().toByteArray()) }
                    Posted.Reply(JSONObject(conn.inputStream.bufferedReader().use { it.readText() }))
                }.getOrElse { Posted.Unanswered }
            } finally {
                conn.disconnect()
            }
        }

        fun post(url: String, body: JSONObject): JSONObject? = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
