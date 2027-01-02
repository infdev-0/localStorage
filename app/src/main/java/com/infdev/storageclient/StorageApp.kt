package com.infdev.storageclient

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.infdev.storageclient.media.CacheManager

/** Application class: gives the whole app ONE size-limited image loader (see CacheManager). */
class StorageApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = CacheManager.buildImageLoader(this)

    override fun onCreate() {
        super.onCreate()
        com.infdev.storageclient.data.Outbox.init(this)
        // Enforce the user's cache limit once per launch, off the main thread.
        Thread { CacheManager.trim(this) }.apply { priority = Thread.MIN_PRIORITY }.start()
    }
}
