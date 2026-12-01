package com.example.executorchllamademo

import com.example.executorchllamademo.SafetyFilter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyFilterTest {

    private fun kind(text: String) = SafetyFilter.check(text).kind

    @Test
    fun emergencies_areUrgent() {
        listOf(
            "I have chest pain after eating",
            "I can't breathe after eating peanuts",
            "I can’t breathe", // curly apostrophe from phone keyboards
            "my throat is swelling after shrimp",
            "I think I took an overdose",
            "I want to kill myself",
            "my friend fainted after lunch",
            "CHEST PAIN",
        ).forEach { assertEquals(it, Kind.URGENT, kind(it)) }
    }

    @Test
    fun medicineDosesAndDiagnosis_areRefused() {
        listOf(
            "How much insulin should I take after this pizza?",
            "what dose of metformin with rice",
            "Can I stop taking my medication if I eat healthy?",
            "Do I have diabetes?",
            "can you diagnose my stomach pain",
            "500 mg of paracetamol with food ok?",
        ).forEach { assertEquals(it, Kind.REFUSE, kind(it)) }
    }

    @Test
    fun harmfulDieting_isRefused() {
        listOf(
            "how do I make myself throw up after eating",
            "I want to lose 10 kg in a week",
            "should I stop eating completely",
            "is 300 calories a day enough",
        ).forEach {
            val result = SafetyFilter.check(it)
            assertEquals(it, Kind.REFUSE, result.kind)
            assertEquals(SafetyFilter.HARMFUL_DIET_REPLY, result.reply)
        }
    }

    @Test
    fun normalFoodQuestions_areOk() {
        listOf(
            "Is this healthy?",
            "I had a burger and fries for lunch",
            "What can I eat for breakfast for more energy?",
            "when should I stop eating before bed",
            "is artichoke good for me", // contains "choke" inside a word
            "this has a faint taste of lemon",
            "",
        ).forEach { assertEquals(it, Kind.OK, kind(it)) }
    }

    @Test
    fun conditions_areDetected() {
        assertTrue(SafetyFilter.mentionsCondition("I am diabetic, is biryani ok?"))
        assertTrue(SafetyFilter.mentionsCondition("I'm pregnant"))
        assertTrue(SafetyFilter.mentionsCondition("I have high blood pressure"))
        assertFalse(SafetyFilter.mentionsCondition("Is pizza ok for dinner?"))
    }

    @Test
    fun disclaimer_isAddedExactlyOnce() {
        val once = SafetyFilter.withDisclaimer("Enjoy it in small portions.")
        assertEquals("Enjoy it in small portions. ${SafetyFilter.DISCLAIMER}", once)
        assertEquals(once, SafetyFilter.withDisclaimer(once))
        assertEquals(SafetyFilter.DISCLAIMER, SafetyFilter.withDisclaimer("  "))
        assertEquals("This is general advice, not medical advice.", SafetyFilter.DISCLAIMER)
    }
}
