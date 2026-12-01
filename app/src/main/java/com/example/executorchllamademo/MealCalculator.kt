package com.example.executorchllamademo

import java.util.Locale

/**
 * Scales per-100 g nutrition to the portion eaten and adds up several foods.
 * Pure Kotlin so it can be unit tested.
 */
object MealCalculator {

    data class Totals(
        val calories: Double,
        val protein: Double,
        val carbs: Double,
        val fat: Double,
        val fiber: Double
    ) {
        operator fun plus(o: Totals) =
            Totals(calories + o.calories, protein + o.protein, carbs + o.carbs, fat + o.fat, fiber + o.fiber)

        companion object {
            val ZERO = Totals(0.0, 0.0, 0.0, 0.0, 0.0)
        }
    }

    /**
     * One food on the plate. Exact [grams] win over a [size] word; neither means the typical portion.
     */
    data class Item(
        val entry: NutritionEntry,
        val grams: Double? = null,
        val size: PortionAnalyser.Size? = null
    ) {
        val portionGrams: Double
            get() = grams ?: size?.let { PortionAnalyser.grams(it, entry.portionG) } ?: entry.portionG.toDouble()

        /** True when the user said how much (grams or a size word). */
        val userGiven: Boolean get() = grams != null || size != null

        /** "your portion", "large portion" or "typical portion". */
        val portionLabel: String
            get() = when {
                grams != null -> "your portion"
                size != null -> size.label
                else -> "typical portion"
            }

        val source: String
            get() = when {
                grams != null -> "user"
                size != null -> "size"
                else -> "typical"
            }
    }

    fun scaled(entry: NutritionEntry, grams: Double): Totals {
        val f = grams / 100.0
        return Totals(
            entry.calories * f,
            entry.protein * f,
            entry.carbs * f,
            entry.fat * f,
            (entry.fiber ?: 0f) * f
        )
    }

    fun scaled(item: Item): Totals = scaled(item.entry, item.portionGrams)

    fun total(items: List<Item>): Totals =
        items.fold(Totals.ZERO) { acc, item -> acc + scaled(item) }

    /** "Samosa (large portion, 150 g): 393 kcal, ..." */
    fun line(item: Item): String =
        "${item.entry.name} (${item.portionLabel}, ${InputChecks.formatGrams(item.portionGrams)} g): ${describe(scaled(item))}."

    /** "393 kcal, 9 g protein, 46.5 g carbs, 19.5 g fat, 4.5 g fibre" */
    fun describe(t: Totals): String =
        "${Math.round(t.calories)} kcal, ${num(t.protein)} g protein, ${num(t.carbs)} g carbs, " +
            "${num(t.fat)} g fat, ${num(t.fiber)} g fibre"

    fun num(v: Double): String {
        val rounded = Math.round(v * 10) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else String.format(Locale.ROOT, "%.1f", rounded)
    }
}
