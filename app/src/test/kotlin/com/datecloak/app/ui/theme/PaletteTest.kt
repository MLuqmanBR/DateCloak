package com.datecloak.app.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PaletteTest {
    private fun checkPair(name: String, fg: Int, bg: Int, minimum: Double, failures: MutableList<String>) {
        val ratio = PaletteMath.contrast(fg, bg)
        if (ratio < minimum) failures += "$name contrast=${"%.2f".format(ratio)} < $minimum (fg=${"%08X".format(fg)} bg=${"%08X".format(bg)})"
    }

    private fun checkToneSet(label: String, t: ToneSet, failures: MutableList<String>) {
        checkPair("$label primary/onPrimary", t.onPrimary, t.primary, 4.5, failures)
        checkPair("$label primaryContainer/onPrimaryContainer", t.onPrimaryContainer, t.primaryContainer, 4.5, failures)
        checkPair("$label secondary/onSecondary", t.onSecondary, t.secondary, 4.5, failures)
        checkPair("$label secondaryContainer/onSecondaryContainer", t.onSecondaryContainer, t.secondaryContainer, 4.5, failures)
        checkPair("$label tertiary/onTertiary", t.onTertiary, t.tertiary, 4.5, failures)
        checkPair("$label tertiaryContainer/onTertiaryContainer", t.onTertiaryContainer, t.tertiaryContainer, 4.5, failures)
        checkPair("$label background/onBackground", t.onBackground, t.background, 4.5, failures)
        checkPair("$label surface/onSurface", t.onSurface, t.surface, 4.5, failures)
        checkPair("$label surfaceVariant/onSurfaceVariant", t.onSurfaceVariant, t.surfaceVariant, 4.5, failures)
        checkPair("$label error/onError", t.onError, t.error, 4.5, failures)
        checkPair("$label errorContainer/onErrorContainer", t.onErrorContainer, t.errorContainer, 4.5, failures)
        checkPair("$label primary/surface UI", t.primary, t.surface, 3.0, failures)
    }

    @Test
    fun curatedPalettesMeetContrastInLightAndDark() {
        val failures = mutableListOf<String>()
        for (p in Palettes.all) {
            for (dark in listOf(false, true)) {
                val t = PaletteGenerator.tones(p.primary.toInt(), p.secondary.toInt(), dark)
                checkToneSet("${p.id}/${if (dark) "dark" else "light"}", t, failures)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun twentySeedsMeetContrastInLightAndDark() {
        val failures = mutableListOf<String>()
        val random = Random(42)
        repeat(20) { i ->
            val seed = random.nextInt() or (0xFF shl 24)
            val sec = random.nextInt() or (0xFF shl 24)
            for (dark in listOf(false, true)) {
                val t = PaletteGenerator.tones(seed, sec, dark)
                checkToneSet("seed$i/${"#%06X".format(seed and 0xFFFFFF)}/${if (dark) "dark" else "light"}", t, failures)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
