package com.example.executorchllamademo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodPromptBuilderTest {

    private val doughnut = NutritionEntry("Doughnut", 452, 5f, 51f, 25f, 1.5f, 22f, 330f, 65)
    private val salad = NutritionEntry("Garden salad", 30, 1.5f, 6f, 0.3f, 2.2f, 2f, 30f, 150)

    @Test
    fun confidenceBelow60_needsChoice() {
        assertTrue(FoodPromptBuilder.needsChoice(null))
        assertTrue(FoodPromptBuilder.needsChoice(PredictionDetail("Doughnut", 0.59f, doughnut)))
        assertFalse(FoodPromptBuilder.needsChoice(PredictionDetail("Doughnut", 0.60f, doughnut)))
        assertFalse(FoodPromptBuilder.needsChoice(PredictionDetail("Unknown dish", 0.95f, null)))
    }

    @Test
    fun verdict_isFromNutritionNotLlama() {
        assertEquals(
            "Doughnut is high in calories, high in sugar and high in fat, so it’s best enjoyed in small portions.",
            FoodPromptBuilder.buildVerdict(PredictionDetail("Doughnut", 0.9f, doughnut))
        )
        assertTrue(FoodPromptBuilder.buildVerdict(PredictionDetail("Garden_salad", 0.9f, salad)).startsWith("Garden Salad looks fairly moderate"))
        assertTrue(FoodPromptBuilder.buildVerdict(PredictionDetail("Mystery", 0.9f, null)).contains("don’t have nutrition data"))
    }

    @Test
    fun verdict_flagsAHugePortionOfAModerateFood() {
        val biryani = NutritionEntry("Hyderabadi biryani", 170, 8f, 22f, 6f, 1.5f, 2f, 400f, 350)
        val detail = PredictionDetail("Hyderabadi biryani", 1f, biryani)
        assertTrue(FoodPromptBuilder.buildVerdict(detail, 350.0).contains("fairly moderate")) // 595 kcal
        assertTrue(FoodPromptBuilder.buildVerdict(detail, 2000.0).contains("high in calories")) // 3400 kcal
        assertTrue(FoodPromptBuilder.buildVerdict(detail).contains("fairly moderate"))
    }

    @Test
    fun prompt_includesQuestionSafely() {
        val prompt = FoodPromptBuilder.buildPrompt("Butter_chicken", "Is this \"ok\" for\nlunch?")
        assertTrue(prompt.startsWith("Food: Butter chicken. The user says:"))
        assertFalse(prompt.contains("\n"))
        assertFalse(prompt.contains("\"ok\""))
        assertFalse(FoodPromptBuilder.buildPrompt("Samosa").contains("The user says"))
        assertTrue(FoodPromptBuilder.buildPrompt("Samosa", "x".repeat(1000)).length < 500)
    }

    @Test
    fun validateTip_rejectsUnsafeOrLongTips() {
        assertEquals("Pair it with a side of vegetables.", FoodPromptBuilder.validateTip("  Pair it with a side of vegetables.  "))
        assertNull(FoodPromptBuilder.validateTip(""))
        assertNull(FoodPromptBuilder.validateTip("Eat 2 slices."))
        assertNull(FoodPromptBuilder.validateTip("It is healthy."))
        assertNull(FoodPromptBuilder.validateTip("Watch the sugar."))
        assertNull(FoodPromptBuilder.validateTip("Enjoy it. Add salad."))
        assertNull(FoodPromptBuilder.validateTip((1..30).joinToString(" ") { "word" }))
    }
}
