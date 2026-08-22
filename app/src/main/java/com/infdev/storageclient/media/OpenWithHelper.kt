package com.infdev.storageclient.media

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider

/** Opens the system "Open with..." chooser for a local file via FileProvider. */
fun openFileWithSystemPicker(context: Context, item: LocalMediaItem) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", item.file)
    val mimeType = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(item.file.extension.lowercase()) ?: "*/*"

    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    context.startActivity(Intent.createChooser(intent, "Open with"))
}
