package com.infdev.storageclient.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.buffer
import okio.sink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class OpType { DELETE, MKDIR, MOVE, COPY, RENAME, DOC_DELETE, DOC_MKDIR, DOC_UPLOAD }

data class PendingOp(
    val id: String,
    val serverId: String,
    val type: OpType,
    val path: String,
    val arg: String = ""
)

/**
 * Changes made in the app are written here first and sent in the background, in order, per server.
 * They survive the app being closed and are retried until the server accepts or rejects them.
 */
object Outbox {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    @Volatile private var app: Context? = null

    private val _pending = MutableStateFlow<List<PendingOp>>(emptyList())
    val pending: StateFlow<List<PendingOp>> = _pending.asStateFlow()

    private val _failed = MutableStateFlow<List<String>>(emptyList())
    /** Changes the server refused, newest first. */
    val failed: StateFlow<List<String>> = _failed.asStateFlow()

    private val clients = HashMap<String, Pair<NetworkClient, SessionRepository>>()

    fun init(context: Context) {
        synchronized(lock) {
            if (app != null) return
            app = context.applicationContext
            _pending.value = load()
        }
        scope.launch {
            var delayMs = 3_000L
            while (true) {
                val sentAll = try { drain() } catch (e: Exception) { false }
                delayMs = if (sentAll) 60_000L else (delayMs * 2).coerceAtMost(60_000L)
                withTimeoutOrNull(delayMs) { wake.receive(); delayMs = 3_000L }
            }
        }
    }

    /** Try again now (network came back, app opened). */
    fun kick() {
        wake.trySend(Unit)
    }

    fun clearFailed() {
        _failed.value = emptyList()
    }

    fun enqueue(serverId: String, type: OpType, path: String, arg: String = "") {
        add(PendingOp(UUID.randomUUID().toString(), serverId, type, path, arg))
    }

