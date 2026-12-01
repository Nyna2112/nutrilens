package com.example.executorchllamademo

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Input checks for photos and portions. The decision logic is pure Kotlin
 * (no Android calls) so it can be unit tested; only [measure] touches a Bitmap.
 */
object InputChecks {

    // ---------- Photo quality ----------

    /** Mean brightness (0-255) and sharpness (variance of the Laplacian, measured at 256 px). */
    data class Quality(val brightness: Double, val sharpness: Double)

    const val DARK_BELOW = 35.0
    const val OVEREXPOSED_ABOVE = 235.0
    const val BLURRY_BELOW = 50.0

    /**
     * Below this, the photo is treated as a non-food item (no top-3 guesses are offered).
     * Measured on the phone: a laptop, screens and a room scored 4-31%; clear dishes the model knows score 60%+.
     * Food the model finds very hard can also land here, so the reply invites the user to type the meal.
     */
    const val WEAK_GUESS_BELOW = 0.35f

    /**
     * If the general object model ([ObjectClassifier]) gives food-related classes at least this much
     * in total, the photo shows food even when the food model's guess is weak (so the top-3 pick is offered).
     * Measured on the phone: all 11 non-food photos (screenshots, laptop, room) scored exactly 0;
     * food photos mostly scored 0.03-0.40 (some heavily cropped/blurred bowls scored lower).
     */
    const val FOOD_SCENE_AT_LEAST = 0.03f
    /**
     * If the model's "background" (not food) score is at least this, say no food was found.
     * Note: the bundled model gave 0 for every photo tested, so in practice [WEAK_GUESS_BELOW] does the work.
     */
    const val BACKGROUND_AT_LEAST = 0.50f

    const val MAX_IMAGE_BYTES = 10L * 1024 * 1024

    const val DARK_REPLY = "This photo looks too dark for me to see the food. Please take another photo in better light."
    const val BRIGHT_REPLY = "This photo looks too bright or washed out. Please take another photo without direct glare."
    const val BLURRY_REPLY = "This photo looks blurry. Please hold the phone steady and take a clearer photo of the meal."
    const val NO_FOOD_REPLY =
        "This looks like a non-food item, so I can't give nutrition for it. Please send a photo of your meal. " +
            "If it is food, type what it is (for example \"rice and dal\")."
    const val CHOOSE_HEADER = "I'm not fully sure what this food is. My top guesses are:"
    const val CHOOSE_FOOTER = "Reply with the number of the right one, or type what the meal is."
    const val EMPTY_FILE_REPLY = "That file is empty. Please send the photo again."
    const val TOO_LARGE_REPLY = "That file is too large (over 10 MB). Please send a smaller photo."
    const val NOT_IMAGE_REPLY = "That doesn't look like a photo I can open. Please send a JPG or PNG image."

    enum class PhotoOutcome { OK, TOO_DARK, TOO_BRIGHT, BLURRY, NO_FOOD, CHOOSE }

    fun replyFor(outcome: PhotoOutcome): String? = when (outcome) {
        PhotoOutcome.TOO_DARK -> DARK_REPLY
        PhotoOutcome.TOO_BRIGHT -> BRIGHT_REPLY
        PhotoOutcome.BLURRY -> BLURRY_REPLY
        PhotoOutcome.NO_FOOD -> NO_FOOD_REPLY
        else -> null
    }

    /** Top-3 list shown only for CHOOSE (food the model isn't sure about, 35-60%). */
    fun choiceText(guesses: List<Pair<String, Float>>): String {
        val lines = guesses.take(3).mapIndexed { i, (label, conf) ->
            "${i + 1}. ${label.replace('_', ' ')} (${(conf * 100).toInt()}%)"
        }
        // Blank line before the footer so markdown chat bubbles don't merge it into item 3.
        return CHOOSE_HEADER + "\n" + lines.joinToString("\n") + "\n\n" + CHOOSE_FOOTER
    }

    /** Checks file size before decoding. Returns an error reply, or null if the size is fine. */
    fun checkFileSize(bytes: Long): String? = when {
        bytes <= 0L -> EMPTY_FILE_REPLY
        bytes > MAX_IMAGE_BYTES -> TOO_LARGE_REPLY
        else -> null
    }

