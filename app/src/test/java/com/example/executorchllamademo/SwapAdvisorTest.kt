package com.example.executorchllamademo

import com.example.executorchllamademo.HealthProfile.Allergen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapAdvisorTest {

    private val fries = NutritionEntry("French fries", 312, 3.4f, 41f, 15f, 3.8f, 0.3f, 210f, 117, vegetarian = true, swapGroup = "side")
    private val salad = NutritionEntry("Garden salad", 30, 1.5f, 6f, 0.3f, 2.2f, 2f, 30f, 150, vegetarian = true, swapGroup = "side")
    private val homeFries = NutritionEntry("Home fries", 175, 2.5f, 23f, 8.5f, 2.5f, 1f, 300f, 140, vegetarian = true, swapGroup = "side")
    private val doughnut = NutritionEntry("Doughnut", 452, 5f, 51f, 25f, 1.5f, 22f, 330f, 65, allergens = setOf("gluten", "dairy", "egg"), vegetarian = false, swapGroup = "sweet")
    private val apple = NutritionEntry("Apple", 52, 0.3f, 14f, 0.2f, 2.4f, 10.4f, 1f, 182, vegetarian = true, swapGroup = "sweet")
    private val nutCake = NutritionEntry("Nut cake", 120, 3f, 15f, 5f, 1f, 8f, 50f, 80, allergens = setOf("nuts"), vegetarian = true, swapGroup = "sweet")
    private val rice = NutritionEntry("White rice", 130, 2.7f, 28f, 0.3f, 0.4f, 0.1f, 1f, 158, vegetarian = true, swapGroup = "side")
    private val table = listOf(fries, salad, homeFries, doughnut, apple, nutCake, rice)

    @Test
    fun heavyFood_getsBiggestSavingInSameGroup() {
        val swap = SwapAdvisor.suggest(MealCalculator.Item(fries), table, HealthProfile())!!
        assertEquals("Garden salad", swap.to.name)
        assertEquals(Math.round(312 * 1.17 - 30 * 1.5), swap.savingKcal)
        assertEquals("Lighter swap: try garden salad instead of french fries to save about ${swap.savingKcal} kcal.", SwapAdvisor.text(swap))
    }

    @Test
    fun lightFood_getsNoSwap() {
        assertNull(SwapAdvisor.suggest(MealCalculator.Item(salad), table, HealthProfile()))
        assertNull(SwapAdvisor.suggest(MealCalculator.Item(rice), table, HealthProfile()))
    }

    @Test
    fun hugePortionOfLightFood_canGetSwap() {
        // 1000 g rice = 1300 kcal, over the 800 kcal meal limit
        val swap = SwapAdvisor.suggest(MealCalculator.Item(rice, grams = 1000.0), table, HealthProfile())
        assertTrue(swap != null && swap.savingKcal >= SwapAdvisor.MIN_SAVING_KCAL)
    }

    @Test
    fun swapRespectsAllergiesAndVegetarian() {
        val nutsAllergy = HealthProfile(allergies = setOf(Allergen.NUTS))
        val swap = SwapAdvisor.suggest(MealCalculator.Item(doughnut), listOf(doughnut, nutCake), nutsAllergy)
        assertNull(swap)
        val ok = SwapAdvisor.suggest(MealCalculator.Item(doughnut), listOf(doughnut, nutCake), HealthProfile())
        assertEquals("Nut cake", ok?.to?.name)
        val veg = HealthProfile(vegetarian = true)
        val nonVegLight = salad.copy(name = "Chicken salad", vegetarian = false)
        assertNull(SwapAdvisor.suggest(MealCalculator.Item(fries), listOf(fries, nonVegLight), veg))
    }

    @Test
    fun noGroup_noSwap() {
        assertNull(SwapAdvisor.suggest(MealCalculator.Item(fries.copy(swapGroup = null)), table, HealthProfile()))
    }

    // ---------- MealAdvisor ----------

    @Test
    fun advice_putsWarningsFirstAndAddsSwapAndGoal() {
        val profile = HealthProfile(HealthProfile.Goal.WEIGHT_LOSS, allergies = setOf(Allergen.GLUTEN))
        val advice = MealAdvisor.advise(listOf(MealCalculator.Item(doughnut)), table, profile, question = "is this ok?")
        assertTrue(advice.warnings.single().contains("Doughnut often contains gluten"))
        assertTrue(advice.verdict.startsWith("Doughnut is high in"))
        assertTrue(advice.notes.any { it.startsWith("Lighter swap: try apple") })
        // A small doughnut is under 350 kcal but still a treat, so it must not "fit well" with weight loss.
        assertTrue(advice.notes.any { it.contains("occasional treat") })
        assertTrue(advice.notes.none { it.contains("fits well") })
        val text = advice.compose("Enjoy it slowly.")
        assertTrue(text.startsWith("⚠️ Allergy alert"))
        assertTrue(text.contains("\nDoughnut is high in"))
        assertTrue(text.contains("Enjoy it slowly."))
    }

    @Test
    fun advice_conditionNoteAndLargePortion() {
        val advice = MealAdvisor.advise(listOf(MealCalculator.Item(rice, grams = 2000.0)), table, HealthProfile(), question = "I'm diabetic")
        assertTrue(advice.verdict.contains(SafetyFilter.CONDITION_NOTE))
        assertTrue(advice.notes.contains(MealAdvisor.LARGE_PORTION_NOTE))
    }

    @Test
    fun advice_unknownFood() {
        val advice = MealAdvisor.advise(emptyList(), table, HealthProfile(), unknownFood = PredictionDetail("Gugelhupf", 1f, null))
        assertTrue(advice.verdict.contains("don’t have nutrition data"))
        assertTrue(advice.warnings.isEmpty() && advice.notes.isEmpty())
        assertEquals(advice.verdict, advice.compose(null))
    }
}
