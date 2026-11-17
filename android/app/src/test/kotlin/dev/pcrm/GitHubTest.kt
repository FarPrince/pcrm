package dev.pcrm

import com.sun.net.httpserver.HttpServer
import dev.pcrm.data.GitHubApi
import dev.pcrm.data.Op
import dev.pcrm.data.SyncCrypto
import dev.pcrm.data.SyncState
import dev.pcrm.data.WrongPassphrase
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Base64

class GitHubTest {
    private val key = SyncCrypto.masterKey("correct horse battery", "Someone/Sync")

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun sealedFilesOpenAndTamperingIsNoticed() {
        val text = "{\"ts\":1,\"dev\":\"phone-a1b2\",\"id\":\"p:x\",\"f\":{\"note\":\"h\u00e9llo\"}}\n".repeat(50).toByteArray()
        val blob = SyncCrypto.seal(key, text)
        assertArrayEquals(text, SyncCrypto.open(key, blob))
        assertFalse(String(blob, Charsets.ISO_8859_1).contains("phone"))
        assertEquals("the repository name is not case sensitive", key.toList(), SyncCrypto.masterKey("correct horse battery", "someone/sync").toList())
        assertThrows(WrongPassphrase::class.java) { SyncCrypto.open(SyncCrypto.masterKey("wrong", "someone/sync"), blob) }
        blob[20] = (blob[20] + 1).toByte()
        assertThrows(WrongPassphrase::class.java) { SyncCrypto.open(key, blob) }
    }

    /** A file made by desktop/pcrm_desktop.py (seal with the same passphrase and repository) opens here. */
    @Test
    fun opensAFileMadeOnTheComputer() {
        val blob = hex(DESKTOP_VECTOR)
        assertEquals("{\"ts\":5,\"dev\":\"desktop\",\"id\":\"p:x\",\"f\":{\"note\":\"from the computer\"}}\n", String(SyncCrypto.open(key, blob)))
    }

    @Test
    fun snapshotRebuildsTheSameState() {
        val a = SyncState()
        a.apply(Op(5, "phone-a", "p:x", mapOf("note" to "one", "tier" to "t1")))
        a.apply(Op(9, "desktop", "p:x", mapOf("note" to "two")))
        a.apply(Op(7, "phone-a", "i:y", mapOf("at" to 3L)))
        a.apply(Op(8, "desktop", "i:y", del = true))
        val b = SyncState()
        a.snapshot().shuffled().forEach { b.apply(Op.parse(it.toJson())!!) }
        assertEquals(a.entities.mapValues { it.value.toJson() }, b.entities.mapValues { it.value.toJson() })
    }

    @Test
    fun listsReadsAndCreatesFiles() {
        val files = LinkedHashMap<String, ByteArray>()
        var conflicts = 1
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val path = x.requestURI.toString()
            fun send(code: Int, body: ByteArray) {
                x.sendResponseHeaders(code, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            when {
                x.requestHeaders.getFirst("Authorization") != "Bearer tok" -> send(401, "{}".toByteArray())
                path == "/repos/o/r" -> send(200, "{\"default_branch\":\"main\"}".toByteArray())
                path == "/repos/o/r/git/trees/main?recursive=1" -> {
                    val tree = JSONArray()
                    tree.put(JSONObject().put("path", "README.md").put("type", "blob").put("sha", "0"))
                    tree.put(JSONObject().put("path", "changes").put("type", "tree").put("sha", "1"))
                    files.keys.forEachIndexed { i, p -> tree.put(JSONObject().put("path", p).put("type", "blob").put("sha", "s$i")) }
                    send(200, JSONObject().put("tree", tree).toString().toByteArray())
                }
                path.startsWith("/repos/o/r/git/blobs/s") -> send(200, files.values.elementAt(path.substringAfterLast('s').toInt()))
                x.requestMethod == "PUT" && path.startsWith("/repos/o/r/contents/") -> {
                    val body = JSONObject(String(x.requestBody.readBytes()))
                    if (conflicts-- > 0) send(409, "{\"message\":\"is at 1 but expected 2\"}".toByteArray())
                    else {
                        files[path.removePrefix("/repos/o/r/contents/")] = Base64.getDecoder().decode(body.getString("content"))
                        send(201, "{}".toByteArray())
                    }
                }
                else -> send(404, "{}".toByteArray())
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val api = GitHubApi("o/r", "tok", base)
            assertEquals(emptyList<Any>(), api.list())
            api.create("changes/phone-a1b2/1-abc.bin", SyncCrypto.seal(key, "line\n".toByteArray()))
            val listed = api.list()
            assertEquals(listOf("changes/phone-a1b2/1-abc.bin"), listed.map { it.path })
            assertEquals("line\n", String(SyncCrypto.open(key, api.read(listed[0]))))
            val e = assertThrows(dev.pcrm.data.GitHubError::class.java) { GitHubApi("o/r", "bad", base).list() }
            assertEquals(401, e.code)
        } finally {
            server.stop(0)
        }
    }

    companion object {
        const val DESKTOP_VECTOR = "5043524d31be6c4f0d255e45f27e69a7fdacdea099eb1e702b1288c0a0456aae1179de50e8b49f64fdb2195ffffebf2a13b8a5b758eb959ebabf512140acd07384ce08735ad4cd312235427ed5597f77b02e82d0da4303c75a51e269edddd6974ea217f83ca7372acc2381548e33b0fee1d96b0688"
    }
}
