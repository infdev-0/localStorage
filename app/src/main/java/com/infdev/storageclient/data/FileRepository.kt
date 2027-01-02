package com.infdev.storageclient.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

class FileRepository(
    private val networkClient: NetworkClient,
    private val sessionRepository: SessionRepository
) {

    /** Works offline too: the last listing with the not-yet-sent changes applied to it. */
    suspend fun listFiles(path: String = ""): Result<List<FileEntry>> {
        val server = serverId() ?: return Result.failure(IllegalStateException("No server set up."))
        val cacheKey = "$server:$path"
        val fresh: Result<List<FileEntry>> = authed { t, api ->
            val response = api.listFiles(t, path)
            if (response.isSuccessful && response.body() != null) Result.success(response.body()!!.entries)
            else Result.failure(httpError("List", response.code()))
        }
        fresh.onSuccess { listings[cacheKey] = it }
        val base = fresh.getOrNull() ?: listings[cacheKey] ?: return fresh
        return Result.success(Outbox.overlayFiles(server, path, base))
    }

    suspend fun uploadFile(remotePath: String, localFile: File): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val requestBody = localFile.asRequestBody("application/octet-stream".toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("file", localFile.name, requestBody)
            val response = api.uploadFile(token, remotePath, part)
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Upload failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadFile(remotePath: String, destination: File): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.downloadFile(token, remotePath)
            if (response.isSuccessful && response.body() != null) {
                response.body()!!.byteStream().use { input ->
                    destination.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                Result.success(Unit)
            } else {
                Result.failure(Exception("Download failed: ${response.code()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Changes are recorded and return at once; Outbox sends them, and keeps them until the server has them.
    suspend fun deleteFile(remotePath: String): Result<Unit> = queue(OpType.DELETE, remotePath)
    suspend fun mkdir(path: String): Result<Unit> = queue(OpType.MKDIR, path)
    suspend fun move(source: String, destination: String): Result<Unit> = queue(OpType.MOVE, source, destination)
    suspend fun copy(source: String, destination: String): Result<Unit> = queue(OpType.COPY, source, destination)
    suspend fun rename(path: String, newName: String): Result<Unit> = queue(OpType.RENAME, path, newName)

    private fun queue(type: OpType, path: String, arg: String = ""): Result<Unit> {
        val server = serverId() ?: return Result.failure(IllegalStateException("No server set up."))
        Outbox.enqueue(server, type, path, arg)
        return Result.success(Unit)
    }

    private fun serverId(): String? = sessionRepository.serverId()

    // ---- Documents control (server-side scoped to its Documents folder) ----

    private suspend inline fun <T> authed(block: (token: String, api: StorageApi) -> Result<T>): Result<T> {
        return try {
            val api = networkClient.getWorkingApi()
            if (sessionRepository.getBearerToken() == null) sessionRepository.login()
            val token = sessionRepository.getBearerToken()
                ?: return Result.failure(IllegalStateException("Not logged in."))
            block(token, api)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun httpError(what: String, code: Int): Exception {
        if (code == 401) sessionRepository.expire()
        return Exception(
        when (code) {
            507 -> "The server is out of allotted storage."
            403 -> "Deleting is disabled on the server."
            413 -> "File is larger than the server's upload limit."
            415 -> "Photos and videos go through the Gallery, not Documents."
            409 -> "That name is already taken or the folder isn't empty."
            else -> "$what failed: $code"
        }
        )
    }

    suspend fun documentsInfo(): Result<DocumentsInfo> = authed { t, api ->
        val r = api.documentsInfo(t)
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!)
        else Result.failure(httpError("Info", r.code()))
    }

    suspend fun listDocuments(path: String = ""): Result<List<DocumentItem>> {
        val server = serverId() ?: return Result.failure(IllegalStateException("No server set up."))
        val cacheKey = "$server:$path"
        val fresh: Result<List<DocumentItem>> = authed { t, api ->
            val r = api.listDocuments(t, path)
            if (r.isSuccessful && r.body() != null) Result.success(r.body()!!.items)
            else Result.failure(httpError("List", r.code()))
        }
        fresh.onSuccess { documentListings[cacheKey] = it }
        val base = fresh.getOrNull() ?: documentListings[cacheKey] ?: return fresh
        return Result.success(Outbox.overlayDocuments(server, base))
    }

    /**
     * [path] is relative to the Documents folder. Sent right away; if the server can't be reached
     * the bytes are copied aside and sent later.
     */
    suspend fun uploadDocument(path: String, fileName: String, body: RequestBody): Result<Unit> {
        val sent: Result<Unit> = authed { t, api ->
            val part = MultipartBody.Part.createFormData("file", fileName, body)
            val r = api.uploadDocument(t, path, part)
            if (r.isSuccessful) Result.success(Unit) else Result.failure(httpError("Upload", r.code()))
        }
        val error = sent.exceptionOrNull()
        val offline = error is java.io.IOException || error is IllegalStateException
        val server = serverId()
        if (offline && server != null && Outbox.enqueueUpload(server, path, body)) return Result.success(Unit)
        return sent
    }

    suspend fun mkdirDocument(path: String): Result<Unit> = queue(OpType.DOC_MKDIR, path)
    suspend fun deleteDocument(path: String): Result<Unit> = queue(OpType.DOC_DELETE, path)

    // ---- Storage quota ----

    suspend fun quota(): Result<QuotaInfo> = authed { t, api ->
        val r = api.quota(t)
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!)
        else Result.failure(httpError("Quota", r.code()))
    }

    private val listings = java.util.concurrent.ConcurrentHashMap<String, List<FileEntry>>()
    private val documentListings = java.util.concurrent.ConcurrentHashMap<String, List<DocumentItem>>()
}
