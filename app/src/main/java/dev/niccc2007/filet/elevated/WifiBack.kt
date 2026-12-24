package dev.niccc2007.filet.elevated

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.niccc2007.filet.FiletApp
import java.net.Inet4Address
import java.security.MessageDigest

/** The Wi-Fi the phone is on, for Elevated access's start over it. */
object WifiNow {
    /**
     * The Wi-Fi this phone has joined, or null. Every network is looked at, not the one in use:
     * a Wi-Fi with no internet, or one under a VPN, isn't the one in use and runs adb all the same.
     */
    fun network(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            // A VPN over Wi-Fi carries Wi-Fi's mark too.
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    /**
     * A mark that tells one Wi-Fi from the next without its name, which needs the location
     * permission: its router, its address range and its domain, hashed. Null when none can be read.
     */
    fun mark(context: Context, network: Network): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return mark(cm.getLinkProperties(network) ?: return null)
    }

    private fun mark(link: LinkProperties): String? {
        val router = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val own = link.linkAddresses.firstOrNull { it.address is Inet4Address }
        val dhcp = if (android.os.Build.VERSION.SDK_INT >= 30) link.dhcpServerAddress?.hostAddress else null
        return markOf(router, dhcp, own?.prefixLength, link.domains)
    }

    /** Pure half of [mark]. */
    fun markOf(router: String?, dhcp: String?, prefix: Int?, domains: String?): String? {
        if (router == null && dhcp == null) return null
        val all = listOf(router, dhcp, prefix, domains).joinToString("|") { it?.toString().orEmpty() }
        return MessageDigest.getInstance("SHA-256").digest(all.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    /** [mark] added to the kept list [seen], newest first and at most [MOST]. */
    fun remember(seen: String?, mark: String): String =
        (listOf(mark) + seen.orEmpty().split(',').filter { it.isNotBlank() && it != mark }).take(MOST).joinToString(",")

    /** Whether [mark] is in [seen]; null while nothing has been noted, or this Wi-Fi can't be told. */
    fun known(seen: String?, mark: String?): Boolean? {
        val list = seen.orEmpty().split(',').filter { it.isNotBlank() }
        return if (list.isEmpty() || mark == null) null else mark in list
    }

    private const val MOST = 20
}

/**
 * Waiting for a Wi-Fi to start Elevated access again on, after a start that one could have helped.
 *
 * Two waits for one thing. A network callback answers at once while Filet's process lives; a
 * WorkManager job with the same condition covers the process being gone, since an unplugged phone in
 * a pocket is exactly when Android ends it. Whichever is first starts it, and the other finds it
 * running or starting and does nothing.
 */
internal class WifiBack(private val app: Context, private val arrived: (Network) -> Unit) {
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** Registered anew each time: Android then names the Wi-Fi the phone is on already, so one that came meanwhile isn't missed. */
    @Synchronized
    fun watch() {
        if (WifiNow.network(app) == null) enqueue()
        unregister()
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val c = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = arrived(network)
        }
        if (runCatching { cm.registerNetworkCallback(request(), c) }.isSuccess) callback = c
    }

    /**
     * No longer waiting. The job is taken back only when it is [called] off: a start stops the waiting,
     * and one the job itself began would end the very job that keeps the process alive for it. Left
     * alone it runs once, finds nothing to do and is gone.
     */
    @Synchronized
    fun stop(called: Boolean) {
        if (called) runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK) }
        unregister()
    }

    private fun unregister() {
        val c = callback ?: return
        callback = null
        runCatching { app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(c) }
    }

    /** Only with no Wi-Fi now: with one, the job would run at once and fail as the start just did. */
    private fun enqueue() {
        val on = Constraints.Builder().setRequiredNetworkRequest(request(), NetworkType.CONNECTED).build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WifiBackWorker>().setConstraints(on).build())
        }
    }

    private fun request() = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()

    private companion object {
        const val WORK = "filet.elevated.wifi"
    }
}

/** The Wi-Fi came back with Filet's process gone: start it again, and stay until that is over. */
class WifiBackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val net = WifiNow.network(applicationContext) ?: return Result.success()
        // woken up to flip one switch
        runCatching { FiletApp.graphOf(applicationContext).elevated.wifiArrived(net, waited = true)?.join() }
        return Result.success()
    }
}
