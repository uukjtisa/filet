package dev.niccc2007.filet.remotes

import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetConnectionJson
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetConnectionStoreTest {
    private val seal = { s: String -> if (s.isEmpty()) "" else "sealed:$s" }
    private val open: (String) -> String? = { s -> s.removePrefix("sealed:") }
    private val keyStoreDown: (String) -> String? = { s -> if (s.isEmpty()) "" else null }
    private val sealsNothing = { _: String -> "" }

    private fun remote(id: String, password: String = "hush", label: String = id) =
        NetConnection(id = id, protocol = NetProtocol.SMB, label = label, host = "nas", port = 445, user = "me", password = password)

    private fun stored(vararg c: NetConnection) = NetConnectionJson.store(null, c.toList(), seal, open)

    private fun read(raw: String) = JSONArray(raw).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test
    fun `a remote of a kind this version doesn't know outlives every save`() {
        val newer = """{"id":"n9","protocol":"NFS","label":"Attic","host":"attic","password":"sealed:x","novel":7}"""
        val raw = JSONArray(stored(remote("n1"))).put(JSONObject(newer)).toString()
        val now = read(raw).mapNotNull { NetConnectionJson.decode(it, open) }
        assertEquals(listOf("n1"), now.map { it.id })
        val saved = read(NetConnectionJson.store(raw, now + remote("n2"), seal, open))
        assertEquals(listOf("n1", "n2", "n9"), saved.map { it.getString("id") })
        assertEquals(JSONObject(newer).toString(), saved.last().toString())
    }

    /** Reads the list as Filet does, then saves it with a key store of its own. */
    private fun saved(
        raw: String,
        readWith: (String) -> String?,
        sealWith: (String) -> String,
        openWith: (String) -> String?,
        change: (NetConnection) -> NetConnection = { it },
    ): List<JSONObject> = read(NetConnectionJson.store(raw, read(raw).mapNotNull { NetConnectionJson.decode(it, readWith) }.map(change), sealWith, openWith))

    @Test
    fun `no password is lost however the key store fails during a save`() {
        val raw = stored(remote("n1"), remote("n2"))
        val used = { c: NetConnection -> if (c.id == "n1") c.copy(lastUsedAt = 5) else c }
        for (reads in listOf(open, keyStoreDown)) for (seals in listOf(seal, sealsNothing)) for (opens in listOf(open, keyStoreDown)) {
            val saved = saved(raw, reads, seals, opens, used)
            assertEquals(listOf("sealed:hush", "sealed:hush"), saved.map { it.getString("password") })
            assertEquals(5L, saved.first().getLong("lastUsedAt"))
        }
    }

    @Test
    fun `a remote read while the key store failed keeps its password when it is saved later`() {
        val raw = stored(remote("n1"), remote("n2"))
        val held = NetConnectionJson.decode(read(raw).first(), keyStoreDown)!!
        // By now everybody else reads it fine, as the save itself does.
        val rest = read(raw).drop(1).mapNotNull { NetConnectionJson.decode(it, open) }
        val saved = read(NetConnectionJson.store(raw, rest + held.copy(lastGood = "10.0.0.2"), seal, open))
        assertEquals(listOf("sealed:hush", "sealed:hush"), saved.map { it.getString("password") })
        val typed = read(NetConnectionJson.store(raw, rest + held.copy(password = "new"), seal, open))
        assertEquals("sealed:new", typed.last().getString("password"))
    }

    @Test
    fun `an edit that couldn't be sealed leaves the password there was`() {
        val saved = saved(stored(remote("n1")), open, sealsNothing, open) { it.copy(password = "new") }
        assertEquals("sealed:hush", saved.single().getString("password"))
    }

    @Test
    fun `what a newer Filet wrote about a remote this one can read is kept too`() {
        val raw = JSONArray().put(read(stored(remote("n1"))).single().put("novel", 7)).toString()
        assertEquals(7, saved(raw, open, seal, open) { it.copy(label = "x") }.single().getInt("novel"))
    }

    @Test
    fun `an edited password is the one saved, and a cleared one is cleared`() {
        val raw = stored(remote("n1"), remote("n2"))
        val saved = read(NetConnectionJson.store(raw, listOf(remote("n1", "new"), remote("n2", "")), seal, open))
        assertEquals(listOf("sealed:new", ""), saved.map { it.getString("password") })
    }

    @Test
    fun `a removed remote is removed`() {
        val raw = stored(remote("n1"), remote("n2"))
        assertEquals(listOf("n2"), read(NetConnectionJson.store(raw, listOf(remote("n2")), seal, open)).map { it.getString("id") })
    }

    @Test
    fun `a list that can't be read is known as one`() {
        assertTrue(NetConnectionJson.readable(stored(remote("n1"))))
        assertFalse(NetConnectionJson.readable("[{\"id\":"))
    }
}
