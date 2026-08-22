package com.infdev.storageclient.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.FileRepository
import java.io.File

private const val DOWNLOAD_CHANNEL_ID = "download_status"

/**
 * Downloads a Cloud-Only file back to its expected local path (the same
 * path ManageThumbnailResolver would derive), so the moment the download
 * finishes the file is a completely normal on-device file again - already
 * marked backed-up, already thumbnail-cacheable, no special-casing needed
 * anywhere else in the app.
 */
object DownloadHelper {

    suspend fun downloadToDevice(
        context: Context,
        fileRepository: FileRepository,
        backupStateStore: BackupStateStore,
        remotePath: String,
        destination: File
    ): Result<File> {
        destination.parentFile?.mkdirs()
        val result = fileRepository.downloadFile(remotePath, destination)
        return if (result.isSuccess) {
            backupStateStore.markBackedUp(destination.absolutePath, destination.lastModified())
            notifyDownloadComplete(context, destination.name)
            Result.success(destination)
        } else {
            Result.failure(result.exceptionOrNull() ?: Exception("Download failed"))
        }
    }

    private fun notifyDownloadComplete(context: Context, fileName: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                "Download status",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download complete")
            .setContentText(fileName)
            .setAutoCancel(true)
            .build()

        manager.notify(2001, notification)
    }
}
