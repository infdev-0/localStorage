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

// --- Documents control (scoped "allotted directory"; see server/backend/documents.py) ---
data class DocumentItem(
    val path: String,        // relative to the server's Documents folder
    val name: String,
    val is_dir: Boolean,
    val size: Long?,
    val modified: Double
)
data class DocumentsResponse(val folder: String, val items: List<DocumentItem>)
data class DocumentsInfo(val folder: String, val allow_delete: Boolean, val max_upload_mb: Int)

// --- Storage quota ("allot a limit to localStorage"); bytes. limit == null means unlimited. ---
data class QuotaInfo(val used: Long, val limit: Long?, val free: Long, val disk_free: Long, val disk_total: Long)
data class QuotaRequest(val limit_gb: Double?)
