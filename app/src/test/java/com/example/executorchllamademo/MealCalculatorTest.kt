package com.example.executorchllamademo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MealCalculatorTest {

    // Values per 100 g
    private val samosa = NutritionEntry("Samosa", 262, 6f, 31f, 13f, 3f, 2f, 400f, portionG = 100)
    private val rice = NutritionEntry("White rice", 130, 2.7f, 28f, 0.3f, 0.4f, 0.1f, 1f, portionG = 158)
    private val noFibre = NutritionEntry("Mystery", 100, 1f, 1f, 1f, portionG = 50)

    @Test
    fun typicalPortion_usedWhenNoAmountGiven() {
        val item = MealCalculator.Item(rice)
        assertEquals(158.0, item.portionGrams, 0.0)
        assertFalse(item.userGiven)
        assertEquals(205.4, MealCalculator.scaled(rice, item.portionGrams).calories, 0.01)
    }

    @Test
    fun userAmount_scalesValues() {
        val item = MealCalculator.Item(rice, 300.0)
        assertTrue(item.userGiven)
        val t = MealCalculator.scaled(rice, 300.0)
        assertEquals(390.0, t.calories, 0.01)
        assertEquals(84.0, t.carbs, 0.01)
        assertEquals(1.2, t.fiber, 0.01)
    }

    @Test
    fun severalFoods_addUp() {
        val total = MealCalculator.total(listOf(MealCalculator.Item(samosa, 150.0), MealCalculator.Item(rice, 300.0)))
        assertEquals(393.0 + 390.0, total.calories, 0.01)
        assertEquals(9.0 + 8.1, total.protein, 0.01)
        assertEquals(4.5 + 1.2, total.fiber, 0.01)
    }

    @Test
    fun missingFibre_countsAsZero_andEmptyMealIsZero() {
        assertEquals(0.0, MealCalculator.scaled(noFibre, 50.0).fiber, 0.0)
        assertEquals(MealCalculator.Totals.ZERO, MealCalculator.total(emptyList()))
    }

    @Test
    fun describe_roundsForPeople() {
        assertEquals(
            "393 kcal, 9 g protein, 46.5 g carbs, 19.5 g fat, 4.5 g fibre",
            MealCalculator.describe(MealCalculator.scaled(samosa, 150.0))
        )
    }
}
