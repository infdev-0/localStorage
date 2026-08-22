package com.infdev.storageclient.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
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
}
