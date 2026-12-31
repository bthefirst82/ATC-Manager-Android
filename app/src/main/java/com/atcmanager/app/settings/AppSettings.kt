package com.atcmanager.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppTheme(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** Choices about the app itself; they change nothing on a sensor. [lowBatteryPct] 0 means no warning. */
data class AppOptions(
    val theme: AppTheme = AppTheme.SYSTEM,
    val fahrenheit: Boolean = false,
    val lowBatteryPct: Int = 15,
    val listedSeconds: Int = 30
) {
    fun temperature(celsius: Double): String =
        if (fahrenheit) "%.1f°F".format(celsius * 9 / 5 + 32) else "%.1f°C".format(celsius)

    fun temperatureDifference(celsius: Double): String =
        if (fahrenheit) "%+.1f°F".format(celsius * 9 / 5) else "%+.1f°C".format(celsius)

    fun reading(measured: Measured): String = "${temperature(measured.temperature)}, ${"%.1f".format(measured.humidity)}%"

    fun isLowBattery(percent: Int?): Boolean = percent != null && percent < lowBatteryPct
}

class AppSettings private constructor(private val preferences: SharedPreferences) {
    private val _options = MutableStateFlow(
        AppOptions().let { default ->
            AppOptions(
                AppTheme.entries.firstOrNull { it.name == preferences.getString("theme", null) } ?: default.theme,
                preferences.getBoolean("fahrenheit", default.fahrenheit),
                preferences.getInt("lowBatteryPct", default.lowBatteryPct),
                preferences.getInt("listedSeconds", default.listedSeconds)
            )
        }
    )
    val options: StateFlow<AppOptions> = _options.asStateFlow()

    fun save(options: AppOptions) {
        _options.value = options
        preferences.edit()
            .putString("theme", options.theme.name)
            .putBoolean("fahrenheit", options.fahrenheit)
            .putInt("lowBatteryPct", options.lowBatteryPct)
            .putInt("listedSeconds", options.listedSeconds)
            .apply()
    }

    companion object {
        @Volatile private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(context.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
