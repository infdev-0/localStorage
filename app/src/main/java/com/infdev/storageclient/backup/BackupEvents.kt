package com.infdev.storageclient.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A single process-wide "something about backup state changed" signal.
 * BackupStateStore can be instantiated separately by the Activity and by
 * the background Service (different objects, same process) - a plain
 * instance-level StateFlow wouldn't be seen across those instances, but
 * this singleton is shared by all of them, so:
 *   - the Service marks a file backed up in the background
 *   - this bus ticks
 *   - any Composable currently collecting it recomposes and re-reads the
 *     now-current backed-up status directly from BackupStateStore
 * No payload is needed - it's a "check again" nudge, not a value to consume.
 */
object BackupEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }
}
