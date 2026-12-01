package com.example.executorchllamademo

import com.example.executorchllamademo.HealthProfile.Allergen
import com.example.executorchllamademo.HealthProfile.Goal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthProfileTest {

    private fun applyAll(vararg messages: String): HealthProfile =
        messages.fold(HealthProfile()) { p, m -> ProfileParser.parse(m)?.let { ProfileParser.apply(p, it) } ?: p }

    @Test
    fun goals() {
        assertEquals(Goal.WEIGHT_LOSS, applyAll("My goal is weight loss").goal)
        assertEquals(Goal.WEIGHT_LOSS, applyAll("I want to lose weight").goal)
        assertEquals(Goal.HIGH_PROTEIN, applyAll("set goal to high protein").goal)
        assertEquals(Goal.DIABETES_FRIENDLY, applyAll("goal: diabetes friendly").goal)
        assertNull(applyAll("my goal is weight loss", "remove my goal").goal)
    }

    @Test
    fun vegetarianOnAndOff() {
        assertTrue(applyAll("I'm vegetarian").vegetarian)
        assertTrue(applyAll("I am a pure veg").vegetarian)
        assertFalse(applyAll("I'm vegetarian", "I'm not vegetarian").vegetarian)
        assertFalse(applyAll("I'm vegetarian", "I am non-veg").vegetarian)
    }

    @Test
    fun allergiesAddAndRemove() {
        assertEquals(setOf(Allergen.NUTS, Allergen.DAIRY), applyAll("I'm allergic to peanuts and milk").allergies)
        assertEquals(setOf(Allergen.DAIRY), applyAll("I am lactose intolerant").allergies)
        assertEquals(setOf(Allergen.SHELLFISH), applyAll("I have a prawn allergy").allergies)
        assertEquals(setOf(Allergen.GLUTEN), applyAll("allergic to nuts and gluten", "I'm not allergic to nuts").allergies)
        assertTrue(applyAll("allergic to eggs", "no allergies").allergies.isEmpty())
    }

    @Test
    fun nonProfileMessagesAreIgnored() {
        listOf("Is pizza ok for dinner?", "I had a burger", "I am diabetic, is biryani ok?", "I can't eat a whole pizza", "")
            .forEach { assertNull(it, ProfileParser.parse(it)) }
    }

    @Test
    fun showAndClear() {
        assertTrue(ProfileParser.parse("my profile")!!.show)
        assertTrue(ProfileParser.parse("Show my profile?")!!.show)
        assertTrue(ProfileParser.parse("reset my profile")!!.clear)
        assertTrue(applyAll("I'm vegetarian", "clear my profile").isEmpty)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val p = HealthProfile(Goal.HIGH_PROTEIN, true, setOf(Allergen.NUTS, Allergen.FISH))
        assertEquals(p, HealthProfile.decode(p.encode()))
        assertEquals(HealthProfile(), HealthProfile.decode(null))
        assertEquals(HealthProfile(), HealthProfile.decode("garbage"))
    }

    @Test
    fun describeAndConfirm() {
        val p = HealthProfile(Goal.WEIGHT_LOSS, true, setOf(Allergen.DAIRY))
        assertEquals("Your profile: goal: weight loss; vegetarian (no meat, fish or egg); allergies: dairy.", p.describe())
        val u = ProfileParser.parse("I'm vegetarian")!!
        assertTrue(ProfileParser.confirmation(HealthProfile(), ProfileParser.apply(HealthProfile(), u), u).startsWith("Got it, saved on your phone."))
    }

    // ---------- Advice ----------

    private val samosa = NutritionEntry("Samosa", 262, 6f, 31f, 13f, 3f, 2f, 400f, 100, allergens = setOf("gluten"), vegetarian = true)
    private val burger = NutritionEntry("Hamburger", 254, 14f, 24f, 12f, 1.2f, 5f, 400f, 200, allergens = setOf("gluten"), vegetarian = false)

    @Test
    fun allergyAndVegWarnings() {
        val p = HealthProfile(vegetarian = true, allergies = setOf(Allergen.GLUTEN, Allergen.NUTS))
        assertEquals(
            listOf("⚠️ Allergy alert: Samosa often contains gluten. Please check the ingredients before eating."),
            ProfileAdvice.allergyWarnings(samosa, p)
        )
        assertTrue(ProfileAdvice.allergyWarnings(samosa, HealthProfile()).isEmpty())
        assertEquals("Note: Hamburger is usually not vegetarian.", ProfileAdvice.vegetarianWarning(burger, p))
        assertNull(ProfileAdvice.vegetarianWarning(samosa, p))
        assertNull(ProfileAdvice.vegetarianWarning(burger, HealthProfile()))
    }

    @Test
    fun goalNotes() {
        val heavy = MealCalculator.Totals(700.0, 30.0, 80.0, 30.0, 4.0)
        val light = MealCalculator.Totals(250.0, 8.0, 25.0, 5.0, 3.0)
        assertTrue(ProfileAdvice.goalNote(heavy, false, HealthProfile(Goal.WEIGHT_LOSS))!!.contains("heavy meal"))
        assertTrue(ProfileAdvice.goalNote(light, false, HealthProfile(Goal.WEIGHT_LOSS))!!.contains("fits well"))
        assertTrue(ProfileAdvice.goalNote(heavy, false, HealthProfile(Goal.DIABETES_FRIENDLY))!!.contains("doctor"))
        assertTrue(ProfileAdvice.goalNote(light, true, HealthProfile(Goal.DIABETES_FRIENDLY))!!.contains("high in carbs or sugar"))
        assertTrue(ProfileAdvice.goalNote(heavy, false, HealthProfile(Goal.HIGH_PROTEIN))!!.startsWith("Good for your high-protein goal"))
        assertNull(ProfileAdvice.goalNote(heavy, false, HealthProfile()))
    }

    @Test
    fun proteinIdeasRespectProfile() {
        assertEquals("dal, paneer or eggs", ProfileAdvice.proteinIdeas(HealthProfile()))
        assertEquals("dal, paneer or chickpeas", ProfileAdvice.proteinIdeas(HealthProfile(vegetarian = true)))
        assertEquals("dal or chickpeas", ProfileAdvice.proteinIdeas(HealthProfile(vegetarian = true, allergies = setOf(Allergen.DAIRY))))
    }

    @Test
    fun promptContextMentionsGoalAndAvoidances() {
        val ctx = HealthProfile(Goal.WEIGHT_LOSS, true, setOf(Allergen.NUTS)).promptContext()
        assertTrue(ctx.contains("weight loss") && ctx.contains("vegetarian") && ctx.contains("nuts"))
        assertEquals("", HealthProfile().promptContext())
    }
}
