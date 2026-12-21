package dev.pcrm.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption of the change files that go to GitHub. desktop/pcrm_desktop.py does the same; keep the two in step.
 *
 * Master key: PBKDF2-HMAC-SHA256(passphrase, SHA-256("pcrm-sync:" + repo), 600 000 rounds) gives 64 bytes;
 * the first 32 encrypt, the last 32 authenticate.
 * A file is "PCRM1" + 8 random bytes + AES-256-CTR(zlib(lines)) + HMAC-SHA256 over everything before it.
 * The AES key and counter for one file are PBKDF2-HMAC-SHA256(hex of the encryption key, the 8 bytes, 1 round),
 * 48 bytes, which is what `openssl enc -pbkdf2 -iter 1 -md sha256` derives on the computer.
 */
object SyncCrypto {
    private val MAGIC = "PCRM1".toByteArray()
    private const val ROUNDS = 600_000

    fun masterKey(passphrase: String, repo: String): ByteArray {
        val salt = MessageDigest.getInstance("SHA-256").digest("pcrm-sync:${repo.lowercase()}".toByteArray())
        val spec = PBEKeySpec(Normalizer.normalize(passphrase, Normalizer.Form.NFC).toCharArray(), salt, ROUNDS, 512)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { mac.update(it) }
        return mac.doFinal()
    }

    private fun ctr(master: ByteArray, salt: ByteArray, data: ByteArray): ByteArray {
        val password = master.copyOfRange(0, 32).joinToString("") { "%02x".format(it) }.toByteArray()
        // One round of PBKDF2 is HMAC(password, salt + block number) per 32-byte block.
        val keyIv = hmac(password, salt, byteArrayOf(0, 0, 0, 1)) + hmac(password, salt, byteArrayOf(0, 0, 0, 2))
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyIv, 0, 32, "AES"), IvParameterSpec(keyIv, 32, 16))
        return cipher.doFinal(data)
    }

    fun seal(master: ByteArray, plain: ByteArray, salt: ByteArray = ByteArray(8).also { SecureRandom().nextBytes(it) }): ByteArray {
        val packed = ByteArrayOutputStream()
        val deflater = Deflater(9)
        deflater.setInput(plain)
        deflater.finish()
        val buf = ByteArray(8192)
        while (!deflater.finished()) packed.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        val head = MAGIC + salt + ctr(master, salt, packed.toByteArray())
        return head + hmac(master.copyOfRange(32, 64), head)
    }

    /** The lines inside a file, or an exception if the passphrase is wrong or the file was altered. */
    fun open(master: ByteArray, blob: ByteArray): ByteArray {
        if (blob.size < MAGIC.size + 8 + 32 || !blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw IllegalArgumentException("Not a PCRM sync file")
        val head = blob.copyOfRange(0, blob.size - 32)
        val tag = blob.copyOfRange(blob.size - 32, blob.size)
        if (!MessageDigest.isEqual(tag, hmac(master.copyOfRange(32, 64), head))) throw WrongPassphrase()
        val salt = head.copyOfRange(MAGIC.size, MAGIC.size + 8)
        val packed = ctr(master, salt, head.copyOfRange(MAGIC.size + 8, head.size))
        val inflater = Inflater()
        inflater.setInput(packed)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
        }
        inflater.end()
        return out.toByteArray()
    }
}

class WrongPassphrase : Exception("The passphrase does not match the one the files on GitHub were encrypted with.")

class GitHubError(val code: Int, message: String) : Exception(message)

data class RemoteFile(val path: String, val sha: String)

/** The few GitHub REST calls sync needs. [repo] is "owner/name". */
class GitHubApi(private val repo: String, private val token: String, private val base: String = "https://api.github.com") {
    private var branch: String? = null

    private fun call(method: String, path: String, body: String? = null, raw: Boolean = false, absolute: Boolean = false): Pair<Int, ByteArray> {
        val c = URL(if (absolute) "$base$path" else "$base/repos/$repo$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", if (raw) "application/vnd.github.raw+json" else "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "pcrm-sync")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val bytes = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            return code to bytes
        } finally {
            c.disconnect()
        }
    }

    private fun fail(code: Int, bytes: ByteArray): Nothing {
        val said = runCatching { JSONObject(String(bytes)).optString("message") }.getOrNull().orEmpty()
        throw GitHubError(
            code,
            when (code) {
                401 -> "GitHub did not accept the access token. It may have expired."
                403 -> "GitHub refused: the token needs read and write access to this repository's contents. $said".trim()
                404 -> "GitHub cannot find $repo with this token. Check the name and that the token covers this repository."
                else -> "GitHub answered $code. $said".trim()
            },
        )
    }

    /** The repository's main branch; also proves the token can see the repository. */
    fun defaultBranch(): String = branch ?: run {
        val (code, bytes) = call("GET", "")
        if (code != 200) fail(code, bytes)
        JSONObject(String(bytes)).getString("default_branch").also { branch = it }
    }

