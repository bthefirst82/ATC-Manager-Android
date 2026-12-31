package com.atcmanager.app.registry

sealed class DeviceState {
    data class Discovered(val original: Boolean?) : DeviceState() // original == null: format not yet resolved
    data class Identified(val original: Boolean) : DeviceState()
    object Activated : DeviceState()
    object Flashing : DeviceState()
    object Flashed : DeviceState()
    object AlreadyCustom : DeviceState()

    companion object {
        fun fromLabel(label: String): DeviceState = when (label) {
            "activated" -> Activated
            "flashing" -> Flashing
            "flashed" -> Flashed
            "already_custom" -> AlreadyCustom
            "identified_original" -> Identified(original = true)
            "identified_custom" -> Identified(original = false)
            else -> Discovered(original = null)
        }

        fun toLabel(state: DeviceState): String = when (state) {
            is Activated -> "activated"
            is Flashing -> "flashing"
            is Flashed -> "flashed"
            is AlreadyCustom -> "already_custom"
            is Identified -> if (state.original) "identified_original" else "identified_custom"
            is Discovered -> "discovered"
        }
    }
}
