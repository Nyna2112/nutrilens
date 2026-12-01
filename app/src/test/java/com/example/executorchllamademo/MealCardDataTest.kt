package com.example.executorchllamademo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MealCardDataTest {

    private val samosa = NutritionEntry("Samosa", 262, 6f, 31f, 13f, 3f, 2f, 400f, 100)
    private val rice = NutritionEntry("White rice", 130, 2.7f, 28f, 0.3f, 0.4f, 0.1f, 1f, 158)

    @Test
    fun macroSplit_usesCaloriesPerGram() {
        // 6 g protein = 24 kcal, 31 g carbs = 124 kcal, 13 g fat = 117 kcal -> 265 kcal
        val s = MacroSplit.of(6.0, 31.0, 13.0)
        assertEquals(24 / 265f, s.protein, 0.0001f)
        assertEquals(124 / 265f, s.carbs, 0.0001f)
        assertEquals(117 / 265f, s.fat, 0.0001f)
        assertEquals(1f, s.protein + s.carbs + s.fat, 0.0001f)
    }

    @Test
    fun macroSplit_emptyOrNegativeIsZero() {
        assertEquals(MacroSplit.Split(0f, 0f, 0f), MacroSplit.of(0.0, 0.0, 0.0))
        assertEquals(MacroSplit.Split(0f, 0f, 0f), MacroSplit.of(-1.0, -2.0, -3.0))
        assertEquals(Triple(0, 0, 0), MacroSplit.percents(MacroSplit.Split(0f, 0f, 0f)))
    }

    @Test
    fun percents_alwaysAddTo100() {
        listOf(Triple(6.0, 31.0, 13.0), Triple(1.0, 1.0, 1.0), Triple(12.6, 1.1, 10.6), Triple(0.0, 28.0, 0.0)).forEach { (p, c, f) ->
            val (a, b, d) = MacroSplit.percents(MacroSplit.of(p, c, f))
            assertEquals(100, a + b + d)
        }
        assertEquals(Triple(9, 47, 44), MacroSplit.percents(MacroSplit.of(6.0, 31.0, 13.0)))
    }

    @Test
    fun card_fromPhotoHeader() {
        val card = MealCardData.from("Detected food: Samosa (92% sure)", listOf(MealCalculator.Item(samosa)))
        assertEquals("Samosa", card.title)
        assertEquals("92% sure", card.subtitle)
        assertEquals(262.0, card.calories, 0.01)
        assertEquals("typical portion", card.items.single().portionLabel)
    }

    @Test
    fun card_fromTypedMeal_totalsAllFoods() {
        val card = MealCardData.from(null, listOf(MealCalculator.Item(samosa, 150.0), MealCalculator.Item(rice)))
        assertEquals("Samosa + White rice", card.title)
        assertEquals("2 foods", card.subtitle)
        assertEquals(393.0 + 205.4, card.calories, 0.01)
        assertEquals(4.5 + 0.632, card.fiber, 0.01)
    }

    @Test
    fun card_pickedFoodHasNoSubtitle() {
        val card = MealCardData.from("Food: Samosa", listOf(MealCalculator.Item(samosa)))
        assertEquals("Samosa", card.title)
        assertNull(card.subtitle)
    }
}
