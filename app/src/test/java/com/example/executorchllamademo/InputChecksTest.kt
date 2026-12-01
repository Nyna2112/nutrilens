package com.example.executorchllamademo

import com.example.executorchllamademo.InputChecks.PhotoOutcome
import com.example.executorchllamademo.InputChecks.Portion
import com.example.executorchllamademo.InputChecks.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class InputChecksTest {

    private val good = Quality(brightness = 135.0, sharpness = 1000.0)

    // ---------- Photo outcome ----------

    @Test
    fun confidentSharpPhoto_isOk() {
        assertEquals(PhotoOutcome.OK, InputChecks.photoOutcome(good, 0.85f, 0.01f))
    }

    @Test
    fun darkOrWashedOutPhoto_asksForAnother() {
        assertEquals(PhotoOutcome.TOO_DARK, InputChecks.photoOutcome(Quality(20.0, 25.0), 0.9f, 0f))
        assertEquals(PhotoOutcome.TOO_BRIGHT, InputChecks.photoOutcome(Quality(248.0, 180.0), 0.9f, 0f))
    }

    @Test
    fun blurryPhoto_onlyRejectedWhenModelIsUnsure() {
        val blurry = Quality(135.0, 20.0)
        assertEquals(PhotoOutcome.BLURRY, InputChecks.photoOutcome(blurry, 0.30f, 0f))
        // Smooth foods (soup, dal) look "blurry" but the model is confident: keep the result.
        assertEquals(PhotoOutcome.OK, InputChecks.photoOutcome(blurry, 0.80f, 0f))
    }

    @Test
    fun notFood_whenBackgroundWinsOrNoGuesses() {
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.10f, 0.70f))
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.40f, 0.55f))
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, null, 0f))
    }

    @Test
    fun weakGuesses_areANonFoodItem_withNoTopThree() {
        // Real scores from the phone: a laptop screen got "Udon 31%", a room photo "Gyro 4%".
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.04f, 0f))
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.31f, 0f))
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.3499f, 0f))
        val reply = InputChecks.replyFor(PhotoOutcome.NO_FOOD)!!
        assertTrue(reply.startsWith("This looks like a non-food item"))
        assertTrue(!reply.contains("1."))
    }

    @Test
    fun objectModelDecidesFoodWhenFoodModelIsWeak() {
        // Weak food guess but the object model sees a plate/dish: food the model can't name -> top 3.
        assertEquals(PhotoOutcome.CHOOSE, InputChecks.photoOutcome(good, 0.10f, 0f, foodSceneScore = 0.40f))
        // Weak food guess and the object model sees no food (laptop, room): non-food item.
        assertEquals(PhotoOutcome.NO_FOOD, InputChecks.photoOutcome(good, 0.31f, 0f, foodSceneScore = 0.02f))
        // A reasonable food guess is still food even if the object model misses it.
        assertEquals(PhotoOutcome.CHOOSE, InputChecks.photoOutcome(good, 0.45f, 0f, foodSceneScore = 0.0f))
        // Confident food model: OK whatever the object model says.
        assertEquals(PhotoOutcome.OK, InputChecks.photoOutcome(good, 0.80f, 0f, foodSceneScore = 0.0f))
        // Exactly at the threshold counts as food.
        assertEquals(PhotoOutcome.CHOOSE, InputChecks.photoOutcome(good, 0.05f, 0f, InputChecks.FOOD_SCENE_AT_LEAST))
    }

    @Test
    fun foodScenes_allLabelsExistInTheBundledLabelFile() {
        val labels = java.io.File("src/main/assets/object_labels.txt").readLines()
        assertEquals(1001, labels.size)
        val missing = FoodScenes.LABELS - labels.toSet()
        assertTrue("missing: $missing", missing.isEmpty())
        val idx = FoodScenes.indicesIn(labels)
        assertEquals(FoodScenes.LABELS.size, idx.size)
        val probs = FloatArray(1001).also { it[labels.indexOf("pizza")] = 0.5f; it[labels.indexOf("plate")] = 0.2f; it[labels.indexOf("laptop")] = 0.3f }
        assertEquals(0.7f, FoodScenes.score(probs, idx), 0.0001f)
    }

    @Test
    fun between35And60Percent_offersTopThree() {
        assertEquals(PhotoOutcome.CHOOSE, InputChecks.photoOutcome(good, 0.35f, 0.05f))
        assertEquals(PhotoOutcome.CHOOSE, InputChecks.photoOutcome(good, 0.59f, 0.05f))
        assertEquals(PhotoOutcome.OK, InputChecks.photoOutcome(good, 0.60f, 0.05f))
    }

    @Test
    fun retryOutcomes_haveAReply_andChoiceOutcomesListGuesses() {
        listOf(PhotoOutcome.TOO_DARK, PhotoOutcome.TOO_BRIGHT, PhotoOutcome.BLURRY, PhotoOutcome.NO_FOOD)
            .forEach { assertTrue(it.name, !InputChecks.replyFor(it).isNullOrBlank()) }
        assertNull(InputChecks.replyFor(PhotoOutcome.OK))
        assertNull(InputChecks.replyFor(PhotoOutcome.CHOOSE))

        val guesses = listOf("Samosa" to 0.45f, "Pakora" to 0.12f, "Kachori" to 0.08f, "Extra" to 0.01f)
        val text = InputChecks.choiceText(guesses)
        assertTrue(text.startsWith(InputChecks.CHOOSE_HEADER))
        assertTrue(text.contains("1. Samosa (45%)") && text.contains("3. Kachori (8%)") && !text.contains("Extra"))
        assertTrue(text.contains("\n\n" + InputChecks.CHOOSE_FOOTER))
    }

    // ---------- File size ----------

    @Test
    fun fileSize_limits() {
        assertEquals(InputChecks.EMPTY_FILE_REPLY, InputChecks.checkFileSize(0))
        assertEquals(InputChecks.EMPTY_FILE_REPLY, InputChecks.checkFileSize(-1))
        assertNull(InputChecks.checkFileSize(1))
        assertNull(InputChecks.checkFileSize(InputChecks.MAX_IMAGE_BYTES))
        assertEquals(InputChecks.TOO_LARGE_REPLY, InputChecks.checkFileSize(InputChecks.MAX_IMAGE_BYTES + 1))
    }

    // ---------- Quality measurement ----------

    @Test
    fun quality_flatImageHasNoSharpness_noisyImageHasLots() {
        val flat = IntArray(64 * 64) { 128 }
        val q1 = InputChecks.quality(flat, 64, 64)
        assertEquals(128.0, q1.brightness, 0.001)
        assertEquals(0.0, q1.sharpness, 0.001)

        val rnd = Random(42)
        val noisy = IntArray(64 * 64) { rnd.nextInt(0, 256) }
        assertTrue(InputChecks.quality(noisy, 64, 64).sharpness > InputChecks.BLURRY_BELOW)
    }

    @Test
    fun quality_tinyOrEmptyImagesDoNotCrash() {
        assertEquals(0.0, InputChecks.quality(IntArray(0), 0, 0).sharpness, 0.0)
        assertEquals(0.0, InputChecks.quality(IntArray(4) { 10 }, 2, 2).sharpness, 0.0)
    }

    // ---------- Portions ----------

    @Test
    fun portion_parsesCommonFormats() {
        assertEquals(Portion.Valid(300.0, false), InputChecks.parsePortion("I ate 300 g of rice"))
        assertEquals(Portion.Valid(250.0, false), InputChecks.parsePortion("250grams biryani"))
        assertEquals(Portion.Valid(500.0, false), InputChecks.parsePortion("0.5 kg pasta"))
        assertEquals(Portion.Valid(500.0, false), InputChecks.parsePortion("0,5kg pasta"))
        assertEquals(Portion.NotGiven, InputChecks.parsePortion("a plate of rice"))
        assertEquals(Portion.NotGiven, InputChecks.parsePortion("2 samosas"))
        assertEquals(Portion.NotGiven, InputChecks.parsePortion(""))
    }

    @Test
    fun portion_zeroAndTinyAreRejected() {
        assertTrue(InputChecks.parsePortion("0 g rice") is Portion.Invalid)
        assertTrue(InputChecks.parsePortion("0kg") is Portion.Invalid)
        assertTrue(InputChecks.parsePortion("0.5 g salt") is Portion.Invalid)
        assertTrue((InputChecks.parsePortion("0 g rice") as Portion.Invalid).reply.contains("0 g"))
    }

    @Test
    fun portion_hugeAmounts() {
        assertEquals(Portion.Valid(1500.0, false), InputChecks.parsePortion("1500 g"))
        assertEquals(Portion.Valid(2000.0, true), InputChecks.parsePortion("2 kg biryani"))
        assertEquals(Portion.Valid(5000.0, true), InputChecks.parsePortion("5000g"))
        assertTrue(InputChecks.parsePortion("5001 g") is Portion.Invalid)
        assertTrue(InputChecks.parsePortion("20 kg of pizza") is Portion.Invalid)
        assertTrue(InputChecks.parsePortion("99999999999 g") is Portion.Invalid)
    }

    @Test
    fun formatGrams() {
        assertEquals("300", InputChecks.formatGrams(300.0))
        assertEquals("12.5", InputChecks.formatGrams(12.5))
    }
}
