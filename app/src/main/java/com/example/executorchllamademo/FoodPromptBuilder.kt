package com.example.executorchllamademo

import java.util.Locale

data class PredictionDetail(
    val label: String,
    val confidence: Float,
    val nutrition: NutritionEntry?
)

object FoodPromptBuilder {
    /** Below this, the user is shown the top guesses and picks one. */
    const val CONFIDENT_THRESHOLD = 0.60f

    fun needsChoice(topDetail: PredictionDetail?): Boolean =
        topDetail == null || topDetail.confidence < CONFIDENT_THRESHOLD

    /**
     * Prompt for Llama's one-sentence tip. The user's question (already safety-checked)
     * is included so the tip can be personalised.
     */
    fun buildPrompt(foodLabel: String, question: String? = null, profileContext: String = ""): String {
        val label = foodLabel.replace('_', ' ')
        val q = question
            ?.replace(Regex("[\"\\n\\r]"), " ")
            ?.trim()
            ?.take(200)
            .orEmpty()
        val context = (if (q.isNotEmpty()) " The user says: \"$q\"." else "") +
            (if (profileContext.isNotBlank()) " ${profileContext.trim()}" else "")
        return "Food: $label.$context Give one short, friendly tip about eating it in a balanced diet, in one sentence. " +
            "Do not mention calories, fat, sugar, numbers, medicines, or whether it is healthy or unhealthy."
    }

    /** A single portion above this many kcal is called out even if the food itself is moderate. */
    const val LARGE_MEAL_KCAL = 800.0

    /**
     * Verdict from the nutrition table (per 100 g), never from Llama.
     * [portionGrams] is the amount eaten, if known; a very large amount makes the meal "high in calories".
     */
    fun buildVerdict(topDetail: PredictionDetail, portionGrams: Double? = null): String {
        val foodName = formatFoodName(topDetail.label)
        val n = topDetail.nutrition ?: return "I don’t have nutrition data for this food."
        val portionKcal = portionGrams?.let { n.calories * it / 100.0 }

        val highs = mutableListOf<String>()
        if (n.calories > 250 || (portionKcal != null && portionKcal > LARGE_MEAL_KCAL)) highs.add("high in calories")
        if (n.sugar != null && n.sugar > 15f) highs.add("high in sugar")
        if (n.fat > 17f) highs.add("high in fat")

        return if (highs.isNotEmpty()) {
            val highStr = when (highs.size) {
                1 -> highs[0]
                2 -> "${highs[0]} and ${highs[1]}"
                else -> "${highs[0]}, ${highs[1]} and ${highs[2]}"
            }
            "$foodName is $highStr, so it’s best enjoyed in small portions."
        } else {
            "$foodName looks fairly moderate, but portion size still matters."
        }
    }

    fun validateTip(rawTip: String): String? {
        val tip = rawTip.trim()
        if (tip.isEmpty()) return null

        // Must be one sentence (at most one terminal punctuation . ! ?)
        val terminalCount = tip.count { it == '.' || it == '!' || it == '?' }
        if (terminalCount > 1) return null

        // Under 25 words
        val words = tip.split(Regex("\\s+"))
        if (words.size >= 25) return null

        // No digits
        if (tip.any { it.isDigit() }) return null

        // Contains none of these words: low, healthy, unhealthy, calories, fat, sugar (case-insensitive)
        val forbidden = setOf("low", "healthy", "unhealthy", "calories", "fat", "sugar")
        val lowerWords = tip.lowercase(Locale.ROOT).split(Regex("\\W+"))
        if (lowerWords.any { it in forbidden }) return null

        return tip
    }

    private fun formatFoodName(label: String): String {
        val cleaned = label.replace('_', ' ').replace('/', ' ')
        return cleaned.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.lowercase(Locale.ROOT).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            }
    }
}
