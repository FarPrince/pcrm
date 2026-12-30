package dev.pcrm.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class SyncStatus(
    val folder: String? = null,
    val lastAt: Long = 0,
    val sent: Int = 0,
    val received: Int = 0,
    val error: String? = null,
    val otherDevices: List<String> = emptyList(),
    val github: GitHubStatus = GitHubStatus(),
)

data class GitHubStatus(val repo: String? = null, val lastAt: Long = 0, val error: String? = null, val waiting: Int = 0)

/**
 * Every kind of synced record, by the letter that starts its id ("p:<uid>"), in the order a backup lists them.
 * [deletable]: the row leaves the database when deleted, so a record missing from it is a deletion.
 * A person is not: sync can leave someone out on purpose (a second copy of someone already synced), so a person
 * is only deleted when this device merges them into someone else, and that is published as such; see [merged].
 * The computer's copy of this table is KINDS in desktop/pcrm_desktop.py.
 */
private enum class Kind(val letter: Char, val deletable: Boolean = false) {
    TIER('t', true), PERSON('p'), ACCOUNT('a'), INTERACTION('i', true), PLAN('e'), REMINDER('r', true), MARK('m'), SETTINGS('s');

    companion object {
        fun of(id: String): Kind? = if (id.length > 1 && id[1] == ':') entries.firstOrNull { it.letter == id[0] } else null
        val ID = Regex("[" + entries.joinToString("") { it.letter.toString() } + "]:[A-Za-z0-9_:\\-]{1,120}")
    }
}

private fun appendOnly(id: String) = Kind.of(id)?.deletable == true

/**
 * Two-way sync. This device publishes its changes as lines (see [SyncState] for the merge rules) to
 * either or both of:
 *  - a folder that Syncthing (a separate app) keeps identical on the phone and the computer, where it
 *    appends to its own file, changes-<device>.jsonl, and reads the others;
 *  - a private GitHub repository, where each upload is a new encrypted file changes/<device>/<time>.bin.
 * Two devices never write the same file either way.
 */
class Sync(private val ctx: Context, private val db: PcrmDb, private val prefs: SharedPreferences) {
    private val dao = db.dao()
    private val lock = Mutex()
    private var state: SyncState? = null
    val status = MutableStateFlow(
        SyncStatus(folder = folderName(), lastAt = prefs.getLong(KEY_LAST, 0), github = GitHubStatus(repo = gitHubRepo(), lastAt = prefs.getLong(KEY_GH_LAST, 0)))
    )

    val device: String
        get() = prefs.getString(KEY_DEVICE, null) ?: ("phone-" + newUid().take(4)).also { prefs.edit().putString(KEY_DEVICE, it).apply() }

