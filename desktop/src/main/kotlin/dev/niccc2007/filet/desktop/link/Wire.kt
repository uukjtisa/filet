package dev.niccc2007.filet.desktop.link

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InvalidClassException
import java.io.ObjectInputFilter
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.security.MessageDigest

/**
 * What the small process and the window say to each other, over a socket on the loopback address.
 *
 * The two always come from one install (the small process starts the window, and [hello] carries the
 * build), so values travel as Java serialization writes them: no second description of every type to
 * keep in step. Two things keep that safe. Nothing is read as an object until the other end has shown
 * the token, which only the process that was started holds; and [filter] refuses every class that is
 * not the tool's own data, a plain Kotlin or Java value, or a collection of them.
 */
internal object Wire {

    sealed interface Said : Serializable

    /** A value the window shows, by name, each time it changes. */
    data class Value(val name: String, val value: Any?) : Said

    /** The window asks for [name] to be done. */
    data class Call(val id: Long, val name: String, val args: List<Any?>) : Said

    /** [Call] [id] is done: what it gave back, or why it could not be. */
    data class Done(val id: Long, val value: Any?, val failed: String? = null) : Said

    /** Larger than any state by far; a length past it is not ours. */
    private const val MOST = 16 * 1024 * 1024
    private const val HELLO_MOST = 512

    /** The first thing sent, and the only one before the token is checked: plain text. */
    fun hello(token: String, build: String): ByteArray = "FDNT $token $build".toByteArray()

    /** Compared in constant time, so how long a wrong token takes says nothing about it. */
    fun welcome(said: ByteArray, token: String, build: String): Boolean = MessageDigest.isEqual(said, hello(token, build))

    fun writeRaw(out: DataOutputStream, bytes: ByteArray) {
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    fun readHello(from: DataInputStream): ByteArray = readRaw(from, HELLO_MOST)

    private fun readRaw(from: DataInputStream, most: Int): ByteArray {
        val n = from.readInt()
        // a message of two gigabytes. from my own app. no
        if (n !in 1..most) throw IOException("a message of $n bytes")
        return ByteArray(n).also(from::readFully)
    }

    fun write(out: DataOutputStream, said: Said) {
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { it.writeObject(said) }
        writeRaw(out, bytes.toByteArray())
    }

    fun read(from: DataInputStream): Said {
        val bytes = readRaw(from, MOST)
        val o = ObjectInputStream(ByteArrayInputStream(bytes))
        o.objectInputFilter = filter
        return o.readObject() as? Said ?: throw InvalidClassException("not a message")
    }

    private val PLAIN = listOf("java.lang.", "kotlin.collections.", "kotlin.Pair", "kotlin.Unit", "java.util.")
    private val REFUSED = listOf("java.lang.reflect.", "java.lang.invoke.", "java.lang.Process", "java.util.concurrent.", "java.util.logging.")

    val filter = ObjectInputFilter { info ->
        var c = info.serialClass() ?: return@ObjectInputFilter ObjectInputFilter.Status.UNDECIDED
        while (c.isArray) c = c.componentType
        val n = c.name
        val ours = c.isPrimitive || n.startsWith("dev.niccc2007.filet.desktop.") ||
            (PLAIN.any(n::startsWith) && REFUSED.none(n::startsWith))
        if (ours) ObjectInputFilter.Status.ALLOWED else ObjectInputFilter.Status.REJECTED
    }
}
