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

    suspend fun listFiles(path: String = ""): Result<List<FileEntry>> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.listFiles(token, path)
            if (response.isSuccessful && response.body() != null) {
                Result.success(response.body()!!.entries)
            } else {
                Result.failure(Exception("Failed to list files: ${response.code()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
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

    suspend fun deleteFile(remotePath: String): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.deleteFile(token, DeleteRequest(remotePath))
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Delete failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun mkdir(path: String): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.mkdir(token, MkdirRequest(path))
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Create folder failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun move(source: String, destination: String): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.move(token, MoveRequest(source, destination))
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Move failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun copy(source: String, destination: String): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.copy(token, CopyRequest(source, destination))
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Copy failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rename(path: String, newName: String): Result<Unit> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            val api = networkClient.getWorkingApi()
            val response = api.rename(token, RenameRequest(path, newName))
            if (response.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Rename failed: ${response.code()}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- Documents control (server-side scoped to its Documents folder) ----

    private suspend inline fun <T> authed(block: (token: String, api: StorageApi) -> Result<T>): Result<T> {
        val token = sessionRepository.getBearerToken()
            ?: return Result.failure(IllegalStateException("Not logged in."))
        return try {
            block(token, networkClient.getWorkingApi())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun httpError(what: String, code: Int): Exception = Exception(
        when (code) {
            507 -> "The server is out of allotted storage."
            403 -> "Deleting is disabled on the server."
            413 -> "File is larger than the server's upload limit."
            415 -> "Photos and videos go through the Gallery, not Documents."
            409 -> "That name is already taken or the folder isn't empty."
            else -> "$what failed: $code"
        }
    )

    suspend fun documentsInfo(): Result<DocumentsInfo> = authed { t, api ->
        val r = api.documentsInfo(t)
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!)
        else Result.failure(httpError("Info", r.code()))
    }

    suspend fun listDocuments(path: String = ""): Result<List<DocumentItem>> = authed { t, api ->
        val r = api.listDocuments(t, path)
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!.items)
        else Result.failure(httpError("List", r.code()))
    }

    /** [path] is relative to the Documents folder, e.g. "Notes/todo.pdf". [body] is streamed. */
    suspend fun uploadDocument(path: String, fileName: String, body: RequestBody): Result<Unit> = authed { t, api ->
        val part = MultipartBody.Part.createFormData("file", fileName, body)
        val r = api.uploadDocument(t, path, part)
        if (r.isSuccessful) Result.success(Unit) else Result.failure(httpError("Upload", r.code()))
    }

    suspend fun mkdirDocument(path: String): Result<Unit> = authed { t, api ->
        val r = api.mkdirDocument(t, MkdirRequest(path))
        if (r.isSuccessful) Result.success(Unit) else Result.failure(httpError("Create folder", r.code()))
    }

    suspend fun deleteDocument(path: String): Result<Unit> = authed { t, api ->
        val r = api.deleteDocument(t, DeleteRequest(path))
        if (r.isSuccessful) Result.success(Unit) else Result.failure(httpError("Delete", r.code()))
    }

    // ---- Storage quota ----

    suspend fun quota(): Result<QuotaInfo> = authed { t, api ->
        val r = api.quota(t)
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!)
        else Result.failure(httpError("Quota", r.code()))
    }

    /** [limitGb] null or 0 = unlimited. */
    suspend fun setQuota(limitGb: Double?): Result<QuotaInfo> = authed { t, api ->
        val r = api.setQuota(t, QuotaRequest(limitGb))
        if (r.isSuccessful && r.body() != null) Result.success(r.body()!!)
        else Result.failure(httpError("Set limit", r.code()))
    }
}