    /** Copies the bytes aside so they can still be sent after the source is gone. */
    fun enqueueUpload(serverId: String, path: String, body: RequestBody): Boolean {
        val ctx = app ?: return false
        return try {
            val file = File(File(ctx.filesDir, "outbox").apply { mkdirs() }, UUID.randomUUID().toString())
            file.sink().buffer().use { body.writeTo(it) }
            enqueue(serverId, OpType.DOC_UPLOAD, path, file.absolutePath)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun dropServer(serverId: String) {
        synchronized(lock) {
            _pending.value.filter { it.serverId == serverId && it.type == OpType.DOC_UPLOAD }.forEach { File(it.arg).delete() }
            _pending.value = _pending.value.filter { it.serverId != serverId }
            clients.remove(serverId)
            persist()
        }
    }

    /** Server paths with a delete still waiting to be sent. */
    fun pendingDeletes(serverId: String): Set<String> =
        _pending.value.filter { it.serverId == serverId && it.type == OpType.DELETE }.map { it.path }.toSet()

    fun overlayFiles(serverId: String, folder: String, entries: List<FileEntry>): List<FileEntry> {
        var out = entries
        for (op in _pending.value.filter { it.serverId == serverId }) {
            when (op.type) {
                OpType.DELETE, OpType.MOVE -> out = out.filter { it.path != op.path }
                OpType.RENAME -> out = out.map {
                    if (it.path != op.path) it
                    else it.copy(name = op.arg, path = (if (folder.isEmpty()) "" else "$folder/") + op.arg)
                }
                OpType.MKDIR -> if (op.path.substringBeforeLast('/', "") == folder && out.none { it.path == op.path }) {
                    out = out + FileEntry(op.path.substringAfterLast('/'), op.path, true, null, System.currentTimeMillis() / 1000.0)
                }
                else -> {}
            }
        }
        return out
    }

    fun overlayDocuments(serverId: String, items: List<DocumentItem>): List<DocumentItem> {
        val gone = _pending.value.filter { it.serverId == serverId && it.type == OpType.DOC_DELETE }.map { it.path }.toSet()
        return items.filter { it.path !in gone }
    }

    private fun add(op: PendingOp) {
        synchronized(lock) {
            _pending.value = _pending.value + op
            persist()
        }
        kick()
    }

    private fun done(op: PendingOp) {
        synchronized(lock) {
            _pending.value = _pending.value.filter { it.id != op.id }
            persist()
        }
        if (op.type == OpType.DOC_UPLOAD) File(op.arg).delete()
    }

    /** True when nothing is left to send. */
    private suspend fun drain(): Boolean {
        val ctx = app ?: return true
        val unreachable = HashSet<String>()
        for (op in _pending.value) {
            if (op.serverId in unreachable) continue
            val store = SecureCredentialStore(ctx, op.serverId)
            if (store.profile() == null) { done(op); continue }
            val (net, session) = synchronized(lock) {
                clients.getOrPut(op.serverId) { NetworkClient(store).let { it to SessionRepository(store, it) } }
            }
            try {
                val api = net.getWorkingApi()
                if (!session.isLoggedIn()) session.login()
                val token = session.getBearerToken() ?: run { unreachable += op.serverId; null } ?: continue
                val code = send(api, token, op)
                when {
                    code in 200..299 -> done(op)
                    code == 404 && (op.type == OpType.DELETE || op.type == OpType.DOC_DELETE) -> done(op)
                    code == 401 -> { session.expire(); unreachable += op.serverId }
                    code == 408 || code == 429 || code >= 500 && code != 507 -> unreachable += op.serverId
                    else -> {
                        done(op)
                        val what = op.type.name.lowercase().replace("doc_", "").replaceFirstChar { it.uppercase() }
                        _failed.value = (listOf("$what ${op.path}: refused by the server ($code)") + _failed.value).take(20)
                    }
                }
            } catch (e: Exception) {
                unreachable += op.serverId
            }
        }
        return _pending.value.isEmpty()
    }

    private suspend fun send(api: StorageApi, token: String, op: PendingOp): Int = when (op.type) {
        OpType.DELETE -> api.deleteFile(token, DeleteRequest(op.path)).code()
        OpType.MKDIR -> api.mkdir(token, MkdirRequest(op.path)).code()
        OpType.MOVE -> api.move(token, MoveRequest(op.path, op.arg)).code()
        OpType.COPY -> api.copy(token, CopyRequest(op.path, op.arg)).code()
        OpType.RENAME -> api.rename(token, RenameRequest(op.path, op.arg)).code()
        OpType.DOC_DELETE -> api.deleteDocument(token, DeleteRequest(op.path)).code()
        OpType.DOC_MKDIR -> api.mkdirDocument(token, MkdirRequest(op.path)).code()
        OpType.DOC_UPLOAD -> {
            val file = File(op.arg)
            if (!file.exists()) 200
            else api.uploadDocument(
                token, op.path,
                MultipartBody.Part.createFormData(
                    "file", op.path.substringAfterLast('/'),
                    file.asRequestBody("application/octet-stream".toMediaTypeOrNull())
                )
            ).code()
        }
    }

    // Paths only, in app-private storage; no credentials are written here.
    private fun store(): File? = app?.let { File(it.filesDir, "outbox.json") }

    private fun persist() {
        val f = store() ?: return
        val a = JSONArray()
        _pending.value.forEach {
            a.put(JSONObject().put("id", it.id).put("s", it.serverId).put("t", it.type.name).put("p", it.path).put("a", it.arg))
        }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(f)
    }

    private fun load(): List<PendingOp> = try {
        val a = JSONArray(store()!!.readText())
        List(a.length()) {
            val o = a.getJSONObject(it)
            PendingOp(o.getString("id"), o.getString("s"), OpType.valueOf(o.getString("t")), o.getString("p"), o.optString("a"))
        }
    } catch (e: Exception) {
        emptyList()
    }
}
