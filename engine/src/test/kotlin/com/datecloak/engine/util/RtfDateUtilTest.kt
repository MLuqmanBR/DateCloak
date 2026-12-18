package com.datecloak.engine.util

import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class RtfDateUtilTest {
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")

    @Test
    fun rewritesAllFourRtfDateGroups() {
        val input = File(corpusRoot, "docs/rtf.rtf").readText()
        val result = RtfDateUtil.update(input, target)
        assertEquals(4, result.replacements)
        for (word in listOf("creatim", "revtim", "printim", "buptim")) {
            assertTrue(
                "missing rewritten \\$word",
                result.rtf.contains("\\$word\\yr2026\\mo12\\dy17\\hr20\\min34\\sec59"),
            )
        }
        for (old in listOf("\\yr2001", "\\yr2002", "\\yr2003", "\\yr2004")) {
            assertFalse(result.rtf.contains(old))
        }
        assertTrue(result.rtf.startsWith("{\\rtf1\\ansi\\deff0"))
        assertTrue(result.rtf.contains("{\\title Timestamp Proof}"))
        assertTrue(result.rtf.contains("Timestamp proof RTF document.\\par}"))
        assertEquals(count(result.rtf, '{'), count(result.rtf, '}'))
    }

    @Test
    fun singleDigitComponentsAreNotZeroPadded() {
        val target2 = TargetMoment.fromLocal(LocalDateTime.parse("2026-01-02T03:04:05"), "Asia/Kolkata")
        val input = "{\\rtf1{\\info{\\creatim\\yr2001\\mo2\\dy3\\hr4\\min5\\sec6}}body}"
        val result = RtfDateUtil.update(input, target2)
        assertEquals(1, result.replacements)
        assertEquals("{\\rtf1{\\info{\\creatim\\yr2026\\mo1\\dy2\\hr3\\min4\\sec5}}body}", result.rtf)
    }

    @Test
    fun noDateGroupsLeavesDocumentUntouched() {
        val input = "{\\rtf1\\ansi hello world}"
        val result = RtfDateUtil.update(input, target)
        assertEquals(0, result.replacements)
        assertEquals(input, result.rtf)
    }

    @Test
    fun secondPassProducesIdenticalOutput() {
        val input = File(corpusRoot, "docs/rtf.rtf").readText()
        val first = RtfDateUtil.update(input, target)
        val second = RtfDateUtil.update(first.rtf, target)
        assertEquals(first.rtf, second.rtf)
        assertEquals(4, second.replacements)
    }

    private fun count(s: String, c: Char): Int = s.count { it == c }
}
