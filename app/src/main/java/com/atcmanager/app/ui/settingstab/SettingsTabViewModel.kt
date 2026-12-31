package com.atcmanager.app.ui.settingstab

import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.firmware.FirmwareSourceResolver
import kotlinx.coroutines.flow.update
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.GithubBinUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal const val CHECKING = "Checking…"

/** [stored] can be flashed without internet. */
data class Downloads(val stored: Set<FirmwareSource> = emptySet(), val busy: Set<FirmwareSource> = emptySet(), val error: String? = null)

class SettingsTabViewModel(private val updater: GithubBinUpdater, private val resolver: FirmwareSourceResolver) : ViewModel() {
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()
    private val _stockStatus = MutableStateFlow("")
    val stockStatus: StateFlow<String> = _stockStatus.asStateFlow()

    private val _downloads = MutableStateFlow(Downloads())
    val downloads: StateFlow<Downloads> = _downloads.asStateFlow()

    init {
        viewModelScope.launch { findStored() }
        checkCustom()
        checkStock()
    }

    fun checkCustom() {
        check(_status) {
            FirmwareCatalog.refreshPvvx(updater)
            val newer = FirmwareCatalog.options.value.pvvxUpdateFor(FirmwareCatalog.BUNDLED_PVVX_VERSION)
            if (newer == null) "Up to date."
            else "New version: $newer"
        }
    }

    fun checkStock() {
        check(_stockStatus) {
            FirmwareCatalog.refreshStock(updater)
            findStored()
            when (val count = FirmwareCatalog.options.value.stock.newCount) {
                0 -> "No new versions."
                1 -> "1 new version."
                else -> "$count new versions."
            }
        }
    }

    private suspend fun findStored() {
        val stored = FirmwareCatalog.stockVersions(FirmwareCatalog.options.value.stock).map { it.option.source }.filter { resolver.isStored(it) }
        _downloads.update { it.copy(stored = it.stored + stored) }
    }

    fun download(sources: List<FirmwareSource>) {
        val wanted = sources.filter { it !in _downloads.value.stored && it !in _downloads.value.busy }
        _downloads.update { it.copy(busy = it.busy + wanted, error = null) }
        wanted.forEach { source ->
            viewModelScope.launch {
                val error = try {
                    resolver.resolve(source)
                    if (resolver.isStored(source)) null else "the file is damaged"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "no connection"
                }
                _downloads.update {
                    it.copy(
                        stored = if (error == null) it.stored + source else it.stored, busy = it.busy - source,
                        error = error?.let { reason -> "Download failed: $reason" } ?: it.error
                    )
                }
            }
        }
    }

    private fun check(result: MutableStateFlow<String>, action: suspend () -> String) {
        viewModelScope.launch {
            result.value = CHECKING
            result.value = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Could not check GitHub: ${e.message}"
            }
        }
    }

    companion object {
        fun factory(updater: GithubBinUpdater, resolver: FirmwareSourceResolver) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsTabViewModel(updater, resolver) as T
        }
    }
}
