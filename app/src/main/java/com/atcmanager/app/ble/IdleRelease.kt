package com.atcmanager.app.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Lets go of the sensor while the app isn't visible: a connected sensor uses more battery and
 * doesn't broadcast its readings. Work that is still running, like a flash, is finished first.
 */
class IdleRelease(private val scope: CoroutineScope, private val release: suspend () -> Unit) {
    private var job: Job? = null
    private var released = true // nothing is connected before the first time

    fun onHidden(busy: Flow<Boolean>) {
        job?.cancel()
        // Keeps watching: work that starts or ends while hidden must not leave a connection behind.
        job = scope.launch {
            busy.distinctUntilChanged().collectLatest { isBusy ->
                if (!isBusy) {
                    release()
                    released = true
                }
            }
        }
    }

    /** True when the connection was released, so it has to be made again. */
    fun onShown(): Boolean {
        job?.cancel()
        job = null
        return released.also { released = false }
    }
}
