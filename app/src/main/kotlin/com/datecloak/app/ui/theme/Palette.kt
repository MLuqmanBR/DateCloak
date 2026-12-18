package com.datecloak.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

data class AccentPalette(
    val id: String,
    val name: String,
    val primary: Long,
    val secondary: Long,
    val motif: String,
)

object Palettes {
    val all: List<AccentPalette> = listOf(
        AccentPalette("indigo_veil", "Indigo Veil", 0xFF6D5DF6, 0xFF5EEAD4, "Calm indigo with an aqua edge"),
        AccentPalette("teal_hush", "Teal Hush", 0xFF0E7C86, 0xFFF2B880, "Deep teal warmed by sand"),
        AccentPalette("amber_dusk", "Amber Dusk", 0xFFB4690E, 0xFF3F6C8E, "Burnt amber under dusk blue"),
        AccentPalette("rose_ember", "Rose Ember", 0xFFB3264F, 0xFFE0A458, "Rosewood with ember gold"),
        AccentPalette("forest_mist", "Forest Mist", 0xFF2F6B4F, 0xFFC9A227, "Forest green and old gold"),
        AccentPalette("iris_slate", "Iris Slate", 0xFF5B5BD6, 0xFF9AA4FF, "Iris over cool slate"),
    )

    fun byId(id: String?): AccentPalette? = all.firstOrNull { it.id == id }
}

/** Pure ARGB palette math so contrast can be unit-tested on the JVM. */
object PaletteMath {
    fun red(argb: Int): Int = (argb ushr 16) and 0xFF
    fun green(argb: Int): Int = (argb ushr 8) and 0xFF
    fun blue(argb: Int): Int = argb and 0xFF

