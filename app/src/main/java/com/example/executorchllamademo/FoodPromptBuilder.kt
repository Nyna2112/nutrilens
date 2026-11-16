package com.example.executorchllamademo

data class PredictionDetail(
    val label: String,
    val confidence: Float,
    val nutrition: NutritionEntry?
)

object FoodPromptBuilder {
    fun buildPrompt(
        details: List<PredictionDetail>,
        userQuestion: String = "Is this a healthy meal?"
    ): String {
        if (details.isEmpty()) {
            return "You are a nutrition assistant. Write 3 short sentences about this meal. Use only the numbers below. Do not invent numbers.\n" +
                    "Detected food: Unknown (0% sure)\n" +
                    "Nutrition data: not available (mention this briefly instead of guessing).\n" +
                    "Question: ${userQuestion.ifEmpty { "Is this a healthy meal?" }}\n" +
                    "End with: \"This is general guidance, not medical advice.\""
        }

        // Always include the top one, and any others with confidence >= 15% (0.15)
        val filteredDetails = mutableListOf<PredictionDetail>()
        filteredDetails.add(details.first())
        for (i in 1 until details.size) {
            if (details[i].confidence >= 0.15f) {
                filteredDetails.add(details[i])
            }
        }

        val topConfidence = details.first().confidence

        val sb = StringBuilder()
        sb.append("You are a nutrition assistant. Write 3 short sentences about this meal. Use only the numbers below. Do not invent numbers.\n")

        filteredDetails.forEach { detail ->
            val confPct = (detail.confidence * 100).toInt()
            val cleanLabel = detail.label.replace('_', ' ')
            sb.append("Detected food: $cleanLabel ($confPct% sure)\n")
            if (detail.nutrition != null) {
                val n = detail.nutrition
                sb.append("Per 100 g: ${n.calories} kcal, ${n.protein} g protein, ${n.carbs} g carbs, ${n.fat} g fat. Typical portion: ${n.portionG} g.\n")
            } else {
                sb.append("Nutrition data: not available (mention this briefly instead of guessing).\n")
            }
        }

        sb.append("Question: ${userQuestion.ifEmpty { "Is this a healthy meal?" }}\n")

        if (topConfidence < 0.25f) {
            sb.append("The identification may be wrong.\n")
        }

        sb.append("End with: \"This is general guidance, not medical advice.\"")

        return sb.toString()
    }
}
