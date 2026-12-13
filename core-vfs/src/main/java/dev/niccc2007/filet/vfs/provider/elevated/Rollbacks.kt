package dev.niccc2007.filet.vfs.provider.elevated

import android.content.Intent
import android.content.IntentSender
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import dev.niccc2007.filet.vfs.elevated.ElevatedWire
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android's rollbacks, inside the service ([ElevatedWire.Op.ROLLBACK]): an update installed with
 * `--enable-rollback` keeps the version before it and a snapshot of its data, and committing the
 * rollback puts both back. Android 12 has no shell command for the commit, so it is asked of the
 * rollback service directly, as the shell user (TEST_MANAGE_ROLLBACKS) or root.
 *
 * Checked on the phone this was built against (Android 12, a retail build): an update from version
 * 2 to 1 rolled back, and the file the app wrote before the update came back.
 */
internal object Rollbacks {

    fun run(sub: String, args: List<String>, root: Boolean): String = when (sub) {
        ElevatedWire.RollbackOp.LIST -> list().joinToString("\n")
        ElevatedWire.RollbackOp.COMMIT -> {
            val id = args.firstOrNull()?.toIntOrNull() ?: error("no rollback id")
            commit(id, root)
        }
        else -> "error: unknown $sub"
    }

    private fun manager(): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "rollback") as? IBinder ?: error("no rollback service")
        return Class.forName("android.content.rollback.IRollbackManager\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder) ?: error("no rollback manager")
    }

    private fun Any.call(name: String, vararg args: Any?): Any? {
        val m = javaClass.methods.firstOrNull { it.name == name && it.parameterCount == args.size }
            ?: error("$name is not on this phone")
        return try {
            m.invoke(this, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    /** One line per available rollback: id, package, the version code it goes from, and to. */
    private fun list(): List<String> {
        val slice = manager().call("getAvailableRollbacks") ?: return emptyList()
        val infos = slice.call("getList") as? List<*> ?: return emptyList()
        return infos.filterNotNull().flatMap { info ->
            val id = info.call("getRollbackId") as Int
            (info.call("getPackages") as? List<*>).orEmpty().filterNotNull().map { p ->
                val name = p.call("getPackageName") as String
                val from = (p.call("getVersionRolledBackFrom") as android.content.pm.VersionedPackage).longVersionCode
                val to = (p.call("getVersionRolledBackTo") as android.content.pm.VersionedPackage).longVersionCode
                "$id $name $from $to"
            }
        }
    }

    /**
     * Commit rollback [id] and wait for Android's answer. The answer comes to an IntentSender;
     * the one handed over is a plain Binder that reads the Intent out of the one call it gets
     * (IIntentSender.send: the interface, a code, then the Intent), so no hidden class is
     * implemented here.
     */
    private fun commit(id: Int, root: Boolean): String {
        val catcher = StatusCatcher()
        val senderIface = Class.forName("android.content.IIntentSender")
        val target = java.lang.reflect.Proxy.newProxyInstance(senderIface.classLoader, arrayOf(senderIface)) { self, method, args ->
            when (method.name) {
                "asBinder" -> catcher
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.firstOrNull()
                "toString" -> "filet rollback status"
                else -> null
            }
        }
        val sender = IntentSender::class.java.getConstructor(senderIface).newInstance(target)
        val empty = Class.forName("android.content.pm.ParceledListSlice")
            .getConstructor(List::class.java).newInstance(ArrayList<Any>())
        // The caller's package is checked against the caller's uid.
        manager().call("commitRollback", id, empty, if (root) "root" else "com.android.shell", sender)
        if (!catcher.done.await(120, TimeUnit.SECONDS)) return "error: Android didn't answer"
        return if (catcher.status == 0) "ok" else "error: " + (catcher.message ?: "status ${catcher.status}")
    }

    private class StatusCatcher : Binder() {
        val done = CountDownLatch(1)

        @Volatile var status = -1

        @Volatile var message: String? = null

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            runCatching {
                data.enforceInterface("android.content.IIntentSender")
                data.readInt()
                val intent = if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null
                status = intent?.getIntExtra("android.content.rollback.extra.STATUS", -1) ?: -1
                message = intent?.getStringExtra("android.content.rollback.extra.STATUS_MESSAGE")
            }
            done.countDown()
            return true
        }
    }
}
