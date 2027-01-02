package com.infdev.storageclient.engine

import android.content.Context
import android.media.MediaScannerConnection
import com.infdev.storageclient.backup.ExcludedFoldersStore
import uniffi.storage_engine.Engine
import uniffi.storage_engine.MediaItem
import uniffi.storage_engine.SyncState
import java.io.File

/** Works out which phone copies are safe to remove. Blocking: call off the main thread. */
object FreeSpace {

    data class Plan(val paths: List<String>, val bytes: Long, val note: String?)

    fun readAll(e: Engine): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        var start = 0u
        while (true) {
            val page = e.page(start, 500u)
            out.addAll(page)
            if (page.size < 500) return out
            start += 500u
        }
    }

    fun plan(context: Context): Plan {
        EngineHolder.scan(context)
        val engines = EngineHolder.all(context)
        if (engines.isEmpty()) return Plan(emptyList(), 0, "No server set up.")
        var unreachable = false
        val stores = engines.associate { it.first to ExcludedFoldersStore(context, it.first) }
        val states = engines.map { (id, e) ->
            // Ask the server what it really has; a stale "backed up" mark is not good enough to delete on.
            val verified = try { e.reconcileNow(); true } catch (t: Throwable) { unreachable = true; false }
            Triple(id, verified, try { readAll(e) } catch (t: Throwable) { emptyList() })
        }
        val byPath = states.map { s -> s.third.associateBy { it.localPath } }
        val candidates = states.flatMap { it.third }.filter { it.onDevice }.associateBy { it.localPath }

        val safe = candidates.values.filter { item ->
            var targets = 0
            val allHaveIt = states.indices.all { i ->
                val (id, verified, _) = states[i]
                val store = stores.getValue(id)
                if (!store.isConfirmed() || store.isExcluded(item.localPath)) true
                else {
                    targets++
                    verified && byPath[i][item.localPath]?.state == SyncState.SYNCED
                }
            }
            allHaveIt && targets > 0 && File(item.localPath).exists()
        }
        return Plan(
            safe.map { it.localPath }, safe.sumOf { it.size },
            if (unreachable) "Some servers could not be reached, so their items were left alone." else null
        )
    }

    fun delete(context: Context, paths: List<String>): Int {
        val removed = paths.filter { File(it).delete() }
        if (removed.isNotEmpty()) MediaScannerConnection.scanFile(context, removed.toTypedArray(), null, null)
        EngineHolder.scan(context)
        return removed.size
    }
}
