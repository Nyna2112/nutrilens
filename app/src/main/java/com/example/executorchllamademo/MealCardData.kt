package com.example.executorchllamademo

/**
 * What the colourful nutrition card shows. Built from the nutrition table (never from Llama).
 * Plain data so it can be saved with chat messages and unit tested.
 */
data class MealCardData(
    val title: String,
    val subtitle: String?,
    val items: List<Item>,
    val calories: Double,
    val protein: Double,
    val carbs: Double,
    val fat: Double,
    val fiber: Double,
) {
    data class Item(val name: String, val portionLabel: String, val grams: Double, val calories: Double)

    companion object {
        /** [header] like "Detected food: Samosa (92% sure)" or "Food: Samosa"; null for typed meals. */
        fun from(header: String?, items: List<MealCalculator.Item>): MealCardData {
            val t = MealCalculator.total(items)
            val (title, subtitle) = splitHeader(header, items)
            return MealCardData(
                title = title,
                subtitle = subtitle,
                items = items.map {
                    Item(it.entry.name, it.portionLabel, it.portionGrams, MealCalculator.scaled(it).calories)
                },
                calories = t.calories, protein = t.protein, carbs = t.carbs, fat = t.fat, fiber = t.fiber,
            )
        }

        internal fun splitHeader(header: String?, items: List<MealCalculator.Item>): Pair<String, String?> {
            if (header == null) {
                val title = items.joinToString(" + ") { it.entry.name }.ifEmpty { "Your meal" }
                return title to (if (items.size > 1) "${items.size} foods" else null)
            }
            val cleaned = header.removePrefix("Detected food: ").removePrefix("Food: ")
            val sure = Regex("\\s*\\((\\d+)% sure\\)$").find(cleaned)
            return if (sure != null) {
                cleaned.substring(0, sure.range.first) to "${sure.groupValues[1]}% sure"
            } else cleaned to null
        }
    }
}

/**
 * Share of calories from protein, carbs and fat (4, 4 and 9 kcal per gram), for the ring chart.
 * Fractions add up to 1, or are all 0 when there is nothing to show.
 */
object MacroSplit {
    data class Split(val protein: Float, val carbs: Float, val fat: Float)

    fun of(protein: Double, carbs: Double, fat: Double): Split {
        val p = protein.coerceAtLeast(0.0) * 4
        val c = carbs.coerceAtLeast(0.0) * 4
        val f = fat.coerceAtLeast(0.0) * 9
        val sum = p + c + f
        if (sum <= 0.0) return Split(0f, 0f, 0f)
        return Split((p / sum).toFloat(), (c / sum).toFloat(), (f / sum).toFloat())
    }

    /** Whole-number percentages that always add up to 100 (largest remainder), or all 0. */
    fun percents(split: Split): Triple<Int, Int, Int> {
        val raw = listOf(split.protein, split.carbs, split.fat).map { it * 100 }
        if (raw.sum() <= 0f) return Triple(0, 0, 0)
        val floors = raw.map { it.toInt() }.toMutableList()
        var left = 100 - floors.sum()
        raw.withIndex().sortedByDescending { it.value - it.value.toInt() }.forEach {
            if (left > 0) { floors[it.index]++; left-- }
        }
        return Triple(floors[0], floors[1], floors[2])
    }
}