    fun luminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * lin(red(argb)) + 0.7152 * lin(green(argb)) + 0.0722 * lin(blue(argb))
    }

    fun contrast(a: Int, b: Int): Double {
        val l1 = luminance(a)
        val l2 = luminance(b)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    fun bestOn(bg: Int): Int {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        return if (contrast(bg, white) >= contrast(bg, black)) white else black
    }

    fun hsl(argb: Int): FloatArray {
        val r = red(argb) / 255f
        val g = green(argb) / 255f
        val b = blue(argb) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2f
        var h: Float
        val s: Float
        if (max == min) {
            h = 0f
            s = 0f
        } else {
            val d = max - min
            s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
            h = when (max) {
                r -> ((g - b) / d + (if (g < b) 6f else 0f)) / 6f
                g -> ((b - r) / d + 2f) / 6f
                else -> ((r - g) / d + 4f) / 6f
            }
        }
        return floatArrayOf(h * 360f, s * 100f, l * 100f)
    }

    fun hslToArgb(hue: Float, sat: Float, light: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f / 360f
        val s = (sat / 100f).coerceIn(0f, 1f)
        val l = (light / 100f).coerceIn(0f, 1f)
        if (s == 0f) {
            val v = (l * 255f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val q = if (l < 0.5f) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        fun hue2rgb(t0: Float): Float {
            var t = t0
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 1f / 2f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        val r = (hue2rgb(h + 1f / 3f) * 255f).toInt().coerceIn(0, 255)
        val g = (hue2rgb(h) * 255f).toInt().coerceIn(0, 255)
        val b = (hue2rgb(h - 1f / 3f) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Ensures the colour has enough contrast against white or black. */
    fun readable(bg: Int, minimum: Double = 4.5): Int = bestOn(bg)
}

data class ToneSet(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiary: Int,
    val onTertiary: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val background: Int,
    val onBackground: Int,
    val surface: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
    val error: Int,
    val onError: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
)

object PaletteGenerator {
    fun tones(seedPrimary: Int, seedSecondary: Int, dark: Boolean): ToneSet {
        val p = PaletteMath.hsl(seedPrimary)
        val s = PaletteMath.hsl(seedSecondary)
        val hue = p[0]
        val sat = p[1].coerceIn(35f, 85f)
        val secHue = s[0]
        val secSat = s[1].coerceIn(30f, 80f)
        val terHue = (hue + 55f) % 360f
        val background = if (dark) PaletteMath.hslToArgb(hue, 16f, 7f) else PaletteMath.hslToArgb(hue, 22f, 98.5f)
        val surface = if (dark) PaletteMath.hslToArgb(hue, 16f, 9f) else PaletteMath.hslToArgb(hue, 24f, 99f)

        fun readableLight(targetHue: Float, targetSat: Float, baseLight: Float): Int {
            var l = baseLight
            var color = PaletteMath.hslToArgb(targetHue, targetSat, l)
            while (l > 22f && PaletteMath.contrast(color, surface) < 3.05) {
                l -= 2f
                color = PaletteMath.hslToArgb(targetHue, targetSat, l)
            }
            return color
        }

        val primary = if (dark) PaletteMath.hslToArgb(hue, sat, 72f)
        else readableLight(hue, sat, 42f)
        val secondary = if (dark) PaletteMath.hslToArgb(secHue, secSat, 70f)
        else readableLight(secHue, secSat, 40f)
        val tertiary = if (dark) PaletteMath.hslToArgb(terHue, 52f, 70f)
        else readableLight(terHue, 52f, 40f)
        val primaryContainer = if (dark) PaletteMath.hslToArgb(hue, sat, 28f)
        else PaletteMath.hslToArgb(hue, sat, 88f)
        val secondaryContainer = if (dark) PaletteMath.hslToArgb(secHue, secSat, 28f)
        else PaletteMath.hslToArgb(secHue, secSat, 88f)
        val tertiaryContainer = if (dark) PaletteMath.hslToArgb(terHue, 52f, 28f)
        else PaletteMath.hslToArgb(terHue, 52f, 88f)
        val surfaceVariant = if (dark) PaletteMath.hslToArgb(hue, 14f, 18f) else PaletteMath.hslToArgb(hue, 18f, 92f)
        val onSurface = if (dark) PaletteMath.hslToArgb(hue, 18f, 95f) else PaletteMath.hslToArgb(hue, 18f, 11f)
        val onSurfaceVariant = if (dark) PaletteMath.hslToArgb(hue, 12f, 78f) else PaletteMath.hslToArgb(hue, 12f, 36f)
        val outline = if (dark) PaletteMath.hslToArgb(hue, 10f, 56f) else PaletteMath.hslToArgb(hue, 10f, 48f)
        val error = if (dark) 0xFFFFB4AB.toInt() else 0xFFB3261E.toInt()
        val errorContainer = if (dark) 0xFF93000A.toInt() else 0xFFF9DEDC.toInt()
        return ToneSet(
            primary = primary, onPrimary = PaletteMath.bestOn(primary),
            primaryContainer = primaryContainer, onPrimaryContainer = PaletteMath.bestOn(primaryContainer),
            secondary = secondary, onSecondary = PaletteMath.bestOn(secondary),
            secondaryContainer = secondaryContainer, onSecondaryContainer = PaletteMath.bestOn(secondaryContainer),
            tertiary = tertiary, onTertiary = PaletteMath.bestOn(tertiary),
            tertiaryContainer = tertiaryContainer, onTertiaryContainer = PaletteMath.bestOn(tertiaryContainer),
            background = background, onBackground = PaletteMath.bestOn(background),
            surface = surface, onSurface = PaletteMath.bestOn(surface),
            surfaceVariant = surfaceVariant, onSurfaceVariant = PaletteMath.bestOn(surfaceVariant),
            outline = outline,
            error = error, onError = PaletteMath.bestOn(error),
            errorContainer = errorContainer, onErrorContainer = PaletteMath.bestOn(errorContainer),
        )
    }

    fun scheme(seedPrimary: Int, seedSecondary: Int, dark: Boolean): ColorScheme {
        val t = tones(seedPrimary, seedSecondary, dark)
        val c = { v: Int -> Color(v) }
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return (if (dark) darkColorScheme(
            primary = c(t.primary), onPrimary = c(t.onPrimary),
            primaryContainer = c(t.primaryContainer), onPrimaryContainer = c(t.onPrimaryContainer),
            secondary = c(t.secondary), onSecondary = c(t.onSecondary),
            secondaryContainer = c(t.secondaryContainer), onSecondaryContainer = c(t.onSecondaryContainer),
            tertiary = c(t.tertiary), onTertiary = c(t.onTertiary),
            tertiaryContainer = c(t.tertiaryContainer), onTertiaryContainer = c(t.onTertiaryContainer),
            background = c(t.background), onBackground = c(t.onBackground),
            surface = c(t.surface), onSurface = c(t.onSurface),
            surfaceVariant = c(t.surfaceVariant), onSurfaceVariant = c(t.onSurfaceVariant),
            outline = c(t.outline),
            error = c(t.error), onError = c(t.onError),
            errorContainer = c(t.errorContainer), onErrorContainer = c(t.onErrorContainer),
        ) else lightColorScheme(
            primary = c(t.primary), onPrimary = c(t.onPrimary),
            primaryContainer = c(t.primaryContainer), onPrimaryContainer = c(t.onPrimaryContainer),
            secondary = c(t.secondary), onSecondary = c(t.onSecondary),
            secondaryContainer = c(t.secondaryContainer), onSecondaryContainer = c(t.onSecondaryContainer),
            tertiary = c(t.tertiary), onTertiary = c(t.onTertiary),
            tertiaryContainer = c(t.tertiaryContainer), onTertiaryContainer = c(t.onTertiaryContainer),
            background = c(t.background), onBackground = c(t.onBackground),
            surface = c(t.surface), onSurface = c(t.onSurface),
            surfaceVariant = c(t.surfaceVariant), onSurfaceVariant = c(t.onSurfaceVariant),
            outline = c(t.outline),
            error = c(t.error), onError = c(t.onError),
            errorContainer = c(t.errorContainer), onErrorContainer = c(t.onErrorContainer),
        )).copy(
            surfaceContainer = c(if (dark) PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 14f, 12f)
            else PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 20f, 96f)),
            surfaceContainerHigh = c(if (dark) PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 14f, 15f)
            else PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 20f, 94f)),
            surfaceContainerLow = c(if (dark) PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 14f, 10f)
            else PaletteMath.hslToArgb(PaletteMath.hsl(t.surface)[0], 20f, 98f)),
        )
    }

    fun customSeed(hue: Int, saturation: Int, lightness: Int): Int =
        PaletteMath.hslToArgb(hue.toFloat(), saturation.toFloat(), lightness.toFloat())
}
