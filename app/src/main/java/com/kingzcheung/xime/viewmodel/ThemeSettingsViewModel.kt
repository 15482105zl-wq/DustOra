package com.kingzcheung.xime.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.KeyboardColorScheme
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Dustan 精简版：皮肤只留 6 个（默认黑白、iOS、夜光机械、液态玻璃、极光渐变、水墨国风）。
 * 旧的莫奈取色、透明玻璃、淡紫、柔和蓝与 6 套单色相主题不再进列表（定义保留在代码里）。
 */
internal val OFFERED_THEMES = setOf(
    com.kingzcheung.xime.ui.theme.PureBlackTheme.ID,
    "ios",
    "dustan_glow",
    "dustan_liquid_glass",
    "dustan_aurora",
    "dustan_ink",
)

data class ThemeUiState(
    val darkMode: Int = 1,
    val colorTheme: String = SettingsPreferences.defaultKeyboardTheme,
    val colorThemes: List<KeyboardColorScheme> = KeyboardThemes.themes.filter { it.id in OFFERED_THEMES },
)

class ThemeSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    
    private val _uiState = MutableStateFlow(ThemeUiState(
        darkMode = SettingsPreferences.getDarkMode(context),
        colorTheme = SettingsPreferences.getKeyboardTheme(context),
    ))
    val uiState: StateFlow<ThemeUiState> = _uiState.asStateFlow()
    
    fun setDarkMode(mode: Int) {
        SettingsPreferences.setDarkMode(context, mode)
        _uiState.update { it.copy(darkMode = mode) }
    }
    
    /** 主题列表变了（选了自己的图片）后重新取。 */
    fun refreshThemes() {
        _uiState.update { it.copy(colorThemes = KeyboardThemes.themes.filter { theme -> theme.id in OFFERED_THEMES }) }
    }

    fun setColorTheme(themeId: String) {
        SettingsPreferences.setKeyboardTheme(context, themeId)
        _uiState.update { it.copy(colorTheme = themeId) }
    }
}
