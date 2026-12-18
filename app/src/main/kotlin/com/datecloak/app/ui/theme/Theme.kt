package com.datecloak.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.datecloak.app.data.ThemeMode

@Composable
fun DateCloakTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    accentPreset: String? = "indigo_veil",
    customSeed: Long? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        customSeed != null -> {
            val seed = customSeed.toInt()
            val sec = PaletteMath.hslToArgb((PaletteMath.hsl(seed)[0] + 45f) % 360f, 55f, 55f)
            PaletteGenerator.scheme(seed, sec, dark)
        }
        else -> {
            val p = Palettes.byId(accentPreset) ?: Palettes.all.first()
            PaletteGenerator.scheme(p.primary.toInt(), p.secondary.toInt(), dark)
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
