package ru.obmer.sketch.ui.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ru.obmer.geometry.SnapSettings

enum class FieldTheme { SUN, BASEMENT }

data class AppSettings(
    val theme: FieldTheme = FieldTheme.SUN,
    val snapPoints: Boolean = true,
    val snapAngles: Boolean = true,
    val snapGrid: Boolean = false,
    val gridStepMm: Int = 100,
) {
    fun snap() = SnapSettings(toPoints = snapPoints, toAngles = snapAngles, toGrid = snapGrid, gridStepMm = gridStepMm.toDouble())
}

/** Настройки (SharedPreferences) с наблюдаемым состоянием. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state

    private fun read() = AppSettings(
        theme = runCatching { FieldTheme.valueOf(prefs.getString("theme", FieldTheme.SUN.name)!!) }.getOrDefault(FieldTheme.SUN),
        snapPoints = prefs.getBoolean("snapPoints", true),
        snapAngles = prefs.getBoolean("snapAngles", true),
        snapGrid = prefs.getBoolean("snapGrid", false),
        gridStepMm = prefs.getInt("gridStepMm", 100),
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_state.value)
        prefs.edit()
            .putString("theme", s.theme.name)
            .putBoolean("snapPoints", s.snapPoints)
            .putBoolean("snapAngles", s.snapAngles)
            .putBoolean("snapGrid", s.snapGrid)
            .putInt("gridStepMm", s.gridStepMm)
            .apply()
        _state.value = s
    }
}
