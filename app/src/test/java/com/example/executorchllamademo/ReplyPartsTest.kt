package com.example.executorchllamademo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPartsTest {

    @Test
    fun mealAdvice_warningsBodyAndDisclaimer() {
        val text = "⚠️ Allergy alert: Samosa often contains gluten. Please check the ingredients before eating.\n" +
            "Note: Hamburger is usually not vegetarian.\n" +
            "Samosa is high in calories. Lighter swap: try idli. ${SafetyFilter.DISCLAIMER}"
        val p = ReplyParts.of(text)
        assertEquals(2, p.warnings.size)
        assertTrue(p.warnings[0].startsWith("Allergy alert: Samosa"))
        assertEquals("Note: Hamburger is usually not vegetarian.", p.warnings[1])
        assertEquals("Samosa is high in calories. Lighter swap: try idli.", p.body)
        assertTrue(p.hasDisclaimer)
        assertFalse(p.urgent)
    }

    @Test
    fun urgentReply_isFlagged() {
        val p = ReplyParts.of(SafetyFilter.withDisclaimer(SafetyFilter.URGENT_REPLY))
        assertTrue(p.urgent)
        assertTrue(p.hasDisclaimer)
        assertEquals(SafetyFilter.URGENT_REPLY, p.body)
    }

    @Test
    fun plainChat_isJustBody() {
        val p = ReplyParts.of("Oats with fruit give lasting energy.")
        assertTrue(p.warnings.isEmpty())
        assertFalse(p.hasDisclaimer)
        assertEquals("Oats with fruit give lasting energy.", p.body)
    }

    @Test
    fun warningLaterInText_staysInBody() {
        val p = ReplyParts.of("Body first.\n⚠️ not a leading warning")
        assertTrue(p.warnings.isEmpty())
        assertTrue(p.body.contains("not a leading warning"))
    }
}