    private fun folderUri(): Uri? = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)

    private fun folderName(): String? = folderUri()?.let { DocumentFile.fromTreeUri(ctx, it)?.name ?: "Chosen folder" }

    private fun gitHubRepo(): String? = prefs.getString(KEY_GH_REPO, null)

    fun setFolder(uri: Uri?) {
        val e = prefs.edit()
        if (uri == null) e.remove(KEY_FOLDER) else e.putString(KEY_FOLDER, uri.toString())
        // A different folder may hold different files, so read everything in it from the start.
        prefs.all.keys.filter { it.startsWith(KEY_LINES) }.forEach { e.remove(it) }
        // And write everything this device knows into it: what was published to an earlier folder is not in this one.
        if (uri != null) e.putBoolean(KEY_FOLDER_FULL, true) else e.remove(KEY_FOLDER_FULL)
        e.apply()
        status.value = SyncStatus(folder = folderName(), github = status.value.github)
    }

    /**
     * Checks the repository, token and passphrase against GitHub and, if they work, turns GitHub sync on.
     * Returns what went wrong, or null. The token and the key made from the passphrase are stored
     * encrypted by the Android Keystore; the passphrase itself is not kept.
     */
    suspend fun setGitHub(repo: String, token: String, passphrase: String): String? {
        val name = repo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
        if (!GitHubApi.REPO.matches(name)) return "Write the repository as owner/name."
        if (token.isBlank()) return "Paste the access token."
        if (passphrase.length < 8) return "Use a passphrase of at least 8 characters."
        try {
            val api = GitHubApi(name, token.trim())
            api.defaultBranch() // a wrong token or name is reported before the slow key step
            val key = SyncCrypto.masterKey(passphrase, name)
            // Any file already there must open with this passphrase.
            api.list().firstOrNull()?.let { SyncCrypto.open(key, api.read(it)) }
            lock.withLock {
                dao.clearOutbox()
                prefs.edit().putString(KEY_GH_REPO, name).putString(KEY_GH_TOKEN, DbKey.seal(token.trim().toByteArray()))
                    .putString(KEY_GH_KEY, DbKey.seal(key)).remove(KEY_GH_SEEN).remove(KEY_GH_LAST).remove(KEY_GH_TIDY_AT).putBoolean(KEY_GH_FULL, true).apply()
                status.value = status.value.copy(github = GitHubStatus(repo = name))
            }
        } catch (e: Exception) {
            return e.message ?: e.javaClass.simpleName
        }
        run()
        return status.value.github.error
    }

    suspend fun clearGitHub() = lock.withLock {
        prefs.edit().remove(KEY_GH_REPO).remove(KEY_GH_TOKEN).remove(KEY_GH_KEY).remove(KEY_GH_SEEN).remove(KEY_GH_LAST).remove(KEY_GH_FULL).remove(KEY_GH_TIDY_AT).apply()
        dao.clearOutbox()
        status.value = status.value.copy(github = GitHubStatus())
    }

    private class Remote(val api: GitHubApi, val key: ByteArray)

    private fun remote(): Remote? {
        val repo = gitHubRepo() ?: return null
        val token = prefs.getString(KEY_GH_TOKEN, null) ?: return null
        val key = prefs.getString(KEY_GH_KEY, null) ?: return null
        return Remote(GitHubApi(repo, String(DbKey.open(token))), DbKey.open(key))
    }

    suspend fun run() = lock.withLock {
        val uri = folderUri()
        val repo = gitHubRepo()
        if (uri == null && repo == null) return@withLock
        var sent = 0
        var received = 0
        var uploaded = 0
        var folderError: String? = null
        var others = emptyList<DocumentFile>()
        var dirName: String? = null
        val st = try {
            state ?: load().also { state = it }
        } catch (e: Exception) {
            status.value = status.value.copy(error = e.message ?: e.javaClass.simpleName)
            return@withLock
        }
        val first = st.entities.isEmpty()

        // GitHub, reading: done before publishing so that a fresh install matches up what it restores.
        var gh = status.value.github.copy(repo = repo)
        var remote: Remote? = null
        var remoteFiles = emptyList<RemoteFile>()
        if (repo != null) {
            try {
                remote = remote() ?: throw IllegalStateException("GitHub sync needs setting up again.")
                remoteFiles = remote.api.list()
                received += pullGitHub(st, remote, remoteFiles)
                gh = gh.copy(error = null)
            } catch (e: Exception) {
                remote = null
                gh = gh.copy(error = if (e is java.io.IOException) "No connection to GitHub; will try again." else e.message ?: e.javaClass.simpleName)
            }
        }

        try {
            var dir: DocumentFile? = null
            var files = emptyList<DocumentFile>()
            val own = "changes-$device.jsonl"
            if (uri != null) {
                dir = DocumentFile.fromTreeUri(ctx, uri)
                if (dir == null || !dir.canWrite()) throw IllegalStateException("The sync folder can no longer be opened. Choose it again.")
                dirName = dir.name
                files = dir.listFiles().filter { f -> f.name?.let { it.startsWith("changes-") && it.endsWith(".jsonl") } == true }
                others = files.filter { it.name != own }
                // First sync on this install: take what is in the folder before publishing anything,
                // so records restored from an earlier install are matched up instead of duplicated.
                if (first) received += pull(st, others)
            }
            // Turning GitHub on when a folder was already in use: it gets everything known so far.
            if (repo != null && prefs.getBoolean(KEY_GH_FULL, false)) {
                dao.addOutbox(st.snapshot().map { Outbox(line = it.toJson()) })
                prefs.edit().remove(KEY_GH_FULL).apply()
            }
            var ownFile = files.firstOrNull { it.name == own }
            // The folder is also a backup, so it must hold everything, not only later changes. That is so when a folder
            // was just chosen, and when this device's file is missing or empty (the folder was emptied or replaced).
            if (dir != null && needsFullWrite(st.entities.isNotEmpty(), prefs.getBoolean(KEY_FOLDER_FULL, false) || !prefs.getBoolean(KEY_FOLDER_REPAIRED, false), ownFile != null, ownFile?.length() ?: 0)) {
                ownFile = writeAll(st, dir, ownFile, own)
                prefs.edit().remove(KEY_FOLDER_FULL).putBoolean(KEY_FOLDER_REPAIRED, true).apply()
            }
            sent = push(st, dir, ownFile, own, repo != null)
            // Trimming is housekeeping: if it cannot be done now, the sync itself has still worked.
            if (dir != null) runCatching { compact(st, dir, own) }
            if (uri != null) received += pull(st, others)
        } catch (e: Exception) {
            folderError = e.message ?: e.javaClass.simpleName
        }

        // GitHub, writing.
        if (remote != null) {
            try {
                while (true) {
                    val rows = dao.outbox(4000)
                    if (rows.isEmpty()) break
                    val text = rows.joinToString("") { it.line + "\n" }.toByteArray()
                    val name = "changes/$device/${System.currentTimeMillis()}-${newUid().take(6)}.bin"
                    remote.api.create(name, SyncCrypto.seal(remote.key, text))
                    dao.clearOutbox(rows.last().id)
                    uploaded++
                }
                gh = gh.copy(lastAt = System.currentTimeMillis())
                prefs.edit().putLong(KEY_GH_LAST, gh.lastAt).apply()
            } catch (e: Exception) {
                gh = gh.copy(error = if (e is java.io.IOException) "No connection to GitHub; will try again." else e.message ?: e.javaClass.simpleName)
            }
        }
        if (repo != null) gh = gh.copy(waiting = dao.outboxCount())
        // Everything is uploaded and nothing failed: a good moment to fold a long run of small files into one.
        if (remote != null && gh.error == null && gh.waiting == 0 && remoteFiles.size + uploaded > TIDY_AT) {
            received += tidyGitHub(st, remote)
        }

        val now = System.currentTimeMillis()
        if (uri != null && folderError == null) prefs.edit().putLong(KEY_LAST, now).apply()
        status.value = SyncStatus(
            folder = if (uri != null) dirName ?: folderName() else null,
            lastAt = if (folderError == null && uri != null) now else status.value.lastAt, sent = sent, received = received,
            error = folderError, github = gh,
            otherDevices = others.mapNotNull { it.name?.removePrefix("changes-")?.removeSuffix(".jsonl") },
        )
    }

    /** Reads the files from GitHub not read before. Other devices' only, except on a new install, which restores from all. */
    private suspend fun pullGitHub(st: SyncState, remote: Remote, files: List<RemoteFile>): Int {
        // The computer now and then replaces all files with one that holds everything, so forget names that are gone.
        val there = files.map { it.path }.toSet()
        val seen = prefs.getStringSet(KEY_GH_SEEN, emptySet())!!.filter { it in there }.toMutableSet()
        val mine = "changes/$device/"
        val fresh = files.filter { it.path !in seen && !it.path.startsWith(mine) }
        var changed = 0
        val touched = LinkedHashSet<String>()
        var batches = 0
        try {
            for (batch in fresh.chunked(20)) {
                val ops = ArrayList<Op>()
                for (f in batch) {
                    String(SyncCrypto.open(remote.key, remote.api.read(f))).split('\n').forEach { line -> Op.parse(line)?.let { ops += it } }
                }
                val applied = mergeOps(st, ops)
                val ids = applied.mapTo(HashSet()) { it.id }
                changed += ids.size
                touched += ids
                batches++
                seen += batch.map { it.path }
                prefs.edit().putStringSet(KEY_GH_SEEN, seen.toSet()).apply()
            }
        } finally {
            // A record can point at one that came in a later batch (a person at their tier) and was stored without it.
            // The next push would then publish the missing link as an edit, so write those records again now that all is here.
            if (batches > 1 && touched.isNotEmpty()) db.withTransaction {
                materializeAll(st, touched)
                if (touched.any { it.startsWith("i:") }) dao.recomputeAllLast()
            }
        }
        return changed
    }

    /**
     * Replaces all of the repository's change files with one that holds the same data, and drops the old git
     * history, so the repository stays about the size of the data however long sync runs. The computer does the same
     * (GitHub.tidy in desktop/pcrm_desktop.py) and copes with the phone doing it, and the other way round.
     * Everything on GitHub is read first, so the new file is the whole truth, and nothing is changed if another
     * device uploaded while this was being prepared. Any failure, such as a token that cannot rewrite the branch
     * or a branch protected against it, leaves the repository as it was and is tried again after a pause.
     * Returns how many records the files read on the way changed here.
     */
    private suspend fun tidyGitHub(st: SyncState, remote: Remote): Int {
        val now = System.currentTimeMillis()
        if (now < prefs.getLong(KEY_GH_TIDY_AT, 0)) return 0
        var changed = 0
        var retryAfter = TIDY_RETRY_ERROR_MS
        try {
            val head = remote.api.head() ?: return 0
            val files = remote.api.list()
            if (files.size <= TIDY_AT) return 0
            changed = pullGitHub(st, remote, files)
            val text = st.snapshot().joinToString("") { it.toJson() + "\n" }.toByteArray()
            val name = "changes/$device/${now}-all.bin"
            retryAfter = if (remote.api.replaceAll(head, name, SyncCrypto.seal(remote.key, text))) 0 else TIDY_RETRY_BUSY_MS
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        prefs.edit().putLong(KEY_GH_TIDY_AT, if (retryAfter == 0L) 0 else now + retryAfter).apply()
        return changed
    }

    /**
     * Keeps this device's own change file from growing for ever. Once it is much longer than the data it adds up to,
     * it is rewritten as a snapshot, under a new epoch line so the other devices read it again from the top (they
     * remember how many lines they read). Nothing is lost: this device's own changes are all in [st], and the other
     * devices merge a snapshot as they would any other lines. Checked at most once a day.
     */
    private fun compact(st: SyncState, dir: DocumentFile, name: String) {
        val now = System.currentTimeMillis()
        if (now < prefs.getLong(KEY_COMPACT_AT, 0)) return
        val file = dir.findFile(name) ?: return
        val size = file.length()
        if (size < COMPACT_MIN_BYTES) return
        prefs.edit().putLong(KEY_COMPACT_AT, now + COMPACT_EVERY_MS).apply()
        val body = (epochLine(newUid()) + "\n" + st.snapshot().joinToString("") { it.toJson() + "\n" }).toByteArray()
        if (size < body.size * 2L) return
        repeat(2) {
            ctx.contentResolver.openOutputStream(file.uri, "wt")!!.use { it.write(body) }
            if (file.length() == body.size.toLong()) return
        }
        throw IllegalStateException("Could not rewrite $name in the sync folder.")
    }

    /**
     * Writes this device's file as a snapshot of everything known, under a new epoch line so the other devices read
     * it again from the top. Merging is repeat-safe, so nothing is duplicated where the data is already there.
     */
    private fun writeAll(st: SyncState, dir: DocumentFile, existing: DocumentFile?, name: String): DocumentFile {
        val file = existing ?: dir.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("Could not create $name in the sync folder.")
        val body = (epochLine(newUid()) + "\n" + st.snapshot().joinToString("") { it.toJson() + "\n" }).toByteArray()
        repeat(2) {
            ctx.contentResolver.openOutputStream(file.uri, "wt")!!.use { it.write(body) }
            if (file.length() == body.size.toLong()) return file
        }
        throw IllegalStateException("Could not write everything to $name in the sync folder.")
    }

    private suspend fun load(): SyncState {
        val st = SyncState()
        dao.syncRows().forEach { row -> runCatching { st.entities[row.id] = SyncEntity.parse(row.json) } }
        return st
    }

    private suspend fun save(st: SyncState, ids: Collection<String>) {
        ids.toSet().chunked(500).forEach { chunk ->
            dao.upsertSync(chunk.mapNotNull { id -> st.entities[id]?.let { SyncRow(id, it.toJson()) } })
        }
    }

    // ---- This device to the folder ----

    private suspend fun push(st: SyncState, dir: DocumentFile?, existing: DocumentFile?, name: String, toGitHub: Boolean): Int {
        val now = System.currentTimeMillis()
        val seen = prefs.getStringSet(KEY_MERGED, emptySet())!!.toSet()
        val merges = mergesToPublish(st, seen, now)
        val ops = merges + st.diff(current(), now, device, ::appendOnly)
        if (ops.isEmpty()) { clearMerged(seen); return 0 }
        if (dir != null) append(dir, existing, name, ops.joinToString("") { it.toJson() + "\n" }.toByteArray())
        // Only once the lines are safely in the file, and queued for GitHub, are they treated as published.
        db.withTransaction {
            if (toGitHub) dao.addOutbox(ops.map { Outbox(line = it.toJson()) })
            ops.forEach { st.apply(it) }
            save(st, ops.map { it.id })
        }
        clearMerged(seen)
        return ops.size
    }

    private fun append(dir: DocumentFile, existing: DocumentFile?, name: String, text: ByteArray) {
        val file = existing ?: dir.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("Could not create $name in the sync folder.")
        val appended = runCatching {
            ctx.contentResolver.openOutputStream(file.uri, "wa")!!.use { it.write(text) }
        }.isSuccess
        if (!appended) {
            // Some storage providers cannot append; rewrite the file with the new lines added.
            val old = ctx.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read $name in the sync folder.") // rewriting without it would drop what it holds
            ctx.contentResolver.openOutputStream(file.uri, "wt")!!.use { it.write(old + text) }
        }
    }

    /** Everything this device holds, as record id to field values. */
    private suspend fun current(): Map<String, Map<String, Any?>> {
        val out = HashMap<String, Map<String, Any?>>()
        val tiers = dao.tiersNow()
        val people = dao.peopleNow()
        val accounts = dao.accountsNow()
        val tierUid = tiers.associate { it.id to it.uid }
        val personUid = people.associate { it.id to it.uid }
        val accountUid = accounts.associate { it.id to it.uid }
        val phones = dao.phonesNow().groupBy { it.personId }

        for (t in tiers) out["t:${t.uid}"] = mapOf(
            "name" to t.name, "cadenceDays" to t.cadenceDays.toLong(), "color" to t.color.toLong(), "sort" to t.sort.toLong(),
        )
        val photos = contactPhotos()
        for (p in people) {
            val numbers = JSONArray()
            phones[p.id].orEmpty().sortedBy { it.number }.forEach { numbers.put(JSONArray().put(it.number).put(it.label)) }
            val fields = mapOf<String, Any?>(
                "name" to p.name, "nick" to p.nickname, "lookup" to p.lookupKey, "phones" to numbers.toString(),
                "tier" to p.tierId?.let { tierUid[it] }, "ig" to p.igUsername,
                "note" to p.note, "nextTime" to p.nextTime, "birthday" to p.birthday, "dates" to p.dates,
                "cadence" to p.cadenceDays?.toLong(), "pausedUntil" to p.pausedUntil, "skip" to p.skipped, "tieredAt" to p.tieredAt,
            )
            // Photos that could not be read (no contacts access) are left out, not published as removed.
            out["p:${p.uid}"] = if (photos == null) fields else fields + ("photo" to p.lookupKey?.let { photos[it] })
        }
        for (a in accounts) out["a:${a.uid}"] = mapOf(
            "channel" to a.channel.name, "name" to a.displayName, "person" to a.personId?.let { personUid[it] },
            "isGroup" to a.isGroup, "ignored" to a.ignored, "lastAt" to a.lastAt, "count" to a.count.toLong(),
        )
        for (i in dao.interactionsNow()) out["i:${i.uid}"] = mapOf(
            "person" to i.personId?.let { personUid[it] }, "account" to i.accountId?.let { accountUid[it] },
            "channel" to i.channel.name, "direction" to i.direction.name, "at" to i.at,
            "source" to i.source.name, "extKey" to i.extKey, "duration" to i.durationSec,
        )
        for (pl in dao.plansNow()) {
            val uid = personUid[pl.personId] ?: continue
            out["e:${pl.uid}"] = mapOf(
                "person" to uid, "kind" to pl.kind.name, "at" to pl.at, "end" to pl.endAt,
                "title" to pl.title, "state" to pl.state.name, "ours" to pl.ours,
            )
        }
        for (n in dao.nudgesNow()) {
            val uid = personUid[n.personId] ?: continue
            out["r:${n.uid}"] = mapOf("person" to uid, "kind" to n.kind.name, "at" to n.at, "note" to n.note, "done" to n.done)
        }
        for (m in dao.marksNow()) {
            val uid = personUid[m.personId] ?: continue
            out["m:$uid:${m.kind.name}" + (if (m.ref.isEmpty()) "" else ":${m.ref}")] = mapOf("dismissedAt" to m.dismissedAt, "snoozeUntil" to m.snoozeUntil)
        }
        // The app's settings travel as one record, so a backup or a new install brings them back.
        out[SETTINGS_ID] = Settings.get(ctx).synced.associate { s ->
            s.key to if (s.default is Boolean) prefs.getBoolean(s.key, s.default) else prefs.getString(s.key, null)
        }
        return out
    }

    // ---- The folder to this device ----

    /**
     * Each phone contact's photo, as a small JPEG in base64, by lookup key, for the computer to show. Only the
     * photo's id is read each time; a photo is decoded and shrunk once, when it is new or changed. Null when the contacts
     * cannot be read.
     */
    private fun contactPhotos(): Map<String, String>? {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        val out = HashMap<String, String>()
        val read = runCatching {
            ctx.contentResolver.query(
                android.provider.ContactsContract.Contacts.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.Contacts.LOOKUP_KEY, android.provider.ContactsContract.Contacts.PHOTO_ID,
                    android.provider.ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
                "${android.provider.ContactsContract.Contacts.PHOTO_ID} > 0", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val lookup = c.getString(0) ?: continue
                    val photoId = c.getLong(1)
                    val data = photoCache[photoId] ?: c.getString(2)?.let { shrink(Uri.parse(it)) }?.also { photoCache[photoId] = it } ?: continue
                    out[lookup] = data
                }
            }
        }
        return if (read.isSuccess) out else null
    }

    private fun shrink(uri: Uri): String? = runCatching {
        val src = ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: return null
        val side = minOf(src.width, src.height)
        val square = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val small = if (side > PHOTO_PX) android.graphics.Bitmap.createScaledBitmap(square, PHOTO_PX, PHOTO_PX, true) else square
        val bytes = java.io.ByteArrayOutputStream().also { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }.getOrNull()

    private suspend fun pull(st: SyncState, files: List<DocumentFile>): Int {
        val ops = ArrayList<Op>()
        val counters = HashMap<String, Int>()
        val epochs = HashMap<String, String?>()
        for (f in files) {
            val name = f.name ?: continue
            val key = KEY_LINES + name
            val lines = ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes() }?.toString(Charsets.UTF_8)
                ?.split('\n')?.filter { it.isNotBlank() } ?: continue
            // A file that got shorter, or whose epoch line changed, was rewritten (see compact); read it again from
            // the top (merging is repeat-safe).
            val epoch = lines.firstOrNull()?.let(::epochOf)
            val sameEpoch = prefs.getString(key + EPOCH, null) == epoch
            val done = if (!sameEpoch) 0 else prefs.getInt(key, 0).let { if (it > lines.size) 0 else it }
            var read = done
            val rest = lines.drop(done)
            for ((n, line) in rest.withIndex()) {
                if (epochOf(line) == null) {
                    val op = Op.parse(line)
                    if (op != null) ops += op
                    else if (n == rest.lastIndex) break // a half-written last line is picked up next time
                    // An unreadable line before the last one never gets better, and would hold up every line after it.
                }
                read++
            }
            counters[key] = read
            epochs[key + EPOCH] = epoch
        }
        val changed = merge(st, ops)
        prefs.edit().apply {
            counters.forEach { (k, v) -> putInt(k, v) }
            epochs.forEach { (k, v) -> if (v == null) remove(k) else putString(k, v) }
        }.apply()
        return changed
    }

    /** Merges changes from elsewhere and writes the records that now differ into the app's own tables. */
    private suspend fun merge(st: SyncState, ops: List<Op>): Int = mergeOps(st, ops).map { it.id }.toSet().size

    /** [merge], returning the changes that made a difference. */
    private suspend fun mergeOps(st: SyncState, ops: List<Op>): List<Op> {
        val applied = ArrayList<Op>()
        for (op in ops) if (st.apply(op)) applied += op
        val changed = applied.mapTo(LinkedHashSet()) { it.id }
        if (changed.isNotEmpty()) {
            db.withTransaction {
                materializeAll(st, changed)
                if (changed.any { it.startsWith("i:") }) dao.recomputeAllLast()
                save(st, changed)
            }
        }
        return applied
    }

    /** Writes the records [ids] into the app's own tables: tiers before people before accounts before interactions, so references resolve. Call inside a transaction. */
    private suspend fun materializeAll(st: SyncState, ids: Set<String>) {
        for (kind in MATERIALIZE_ORDER) {
            ids.filter { it.startsWith("$kind:") }.forEach { id -> st.entities[id]?.let { materialize(st, id, it) } }
        }
    }

    /**
     * Notes that [from] was folded into [into] here, so the next sync deletes [from] on the other devices and
     * tells them who to fold their copy into. Only the app's own people change; the phone's contacts never do.
     */
    @Synchronized
    fun merged(from: String, into: String) {
        val all = prefs.getStringSet(KEY_MERGED, emptySet())!! + "$from>$into"
        prefs.edit().putStringSet(KEY_MERGED, all).apply()
    }

    /**
     * Forgets the merges noted when this push began, published or not worth publishing; one noted meanwhile, by a
     * contact import running alongside, stays for the next push.
     */
    @Synchronized
    private fun clearMerged(seen: Set<String>) {
        val left = prefs.getStringSet(KEY_MERGED, emptySet())!! - seen
        prefs.edit().apply { if (left.isEmpty()) remove(KEY_MERGED) else putStringSet(KEY_MERGED, left) }.apply()
    }

    /** The merges to publish: [from] deleted, with "into" saying who has their history now. */
    private suspend fun mergesToPublish(st: SyncState, seen: Set<String>, now: Long): List<Op> =
        seen.mapNotNull { pair ->
            val from = pair.substringBefore('>')
            val into = pair.substringAfter('>')
            // Published only if the merge went through: the person is gone here and was synced before.
            if (st.entities["p:$from"]?.deleted != null || dao.personByUid(from) != null || st.entities["p:$from"] == null) null
            else Op(now, device, "p:$from", mapOf("into" to into), del = true)
        }

    /** Whether the phone still has a contact under this lookup key. Only reads the contacts. */
    private fun contactExists(lookup: String): Boolean = runCatching {
        ctx.contentResolver.query(
            android.provider.ContactsContract.Contacts.CONTENT_URI, arrayOf(android.provider.ContactsContract.Contacts._ID),
            "${android.provider.ContactsContract.Contacts.LOOKUP_KEY} = ?", arrayOf(lookup), null,
        )?.use { it.count > 0 } == true
    }.getOrDefault(false)

    private fun SyncEntity.str(field: String): String? = value(field) as? String
    private fun SyncEntity.num(field: String): Long = (value(field) as? Long) ?: 0
    private fun SyncEntity.flag(field: String): Boolean = value(field) == true
    private fun known(st: SyncState, id: String) = st.entities.containsKey(id)

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
        enumValues<E>().firstOrNull { it.name == name }

    /** Writes one merged record into the app's own tables. */
    private suspend fun materialize(st: SyncState, id: String, e: SyncEntity) {
        val uid = id.substringAfter(':')
        when (id.substringBefore(':')) {
            "t" -> {
                var row = dao.tierByUid(uid)
                if (e.deleted != null) {
                    if (row != null) {
                        dao.clearTier(row.id)
                        dao.delete(row)
                    }
                    return
                }
                val name = e.str("name") ?: return
                if (row == null) {
                    // The same tier under another id that was never published (e.g. the default tiers of a fresh install).
                    row = dao.tiersNow().firstOrNull { it.name.equals(name, ignoreCase = true) && !known(st, "t:${it.uid}") }
                        ?.also { dao.setTierUid(it.id, uid) }?.copy(uid = uid)
                }
                val next = (row ?: Tier(uid = uid, name = name)).copy(
                    name = name, cadenceDays = e.num("cadenceDays").toInt(), color = e.num("color").toInt(), sort = e.num("sort").toInt(),
                )
                if (next != row) dao.upsert(next)
            }

            "p" -> {
                if (e.deleted != null) {
                    // Another device merged this person into someone else: do the same here.
                    // Whatever happens, no row here keeps this uid: sync never sends a deleted record again, so a
                    // person left under it would quietly stop syncing.
                    val row = dao.personByUid(uid) ?: return
                    val intoUid = e.str("into")
                    val into = intoUid?.let { dao.personByUid(it) }
                    if (into == null) {
                        // The person kept isn't here: this row becomes them, and takes what sync has for them.
                        if (intoUid == null) { dao.setPersonUid(row.id, newUid()); return }
                        dao.setPersonUid(row.id, intoUid)
                        st.entities["p:$intoUid"]?.takeIf { it.deleted == null }?.let { materialize(st, "p:$intoUid", it) }
                        return
                    }
                    if (into.id == row.id) return
                    val mine = row.lookupKey?.takeIf { contactExists(it) }
                    val theirs = into.lookupKey?.takeIf { contactExists(it) }
                    // Two separate contacts on this phone: keep both, or the next contact import would only add this one
                    // back. The one kept goes on syncing as a person of its own.
                    if (mine != null && theirs != null && mine != theirs) { dao.setPersonUid(row.id, newUid()); return }
                    // Numbers come from the phone's contact; with no contact here to bring them back, the person kept takes them.
                    if (mine == null && theirs == null) dao.movePhones(row.id, into.id)
                    dao.movePerson(row.id, into.id)
                    // This phone's contact for them now belongs to the person kept, so it is not imported again as someone new.
                    if (mine != null && theirs == null) dao.setLookup(into.id, mine)
                    dao.recomputeLast(into.id)
                    return
                }
                var row = dao.personByUid(uid)
                val lookup = e.str("lookup")
                if (row == null && lookup != null) {
                    val same = dao.personByLookup(lookup)
                    if (same != null) {
                        if (known(st, "p:${same.uid}")) return // a second copy of someone already synced; leave it
                        dao.setPersonUid(same.id, uid)
                        row = same.copy(uid = uid)
                    }
                }
                val tierId = e.str("tier")?.let { dao.tierByUid(it)?.id }
                if (row == null) {
                    val name = e.str("name") ?: return
                    val newId = dao.insert(
                        Person(
                            uid = uid, lookupKey = lookup, name = name, nickname = e.str("nick").orEmpty(), tierId = tierId, igUsername = e.str("ig"),
                            note = e.str("note").orEmpty(), nextTime = e.str("nextTime").orEmpty(), birthday = e.str("birthday"), dates = e.str("dates").orEmpty(),
                            cadenceDays = (e.value("cadence") as? Long)?.toInt(), pausedUntil = e.num("pausedUntil"), skipped = e.flag("skip"), tieredAt = e.num("tieredAt"),
                        )
                    )
                    runCatching {
                        val arr = JSONArray(e.str("phones") ?: "[]")
                        dao.insertPhones((0 until arr.length()).map { n ->
                            val pair = arr.getJSONArray(n)
                            Phone(personId = newId, number = pair.getString(0), suffix = numberSuffix(pair.getString(0)), label = pair.optString(1))
                        })
                    }
                } else {
                    // Name, nickname, numbers, birthday and dates belong to the phone's contacts and are not taken from sync.
                    val next = row.copy(
                        tierId = tierId, igUsername = e.str("ig")?.ifBlank { null },
                        note = e.str("note").orEmpty(), nextTime = e.str("nextTime").orEmpty(),
                        cadenceDays = (e.value("cadence") as? Long)?.toInt(), pausedUntil = e.num("pausedUntil"), skipped = e.flag("skip"), tieredAt = e.num("tieredAt"),
                    )
                    if (next != row) dao.update(next)
                }
            }

            "a" -> {
                if (e.deleted != null) return
                val channel = enumOrNull<Channel>(e.str("channel")) ?: return
                val name = e.str("name") ?: return
                var row = dao.accountByUid(uid)
                if (row == null) {
                    val same = dao.account(channel, name)
                    if (same != null) {
                        if (known(st, "a:${same.uid}")) return
                        dao.setAccountUid(same.id, uid)
                        row = same.copy(uid = uid)
                    }
                }
                val next = (row ?: Account(uid = uid, channel = channel, displayName = name)).copy(
                    personId = e.str("person")?.let { dao.personByUid(it)?.id },
                    isGroup = e.flag("isGroup"), ignored = e.flag("ignored"),
                    lastAt = e.num("lastAt"), count = e.num("count").toInt(),
                )
                if (row == null) dao.insert(next) else if (next != row) dao.update(next)
                // Matched, or marked a group or ignored, on another device: the "Who is this?" question is answered.
                if (row != null && (next.personId != null || next.isGroup || next.ignored)) {
                    dev.pcrm.notif.Reminders.clearMatch(ctx, row.id)
                }
            }

            "i" -> {
                var row = dao.interactionByUid(uid)
                if (e.deleted != null) {
                    if (row != null) dao.deleteInteraction(row.id)
                    return
                }
                val personId = e.str("person")?.let { dao.personByUid(it)?.id }
                val extKey = e.str("extKey")
                if (row == null && extKey != null) {
                    val same = dao.interactionByExt(extKey)
                    if (same != null) {
                        if (known(st, "i:${same.uid}")) return
                        dao.setInteractionUid(same.id, uid)
                        row = same.copy(uid = uid)
                    }
                }
                if (row == null) {
                    dao.insert(
                        Interaction(
                            uid = uid, personId = personId, accountId = e.str("account")?.let { dao.accountByUid(it)?.id },
                            channel = enumOrNull<Channel>(e.str("channel")) ?: return,
                            direction = enumOrNull<Direction>(e.str("direction")) ?: return,
                            at = e.num("at"), source = enumOrNull<Source>(e.str("source")) ?: Source.MANUAL, extKey = extKey,
                            durationSec = (e.value("duration") as? Long),
                        )
                    )
                } else if (row.personId != personId) {
                    dao.setInteractionPerson(row.id, personId)
                }
            }

            "e" -> {
                if (e.deleted != null) return
                val person = e.str("person")?.let { dao.personByUid(it) } ?: return
                val row = dao.planByUid(uid)
                val next = (row ?: Plan(uid = uid, personId = person.id, kind = PlanKind.CALL, at = 0, endAt = 0, title = "")).copy(
                    personId = person.id, kind = enumOrNull<PlanKind>(e.str("kind")) ?: return,
                    at = e.num("at"), endAt = e.num("end"), title = e.str("title").orEmpty(),
                    state = enumOrNull<PlanState>(e.str("state")) ?: PlanState.OPEN, ours = e.flag("ours"),
                )
                // The calendar event, if this plan needs one written, moved or removed, follows in CalendarSync.
                if (row == null) dao.insert(next) else if (next != row) dao.update(next)
            }

            "r" -> {
                val row = dao.nudgeByUid(uid)
                if (e.deleted != null) {
                    row?.let { dao.delete(it) }
                    return
                }
                val person = e.str("person")?.let { dao.personByUid(it) } ?: return
                val next = (row ?: Nudge(uid = uid, personId = person.id, kind = NudgeKind.CALL, at = 0)).copy(
                    personId = person.id, kind = enumOrNull<NudgeKind>(e.str("kind")) ?: return,
                    at = e.num("at"), note = e.str("note").orEmpty(), done = e.flag("done"),
                )
                // The alarm for it is set once the change settles; see Repo.
                if (next != row) dao.upsert(next)
            }

            "m" -> {
                // "<person>:<KIND>", or "<person>:DATE:<MM-dd>" for one date of that person.
                val parts = uid.split(':', limit = 3)
                val person = dao.personByUid(parts[0]) ?: return
                val kind = enumOrNull<PendingKind>(parts.getOrNull(1)) ?: return
                dao.upsert(PendingMark(person.id, kind, e.num("dismissedAt"), e.num("snoozeUntil"), parts.getOrElse(2) { "" }))
            }

            "s" -> {
                if (id != SETTINGS_ID) return
                // Each changed setting reaches the screens through Settings' preference listener.
                prefs.edit().apply {
                    for (s in Settings.get(ctx).synced) {
                        val v = e.value(s.key)
                        when {
                            s.default is Boolean && v is Boolean -> putBoolean(s.key, v)
                            s.default !is Boolean && v is String -> putString(s.key, v)
                            s.default !is Boolean && v == null && e.fields.containsKey(s.key) -> remove(s.key)
                        }
                    }
                }.commit()
            }
        }
    }

    // ---- Backups ----

    /**
     * Everything this app holds, settings included, as one JSON file: the same records sync uses, each with
     * the time it last changed, so [restore] can merge the file back without duplicating anything.
     * The GitHub token and passphrase are not in it.
     */
    suspend fun backup(): Pair<String, Int> = lock.withLock {
        val st = load()
        st.diff(current(), System.currentTimeMillis(), device, ::appendOnly).forEach { st.apply(it) }
        val ops = st.snapshot().sortedWith(compareBy<Op>({ Kind.of(it.id)?.ordinal ?: Int.MAX_VALUE }, { it.id }, { it.ts }))
        val head = JSONObject().put("format", BACKUP_FORMAT).put("version", 1)
            .put("exportedAt", java.time.Instant.now().toString()).put("device", device).toString().dropLast(1)
        // One record per line keeps a large file readable and easy to compare.
        val text = buildString {
            append(head).append(",\"records\":[\n")
            ops.forEachIndexed { i, op -> append(op.toJson()).append(if (i < ops.lastIndex) ",\n" else "\n") }
            append("]}\n")
        }
        text to st.entities.count { it.value.deleted == null }
    }

    /**
     * Merges a backup made by [backup] (on this phone, another one, or the computer) into what is here. Where
     * both have changed the same thing, the later change wins, as with sync. Anything restored is passed on to
     * the sync folder and GitHub, so other devices get it too. Returns how many records were added or changed.
     */
    suspend fun restore(text: String): Int {
        val ops = parseBackup(text)
        val restored = lock.withLock {
            val st = state ?: load().also { state = it }
            val repo = gitHubRepo()
            val uri = folderUri()
            val dir = uri?.let { DocumentFile.fromTreeUri(ctx, it) }
            if (uri != null && (dir == null || !dir.canWrite())) throw IllegalStateException("The sync folder can no longer be opened. Choose it again, then restore.")
            val own = "changes-$device.jsonl"
            fun ownFile() = dir?.listFiles()?.firstOrNull { it.name == own }
            // Never synced: the backup goes first, as a first sync takes the folder first. Otherwise what is here
            // is recorded first, so changes made since the backup are kept.
            val first = st.entities.isEmpty()
            val changed = ArrayList<Op>()
            if (first) changed += mergeOps(st, ops)
            push(st, dir, ownFile(), own, repo != null)
            if (!first) changed += mergeOps(st, ops)
            if (changed.isNotEmpty()) {
                if (dir != null) append(dir, ownFile(), own, changed.joinToString("") { it.toJson() + "\n" }.toByteArray())
                if (repo != null) dao.addOutbox(changed.map { Outbox(line = it.toJson()) })
            }
            changed.map { it.id }.toSet().size
        }
        run()
        return restored
    }

    private fun parseBackup(text: String): List<Op> {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: throw IllegalArgumentException("This is not a PCRM backup.")
        if (root.optString("format") != BACKUP_FORMAT) {
            throw IllegalArgumentException(
                if (root.has("people") && root.has("exportedAt")) "This is an export from an older version, which cannot be restored. Make a new backup."
                else "This is not a PCRM backup."
            )
        }
        if (root.optInt("version", 0) > 1) throw IllegalArgumentException("This backup is from a newer version of PCRM. Update the app first.")
        val records = root.optJSONArray("records") ?: throw IllegalArgumentException("This backup has no records in it.")
        return (0 until records.length()).mapNotNull { i ->
            records.optJSONObject(i)?.let { Op.parse(it.toString()) }?.takeIf { it.id.matches(Kind.ID) }
        }
    }

    companion object {
        /** Contact photos are sent as squares this many pixels wide, about 3 KB each. */
        private const val PHOTO_PX = 96
        /** Shrunk photos by the contact photo's id, which changes when the photo does. Only used under [lock]. */
        private val photoCache = HashMap<Long, String>()
        const val BACKUP_FORMAT = "pcrm-backup"
        private const val SETTINGS_ID = "s:settings"
        /** Every kind [materialize] handles, the ones others point at first (people before their reminders, and so on). */
        private val MATERIALIZE_ORDER = listOf("t", "p", "a", "i", "m", "e", "r", "s")
        private const val KEY_FOLDER = "sync_folder"
        private const val KEY_DEVICE = "sync_device"
        private const val KEY_LAST = "sync_last"
        private const val KEY_LINES = "sync_lines:"
        private const val EPOCH = "#epoch"
        private const val KEY_COMPACT_AT = "sync_compact_at"
        private const val KEY_GH_TIDY_AT = "gh_tidy_at"
        /** With more files than this on GitHub, they are replaced by one; the computer's TIDY_AT is the same. */
        private const val TIDY_AT = 200
        private const val TIDY_RETRY_BUSY_MS = 10 * 60_000L
        private const val TIDY_RETRY_ERROR_MS = 24 * 3_600_000L
        /** A change file under this size is left alone. */
        private const val COMPACT_MIN_BYTES = 512 * 1024L
        private const val COMPACT_EVERY_MS = 24 * 3_600_000L
        private const val KEY_GH_REPO = "gh_repo"
        private const val KEY_GH_TOKEN = "gh_token"
        private const val KEY_GH_KEY = "gh_key"
        private const val KEY_GH_SEEN = "gh_seen"
        private const val KEY_GH_LAST = "gh_last"
        private const val KEY_GH_FULL = "gh_full"
        private const val KEY_FOLDER_FULL = "folder_full"
        // Set once the folder has had a full write by a version that does it. A folder filled by an older version can hold
        // a partial file, which looks fine by size, so one full write is made after updating.
        private const val KEY_FOLDER_REPAIRED = "folder_repaired"
        private const val KEY_MERGED = "sync_merged"
    }
}
