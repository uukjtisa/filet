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
    private val open = { s: String -> s.removePrefix("sealed:") }
    private val keyStoreDown = { _: String -> "" }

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

    @Test
    fun `a key store that fails for a moment costs no password`() {
        val raw = stored(remote("n1"), remote("n2"))
        val now = read(raw).mapNotNull { NetConnectionJson.decode(it, keyStoreDown) }
        assertEquals("", now.first().password)
        // Opening one writes when it was last used, with the store still down.
        val saved = read(NetConnectionJson.store(raw, now.map { if (it.id == "n1") it.copy(lastUsedAt = 5) else it }, keyStoreDown, keyStoreDown))
        assertEquals(listOf("sealed:hush", "sealed:hush"), saved.map { it.getString("password") })
        assertEquals(5L, saved.first().getLong("lastUsedAt"))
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
