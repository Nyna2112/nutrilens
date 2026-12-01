package com.example.executorchllamademo

import com.example.executorchllamademo.PortionAnalyser.Choice
import com.example.executorchllamademo.PortionAnalyser.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortionAnalyserTest {

    private val rice = NutritionEntry("White rice", 130, 2.7f, 28f, 0.3f, 0.4f, 0.1f, 1f, portionG = 200)

    @Test
    fun sizeWords() {
        assertEquals(Size.SMALL, PortionAnalyser.parseSize("a small bowl of rice"))
        assertEquals(Size.LARGE, PortionAnalyser.parseSize("Large pizza"))
        assertEquals(Size.LARGE, PortionAnalyser.parseSize("a BIG plate of biryani"))
        assertEquals(Size.MEDIUM, PortionAnalyser.parseSize("regular fries"))
        assertEquals(Size.DOUBLE, PortionAnalyser.parseSize("double burger"))
        assertEquals(Size.HALF, PortionAnalyser.parseSize("half a samosa"))
        assertNull(PortionAnalyser.parseSize("is this healthy?"))
        assertNull(PortionAnalyser.parseSize("smaller")) // whole words only
    }

    @Test
    fun plateReference_winsOverHalf() {
        assertEquals(Size.QUARTER_PLATE, PortionAnalyser.parseSize("quarter plate of rice"))
        assertEquals(Size.QUARTER_PLATE, PortionAnalyser.parseSize("¼ plate"))
        assertEquals(Size.HALF_PLATE, PortionAnalyser.parseSize("half a plate of biryani"))
        assertEquals(Size.HALF_PLATE, PortionAnalyser.parseSize("1/2 plate"))
        assertEquals(Size.FULL_PLATE, PortionAnalyser.parseSize("a full plate"))
        assertEquals(Size.FULL_PLATE, PortionAnalyser.parseSize("a plateful of pasta"))
    }

    @Test
    fun gramsWinOverWords() {
        assertEquals(Choice.Grams(300.0, false), PortionAnalyser.resolve("large plate, 300 g"))
        assertEquals(Choice.Sized(Size.LARGE), PortionAnalyser.resolve("large plate of fries"))
        assertEquals(Choice.Typical, PortionAnalyser.resolve("fries"))
        assertEquals(Choice.Typical, PortionAnalyser.resolve(null))
        assertTrue(PortionAnalyser.resolve("0 g, small") is Choice.Invalid)
    }

    @Test
    fun itemGramsAndLabels() {
        val large = PortionAnalyser.item(rice, Choice.Sized(Size.LARGE))
        assertEquals(300.0, large.portionGrams, 0.0)
        assertEquals("large portion", large.portionLabel)
        assertEquals("size", large.source)
        assertTrue(large.userGiven)

        val plate = PortionAnalyser.item(rice, Choice.Sized(Size.FULL_PLATE))
        assertEquals(400.0, plate.portionGrams, 0.0)

        val grams = PortionAnalyser.item(rice, Choice.Grams(150.0, false))
        assertEquals("your portion", grams.portionLabel)
        assertEquals(150.0, grams.portionGrams, 0.0)

        val typical = PortionAnalyser.item(rice, Choice.Typical)
        assertEquals("typical portion", typical.portionLabel)
        assertEquals(200.0, typical.portionGrams, 0.0)
    }

    @Test
    fun everyButtonSizeIsPositiveAndOrdered() {
        PortionAnalyser.BUTTON_SIZES.forEach { assertTrue(it.factor > 0) }
        assertTrue(Size.SMALL.factor < Size.MEDIUM.factor && Size.MEDIUM.factor < Size.LARGE.factor)
        assertTrue(Size.QUARTER_PLATE.factor < Size.HALF_PLATE.factor && Size.HALF_PLATE.factor < Size.FULL_PLATE.factor)
    }

    @Test
    fun lineShowsLabelAndGrams() {
        assertEquals(
            "White rice (large portion, 300 g): 390 kcal, 8.1 g protein, 84 g carbs, 0.9 g fat, 1.2 g fibre.",
            MealCalculator.line(PortionAnalyser.item(rice, Choice.Sized(Size.LARGE)))
        )
    }
}