    /**
     * Decides what to do with a classified photo, in order:
     * dark/bright -> not food -> blurry (only if the model is also unsure)
     * -> weak guesses (non-food item, no top 3) -> pick from top 3 (food, 35-60%) -> OK.
     * Blur alone never rejects a confident result, so smooth foods like soup still work.
     */
    fun photoOutcome(
        quality: Quality?,
        topConfidence: Float?,
        backgroundScore: Float,
        foodSceneScore: Float? = null
    ): PhotoOutcome {
        if (quality != null && quality.brightness < DARK_BELOW) return PhotoOutcome.TOO_DARK
        if (quality != null && quality.brightness > OVEREXPOSED_ABOVE) return PhotoOutcome.TOO_BRIGHT
        val top = topConfidence ?: 0f
        if (backgroundScore >= BACKGROUND_AT_LEAST && backgroundScore > top) return PhotoOutcome.NO_FOOD
        val unsure = top < FoodPromptBuilder.CONFIDENT_THRESHOLD
        if (unsure && quality != null && quality.sharpness < BLURRY_BELOW) return PhotoOutcome.BLURRY
        if (topConfidence == null) return PhotoOutcome.NO_FOOD
        // Food if the object model sees food, or the food model has a reasonable guess.
        // Without the object model (null) only the food model's guess strength is used.
        val looksLikeFood = top >= WEAK_GUESS_BELOW || (foodSceneScore != null && foodSceneScore >= FOOD_SCENE_AT_LEAST)
        if (!looksLikeFood) return PhotoOutcome.NO_FOOD
        if (unsure) return PhotoOutcome.CHOOSE
        return PhotoOutcome.OK
    }

    /** Brightness and Laplacian variance of a grayscale image (values 0-255, row-major). */
    fun quality(gray: IntArray, width: Int, height: Int): Quality {
        require(gray.size == width * height) { "gray size must be width*height" }
        if (gray.isEmpty()) return Quality(0.0, 0.0)
        val mean = gray.average()
        if (width < 3 || height < 3) return Quality(mean, 0.0)
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val i = y * width + x
                val lap = (gray[i - 1] + gray[i + 1] + gray[i - width] + gray[i + width] - 4 * gray[i]).toDouble()
                sum += lap
                sumSq += lap * lap
                n++
            }
        }
        val lapMean = sum / n
        return Quality(mean, sumSq / n - lapMean * lapMean)
    }

    /** Android side: shrink to 256 px on the longest side, convert to gray, measure. */
    fun measure(bitmap: Bitmap): Quality {
        val scale = 256f / maxOf(bitmap.width, bitmap.height)
        val w = maxOf(1, (bitmap.width * scale).roundToInt())
        val h = maxOf(1, (bitmap.height * scale).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        try {
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = IntArray(pixels.size) { i ->
                val p = pixels[i]
                ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            }
            return quality(gray, w, h)
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    // ---------- Portions ----------

    const val MIN_PORTION_G = 1.0
    const val LARGE_PORTION_G = 1500.0
    const val MAX_PORTION_G = 5000.0

    sealed class Portion {
        /** No amount given: use the food's typical portion. */
        object NotGiven : Portion()
        data class Valid(val grams: Double, val veryLarge: Boolean) : Portion()
        data class Invalid(val reply: String) : Portion()
    }

    private val gramsPattern = Regex(
        "(\\d+(?:[.,]\\d+)?)\\s*(kg|kgs|kilo|kilos|kilograms?|g|gm|gms|grams?|grammes?)\\b",
        RegexOption.IGNORE_CASE
    )

    /** Finds an amount like "300 g", "0.5kg", "250 grams" in the text and checks it is realistic. */
    fun parsePortion(text: String): Portion {
        val m = gramsPattern.find(text) ?: return Portion.NotGiven
        val number = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return Portion.NotGiven
        val unit = m.groupValues[2].lowercase(Locale.ROOT)
        val grams = if (unit.startsWith("k")) number * 1000 else number
        return checkPortion(grams)
    }

    fun checkPortion(grams: Double): Portion = when {
        grams.isNaN() || grams <= 0.0 ->
            Portion.Invalid("A portion of 0 g has no food in it. Please give an amount above 0 g, for example \"200 g\".")
        grams < MIN_PORTION_G ->
            Portion.Invalid("${formatGrams(grams)} g is too small to measure. Please give an amount of at least 1 g, for example \"200 g\".")
        grams > MAX_PORTION_G ->
            Portion.Invalid("${formatGrams(grams)} g is more than one person can eat in a meal. Please check the amount, for example \"300 g\".")
        else -> Portion.Valid(grams, veryLarge = grams > LARGE_PORTION_G)
    }

    fun formatGrams(grams: Double): String =
        if (grams.isNaN()) "0" else if (grams == Math.floor(grams)) grams.toLong().toString() else String.format(Locale.ROOT, "%.1f", grams)
}
