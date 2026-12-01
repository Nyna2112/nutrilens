package com.example.executorchllamademo

import java.util.Locale

/**
 * Portion analyser: turns words like "large", "half plate" or "200 g" into grams.
 * Pure Kotlin so it can be unit tested.
 *
 * Sizes are multiples of the food's typical portion. Plate sizes assume a standard
 * 25 cm dinner plate where half a plate is about one typical portion (an estimate).
 */
object PortionAnalyser {

    enum class Size(val label: String, val factor: Double) {
        SMALL("small portion", 0.6),
        MEDIUM("medium portion", 1.0),
        LARGE("large portion", 1.5),
        HALF("half portion", 0.5),
        DOUBLE("double portion", 2.0),
        QUARTER_PLATE("quarter plate", 0.5),
        HALF_PLATE("half plate", 1.0),
        FULL_PLATE("full plate", 2.0),
    }

    /** Buttons shown in the app, in order. */
    val BUTTON_SIZES = listOf(Size.SMALL, Size.MEDIUM, Size.LARGE, Size.QUARTER_PLATE, Size.HALF_PLATE, Size.FULL_PLATE)

    /** Checked in this order so "half plate" wins over "half", and "extra large" over "large". */
    private val patterns: List<Pair<Size, Regex>> = listOf(
        Size.QUARTER_PLATE to "(quarter|1/4|¼)( of)?( a| the| my)? plate",
        Size.HALF_PLATE to "(half|1/2|½)( of)?( a| the| my)? plate",
        Size.FULL_PLATE to "(full|whole) plate|plate ?full|plateful",
        Size.DOUBLE to "double|two portions|2 portions",
        Size.HALF to "half( a| an| portion| serving| of)?",
        Size.LARGE to "large|big|huge|jumbo|extra large",
        Size.SMALL to "small|little|mini|tiny",
        Size.MEDIUM to "medium|regular|normal|standard",
    ).map { (size, p) -> size to Regex("(?<![\\p{L}])(?:$p)(?![\\p{L}])") }

    fun parseSize(text: String): Size? {
        val t = text.lowercase(Locale.ROOT)
        return patterns.firstOrNull { (_, regex) -> regex.containsMatchIn(t) }?.first
    }

    fun grams(size: Size, typicalGrams: Int): Double = typicalGrams * size.factor

    sealed class Choice {
        object Typical : Choice()
        data class Grams(val grams: Double, val veryLarge: Boolean) : Choice()
        data class Sized(val size: Size) : Choice()
        data class Invalid(val reply: String) : Choice()
    }

    /** Exact grams win over size words; nothing found means the typical portion. */
    fun resolve(text: String?): Choice {
        if (text.isNullOrBlank()) return Choice.Typical
        return when (val p = InputChecks.parsePortion(text)) {
            is InputChecks.Portion.Valid -> Choice.Grams(p.grams, p.veryLarge)
            is InputChecks.Portion.Invalid -> Choice.Invalid(p.reply)
            InputChecks.Portion.NotGiven -> parseSize(text)?.let { Choice.Sized(it) } ?: Choice.Typical
        }
    }

    /** The meal item for this choice (Invalid falls back to the typical portion; callers reject it first). */
    fun item(entry: NutritionEntry, choice: Choice): MealCalculator.Item = when (choice) {
        is Choice.Grams -> MealCalculator.Item(entry, grams = choice.grams)
        is Choice.Sized -> MealCalculator.Item(entry, size = choice.size)
        else -> MealCalculator.Item(entry)
    }
}
