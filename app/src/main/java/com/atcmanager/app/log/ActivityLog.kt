package com.atcmanager.app.log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** In-memory activity log for the device detail screen's Log tab - not persisted across process death. */
object ActivityLog {
    private val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private const val MAX_ENTRIES = 500

    private val _entries = MutableStateFlow<List<String>>(emptyList())
    val entries = _entries.asStateFlow()

    @Synchronized // called from Bluetooth threads too
    fun add(message: String) {
        val line = "${formatter.format(Date())}  $message"
        _entries.value = (_entries.value + line).takeLast(MAX_ENTRIES)
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
    }
}
