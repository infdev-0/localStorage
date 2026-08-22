package com.infdev.storageclient.data

data class LoginRequest(val api_key: String, val login_code: String)
data class LoginResponse(val access_token: String, val token_type: String, val expires_in_minutes: Int)

data class FileEntry(
    val name: String,
    val path: String,
    val is_dir: Boolean,
    val size: Long?,
    val modified: Double
)

data class FileListResponse(val path: String, val entries: List<FileEntry>)

data class DeleteRequest(val path: String)
data class MkdirRequest(val path: String)
data class MoveRequest(val source: String, val destination: String)
data class CopyRequest(val source: String, val destination: String)
data class RenameRequest(val path: String, val new_name: String)

data class HealthResponse(val status: String, val paired: Boolean)
