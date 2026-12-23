package dev.niccc2007.filet.clash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.Notifications
import dev.niccc2007.filet.R
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.ops.ClashAsker
import dev.niccc2007.filet.ops.ClashItem
import dev.niccc2007.filet.ops.ClashQuestion
import dev.niccc2007.filet.ops.ClashReply
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Where a copy or a move asks about a name that is taken (hub 1ae1015f1c3b5873). One question at a
 * time: a second job meeting a clash waits for the first to be answered. [ClashPrompt] draws it; while
 * Filet is away the copy's question is also in the shade, answered from its buttons.
 *
 * Nothing drawn means no answer: a copy with no window to ask in keeps both, as every copy did before.
 */
object ClashGate : ClashAsker {
    class Pending(val q: ClashQuestion, internal val answer: CompletableDeferred<ClashReply?>)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** X on the dialogue: the question waits in Activity until Show brings it back. */
    private val _hidden = MutableStateFlow(false)
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    private val drawn = AtomicInteger()

    /** The application, for the shade's notice; set once by FiletApp. */
    @Volatile
    var app: Context? = null

    /** Whether Filet is on screen (MainActivity's onStart and onStop). */
    @Volatile
    var onScreen = false
        set(value) {
            field = value
            val p = _pending.value
            val ctx = app
            if (p != null && ctx != null) if (value) ClashNotice.cancel(ctx) else ClashNotice.show(ctx, p.q)
        }

    override suspend fun ask(q: ClashQuestion): ClashReply? {
        if (drawn.get() == 0) return null
        val answer = CompletableDeferred<ClashReply?>()
        val mine = Pending(q, answer)
        while (true) {
            val up = _pending.value ?: if (_pending.compareAndSet(null, mine)) break else continue
            // Another job's question is up: this one waits its turn. Always completed, in that job's finally.
            up.answer.await()
        }
        _hidden.value = false
        app?.let { if (!onScreen) ClashNotice.show(it, q) }
        return try {
            answer.await()
        } finally {
            withContext(NonCancellable) {
                if (!answer.isCompleted) answer.complete(null)
                _pending.compareAndSet(mine, null)
                app?.let { ClashNotice.cancel(it) }
            }
        }
    }

    fun answer(reply: ClashReply?) {
        val up = _pending.value ?: return
        up.answer.complete(reply)
        _pending.compareAndSet(up, null)
    }

    fun hide() {
        _hidden.value = true
    }

    /** Bring back the question [job] is waiting on; false when it waits on none. */
    fun show(job: Long): Boolean {
        if (_pending.value?.q?.job != job) return false
        _hidden.value = false
        return true
    }

    internal fun attach() = drawn.incrementAndGet()
    internal fun detach() = drawn.decrementAndGet()
}

/** The question in the shade while Filet is away: Skip, Replace, Keep both, and a tap opens the dialogue. */
object ClashNotice {
    private const val CHANNEL = "filet.clash"
    const val ACTION = "dev.niccc2007.filet.clash.ANSWER"
    const val EXTRA_CHOICE = "choice"
    const val EXTRA_JOB = "job"

    fun show(context: Context, q: ClashQuestion) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Copy questions", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A copy or move waiting because a name is taken."
                },
            )
        }
        val item = q.items.getOrNull(q.at) ?: return
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${ClashWords.doing(q)} paused: a name is taken")
            .setContentText(ClashWords.notice(item.there.path.name, q.into.name, q.at, q.items.size))
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(action(context, q.job, CollisionChoice.SKIP, 1))
            .addAction(action(context, q.job, CollisionChoice.OVERWRITE, 2))
            .addAction(action(context, q.job, CollisionChoice.KEEP_BOTH, 3))
            .build()
        // two files fighting. tell somebody
        runCatching { manager.notify(Notifications.CLASH, n) }
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(Notifications.CLASH) }
    }

    private fun action(context: Context, job: Long, c: CollisionChoice, code: Int): Notification.Action {
        val intent = Intent(context, ClashAnswer::class.java).setAction(ACTION).putExtra(EXTRA_CHOICE, c.name).putExtra(EXTRA_JOB, job)
        val pending = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null as android.graphics.drawable.Icon?, dev.niccc2007.filet.browser.collisionLabel(c), pending).build()
    }
}

/** The shade's Skip, Replace and Keep both: for the one name asked about, and only while it is still asked. */
class ClashAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ClashNotice.ACTION) return
        // unknown answer. acting like nothing happened
        val choice = runCatching { CollisionChoice.valueOf(intent.getStringExtra(ClashNotice.EXTRA_CHOICE).orEmpty()) }.getOrNull() ?: return
        if (ClashGate.pending.value?.q?.job != intent.getLongExtra(ClashNotice.EXTRA_JOB, -1L)) return
        ClashGate.answer(ClashReply.One(choice, forAll = false))
    }
}

/** The words of the question, kept pure for their test. */
object ClashWords {
    fun doing(kind: JobKind) = if (kind == JobKind.MOVE) "Moving" else "Copying"

    fun doing(q: ClashQuestion) = q.doing ?: doing(q.kind)

    /** Where the item being put there is: its own folder, or the job's source (the Bin). */
    fun from(q: ClashQuestion, item: ClashItem) = "from " + (q.source ?: item.from.path.parent?.name.orEmpty())

    fun title(name: String, folder: String) = "$name is in $folder already"

    /** "1 of 12 names taken · Copying 40 items", or the merge it is part of. */
    fun sub(doing: String, at: Int, of: Int, count: Int, merging: String?): String {
        val where = if (of > 1) "${at + 1} of $of names taken · " else ""
        val what = if (merging != null) "$doing $merging into $merging" else "$doing $count item${if (count == 1) "" else "s"}"
        return where + what
    }

    fun many(taken: Int, folder: String) = "$taken names are taken in $folder"

    fun notice(name: String, folder: String, at: Int, of: Int) =
        title(name, folder) + if (of > 1) " · ${at + 1} of $of" else ""
}
