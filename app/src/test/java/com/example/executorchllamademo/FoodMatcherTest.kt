package com.example.executorchllamademo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodMatcherTest {

    private fun entry(name: String, vararg aliases: String) =
        NutritionEntry(name, 100, 1f, 1f, 1f, portionG = 100, aliases = aliases.toList())

    private val table = listOf(
        entry("New York-style pizza", "pizza", "cheese pizza"),
        entry("Pizza bagel"),
        entry("Hamburger", "burger", "cheeseburger"),
        entry("French fries", "fries"),
        entry("Cheese fries"),
        entry("Apple"),
        entry("Apple pie"),
        entry("Samosa"),
        entry("White rice", "rice"),
        entry("Fried rice"),
    )

    private fun names(text: String) = FoodMatcher.findInText(text, table).map { it.name }

    @Test
    fun genericWord_matchesAlias() {
        assertEquals(listOf("New York-style pizza"), names("Is pizza okay for dinner?"))
    }

    @Test
    fun longestPhraseWins() {
        assertEquals(listOf("Cheese fries"), names("I ate cheese fries"))
        assertEquals(listOf("Apple pie"), names("a slice of apple pie"))
        assertEquals(listOf("Fried rice"), names("fried rice with egg"))
    }

    @Test
    fun multipleFoods_inOrderOfMention() {
        assertEquals(listOf("Hamburger", "French fries"), names("I had a cheeseburger and fries for lunch"))
    }

    @Test
    fun pluralsAndCase_match() {
        assertEquals(listOf("Samosa"), names("Two SAMOSAS please"))
        assertEquals(listOf("Hamburger"), names("burgers"))
    }

    @Test
    fun wordsInsideOtherWords_doNotMatch() {
        assertTrue(names("pineapple juice").isEmpty())
        assertTrue(names("hello there").isEmpty())
        assertTrue(names("").isEmpty())
    }

    @Test
    fun atMostThreeFoods() {
        assertEquals(3, FoodMatcher.findInText("pizza, burger, fries, samosa and rice", table).size)
    }

    @Test
    fun exactMatch_forClassifierLabels() {
        assertEquals("Hamburger", FoodMatcher.exactMatch("Cheeseburger", table)?.name)
        assertEquals("Apple pie", FoodMatcher.exactMatch("Apple pie", table)?.name)
        // A different dish that only shares a word must NOT get another food's nutrition.
        assertNull(FoodMatcher.exactMatch("Apple dumpling", table))
        assertNull(FoodMatcher.exactMatch("Rice pudding", table))
        assertNull(FoodMatcher.exactMatch("", table))
    }
}
