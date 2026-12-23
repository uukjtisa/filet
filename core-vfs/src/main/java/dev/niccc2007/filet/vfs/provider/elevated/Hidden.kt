package dev.niccc2007.filet.vfs.provider.elevated

import android.os.IBinder

/** Android's own services, called by name from inside the service: none of them is in the SDK. */
internal object Hidden {

    /** The system service registered as [name], as its interface [iface]. */
    fun service(name: String, iface: String): Any {
        // grab the hidden thing. google hates this
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as? IBinder ?: error("no $name service")
        return Class.forName("$iface\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder) ?: error("no $name service")
    }

    /** The method [name] taking this many arguments; what it throws is thrown as it was. */
    fun call(on: Any, name: String, vararg args: Any?): Any? {
        val m = on.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == args.size }
            ?: error("$name is not on this phone")
        return try {
            m.invoke(on, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    fun has(on: Any, name: String, count: Int): Boolean = on.javaClass.methods.any { it.name == name && it.parameterCount == count }
}