    /** Every change file in the repository: changes/<device>/<name>.bin. */
    fun list(): List<RemoteFile> {
        val (code, bytes) = call("GET", "/git/trees/${defaultBranch()}?recursive=1")
        if (code == 409 || code == 404) return emptyList() // a repository with nothing in it yet
        if (code != 200) fail(code, bytes)
        val tree = JSONObject(String(bytes)).getJSONArray("tree")
        return (0 until tree.length()).map { tree.getJSONObject(it) }
            .filter { it.optString("type") == "blob" && FILE.matches(it.getString("path")) }
            .map { RemoteFile(it.getString("path"), it.getString("sha")) }
    }

    fun read(file: RemoteFile): ByteArray {
        val (code, bytes) = call("GET", "/git/blobs/${file.sha}", raw = true)
        if (code != 200) fail(code, bytes)
        return bytes
    }

    /** Adds a new file. The branch may move between two devices' uploads, so a refused upload is tried again. */
    fun create(path: String, content: ByteArray) {
        val body = JSONObject().put("message", "sync").put("branch", defaultBranch())
            .put("content", Base64.getEncoder().encodeToString(content)).toString()
        var last = 0 to ByteArray(0)
        repeat(3) {
            last = call("PUT", "/contents/$path", body)
            if (last.first == 201 || last.first == 200) return
            if (last.first != 409) fail(last.first, last.second)
            Thread.sleep(700)
        }
        fail(last.first, last.second)
    }

    /** The main branch's commit and GraphQL id, or null while the repository has no commits. */
    private fun ref(): Pair<String, String>? {
        val (code, bytes) = call("GET", "/git/ref/heads/${defaultBranch()}")
        if (code == 404 || code == 409) return null
        if (code != 200) fail(code, bytes)
        val o = JSONObject(String(bytes))
        return o.getJSONObject("object").getString("sha") to o.getString("node_id")
    }

    /** The commit the main branch points at, or null while the repository has no commits. */
    fun head(): String? = ref()?.first

    private fun post(path: String, body: JSONObject): JSONObject {
        val (code, bytes) = call("POST", path, body.toString())
        if (code != 201) fail(code, bytes)
        return JSONObject(String(bytes))
    }

    /**
     * Replaces every change file as of commit [expected] with the one file [name], and drops the old history: the
     * branch is pointed at a new commit with no parent. Anything else in the repository, such as its README, stays.
     * Returns false, having changed nothing, if the branch has moved on from [expected] because another device
     * uploaded meanwhile; the caller tries again another time. Needs the token's Contents write access.
     */
    fun replaceAll(expected: String, name: String, content: ByteArray): Boolean {
        val baseTree = run {
            val (code, bytes) = call("GET", "/git/commits/$expected")
            if (code != 200) fail(code, bytes)
            JSONObject(String(bytes)).getJSONObject("tree").getString("sha")
        }
        val old = run {
            val (code, bytes) = call("GET", "/git/trees/$baseTree?recursive=1")
            if (code != 200) fail(code, bytes)
            val tree = JSONObject(String(bytes)).getJSONArray("tree")
            (0 until tree.length()).map { tree.getJSONObject(it) }
                .filter { it.optString("type") == "blob" && FILE.matches(it.getString("path")) }.map { it.getString("path") }
        }
        val blob = post("/git/blobs", JSONObject().put("content", Base64.getEncoder().encodeToString(content)).put("encoding", "base64")).getString("sha")
        val entries = JSONArray()
        old.forEach { entries.put(JSONObject().put("path", it).put("mode", "100644").put("type", "blob").put("sha", JSONObject.NULL)) }
        entries.put(JSONObject().put("path", name).put("mode", "100644").put("type", "blob").put("sha", blob))
        val tree = post("/git/trees", JSONObject().put("base_tree", baseTree).put("tree", entries)).getString("sha")
        val commit = post("/git/commits", JSONObject().put("message", "sync").put("tree", tree).put("parents", JSONArray())).getString("sha")
        // As late as possible: git itself would refuse a push over a branch that moved, the web API will not.
        val (now, id) = ref() ?: return false
        if (now != expected) return false
        // Moving a branch to an unrelated commit is a PATCH in the REST API, which Android's HttpURLConnection does
        // not send; GraphQL's updateRef does the same over POST.
        val query = "mutation(\$id: ID!, \$oid: GitObjectID!) { updateRef(input: {refId: \$id, oid: \$oid, force: true}) { clientMutationId } }"
        val body = JSONObject().put("query", query).put("variables", JSONObject().put("id", id).put("oid", commit)).toString()
        val (code, bytes) = call("POST", "/graphql", body, absolute = true)
        if (code != 200) fail(code, bytes)
        val errors = JSONObject(String(bytes)).optJSONArray("errors")
        if (errors != null && errors.length() > 0) throw GitHubError(code, "GitHub refused to move the branch: " + errors.getJSONObject(0).optString("message"))
        return true
    }

    companion object {
        val FILE = Regex("changes/([A-Za-z0-9_-]{1,40})/[A-Za-z0-9_-]{1,60}\\.bin")
        val REPO = Regex("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")
    }
}
