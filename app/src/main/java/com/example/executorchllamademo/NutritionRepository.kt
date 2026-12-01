package com.example.executorchllamademo

import android.content.Context
import org.json.JSONArray

data class NutritionEntry(
    val name: String,
    val calories: Int,
    val protein: Float,
    val carbs: Float,
    val fat: Float,
    val fiber: Float? = null,
    val sugar: Float? = null,
    val sodiumMg: Float? = null,
    /** Typical portion in grams. All other values are per 100 g. */
    val portionG: Int,
    /** Other names for the same food, e.g. "burger" for "Hamburger". */
    val aliases: List<String> = emptyList()
)

class NutritionRepository(context: Context) {
    private val entries = mutableListOf<NutritionEntry>()

    init {
        try {
            val jsonString = context.assets
                .open("nutrition.json")
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val jsonArray = JSONArray(jsonString)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                entries.add(
                    NutritionEntry(
                        name = obj.getString("name"),
                        calories = obj.getInt("calories"),
                        protein = obj.optDouble("protein", 0.0).toFloat(),
                        carbs = obj.optDouble("carbs", 0.0).toFloat(),
                        fat = obj.optDouble("fat", 0.0).toFloat(),
                        fiber = if (obj.has("fiber") && !obj.isNull("fiber")) obj.getDouble("fiber").toFloat() else null,
                        sugar = if (obj.has("sugar") && !obj.isNull("sugar")) obj.getDouble("sugar").toFloat() else null,
                        sodiumMg = if (obj.has("sodium_mg") && !obj.isNull("sodium_mg")) obj.getDouble("sodium_mg").toFloat() else null,
                        portionG = obj.getInt("portion_g"),
                        aliases = obj.optJSONArray("aliases")?.let { arr ->
                            (0 until arr.length()).map { arr.getString(it) }
                        } ?: emptyList()
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getAllEntries(): List<NutritionEntry> = entries

    /** Lookup for a classifier label: whole label must equal a name or alias. */
    fun getNutrition(label: String): NutritionEntry? = FoodMatcher.exactMatch(label, entries)

    /** Foods mentioned inside a typed sentence, in the order they appear. */
    fun findInText(text: String, max: Int = 3): List<NutritionEntry> = FoodMatcher.findInText(text, entries, max)
}
