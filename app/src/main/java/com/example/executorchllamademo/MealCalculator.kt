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

    /** One food on the plate. [grams] null means "use the typical portion". */
    data class Item(val entry: NutritionEntry, val grams: Double? = null) {
        val portionGrams: Double get() = grams ?: entry.portionG.toDouble()
        val userGiven: Boolean get() = grams != null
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

    fun total(items: List<Item>): Totals =
        items.fold(Totals.ZERO) { acc, item -> acc + scaled(item.entry, item.portionGrams) }

    /** "393 kcal, 9 g protein, 46.5 g carbs, 19.5 g fat, 4.5 g fibre" */
    fun describe(t: Totals): String =
        "${Math.round(t.calories)} kcal, ${num(t.protein)} g protein, ${num(t.carbs)} g carbs, " +
            "${num(t.fat)} g fat, ${num(t.fiber)} g fibre"

    fun num(v: Double): String {
        val rounded = Math.round(v * 10) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else String.format(Locale.ROOT, "%.1f", rounded)
    }
}
