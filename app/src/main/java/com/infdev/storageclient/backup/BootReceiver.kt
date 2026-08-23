package com.infdev.storageclient.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.infdev.storageclient.data.SecureCredentialStore

/**
 * BOOT_COMPLETED is one of the platform's explicit exemptions for starting
 * a foreground service from the background, so this is a safe place to
 * resume continuous sync after a restart - unlike trying to start it from
 * a WorkManager background execution, which is not a guaranteed-allowed
 * context on Android 12+.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val credentialStore = SecureCredentialStore(context)
        if (credentialStore.isPaired()) {
            BackgroundSyncService.start(context)
        }
    }
}
