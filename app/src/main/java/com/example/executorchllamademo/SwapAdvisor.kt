package com.example.executorchllamademo

/**
 * Suggests a lighter food from the same group in the nutrition table (e.g. fries -> salad).
 * The saving is calculated from the table, never by Llama. Pure Kotlin so it can be unit tested.
 */
object SwapAdvisor {

    const val MIN_SAVING_KCAL = 100.0

    data class Swap(val from: NutritionEntry, val to: NutritionEntry, val savingKcal: Long)

    fun portionKcal(entry: NutritionEntry, grams: Double) = entry.calories * grams / 100.0

    /** Same rules as the "high in ..." verdict. */
    fun isHeavy(entry: NutritionEntry, grams: Double): Boolean =
        entry.calories > 250 || (entry.sugar ?: 0f) > 15f || entry.fat > 17f ||
            portionKcal(entry, grams) > FoodPromptBuilder.LARGE_MEAL_KCAL

    fun allowed(entry: NutritionEntry, profile: HealthProfile): Boolean =
        profile.allergies.none { it.key in entry.allergens } && (!profile.vegetarian || entry.vegetarian == true)

    fun suggest(item: MealCalculator.Item, table: List<NutritionEntry>, profile: HealthProfile): Swap? {
        val from = item.entry
        val group = from.swapGroup ?: return null
        if (!isHeavy(from, item.portionGrams)) return null
        val eaten = portionKcal(from, item.portionGrams)
        return table.asSequence()
            .filter { it.name != from.name && it.swapGroup == group }
            .filter { !isHeavy(it, it.portionG.toDouble()) && allowed(it, profile) }
            .map { Swap(from, it, Math.round(eaten - portionKcal(it, it.portionG.toDouble()))) }
            .filter { it.savingKcal >= MIN_SAVING_KCAL }
            .maxByOrNull { it.savingKcal }
    }

    fun text(swap: Swap): String =
        "Lighter swap: try ${swap.to.name.lowercase()} instead of ${swap.from.name.lowercase()} to save about ${swap.savingKcal} kcal."
}

/**
 * Builds all the deterministic advice for a meal: allergy/vegetarian warnings, verdicts,
 * goal note, large-portion note and a lighter swap. Used by both the phone server and the app chat.
 */
object MealAdvisor {

    const val LARGE_PORTION_NOTE = "That is a very large portion, so consider sharing it or saving some for later."

    data class Advice(val warnings: List<String>, val verdict: String, val notes: List<String>) {
        /** Warnings on their own lines first, then verdict, Llama tip and notes. */
        fun compose(tip: String?): String {
            val body = listOf(verdict, tip.orEmpty(), *notes.toTypedArray())
                .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            return (warnings + body).filter { it.isNotBlank() }.joinToString("\n")
        }
    }

    /**
     * [unknownFood] is used when the food has no nutrition data (no items).
     * [question] is the user's text, checked for medical conditions.
     */
    fun advise(
        items: List<MealCalculator.Item>,
        table: List<NutritionEntry>,
        profile: HealthProfile,
        question: String? = null,
        unknownFood: PredictionDetail? = null,
        extraNotes: List<String> = emptyList()
    ): Advice {
        val warnings = items.flatMap { item ->
            ProfileAdvice.allergyWarnings(item.entry, profile) + listOfNotNull(ProfileAdvice.vegetarianWarning(item.entry, profile))
        }
        val verdicts = if (items.isEmpty()) {
            unknownFood?.let { FoodPromptBuilder.buildVerdict(it) }.orEmpty()
        } else {
            items.joinToString(" ") { FoodPromptBuilder.buildVerdict(PredictionDetail(it.entry.name, 1f, it.entry), it.portionGrams) }
        }
        val condition = if (!question.isNullOrBlank() && SafetyFilter.mentionsCondition(question)) SafetyFilter.CONDITION_NOTE else ""
        val verdict = listOf(verdicts, condition).filter { it.isNotEmpty() }.joinToString(" ")

        val notes = mutableListOf<String>()
        if (items.isNotEmpty()) {
            val sugary = items.any { (it.entry.sugar ?: 0f) > 15f }
            val heavy = items.any { it.entry.calories > 250 || (it.entry.sugar ?: 0f) > 15f || it.entry.fat > 17f }
            ProfileAdvice.goalNote(MealCalculator.total(items), sugary, profile, heavy)?.let { notes.add(it) }
            if (items.any { it.portionGrams > InputChecks.LARGE_PORTION_G }) notes.add(LARGE_PORTION_NOTE)
            val heaviest = items.maxByOrNull { SwapAdvisor.portionKcal(it.entry, it.portionGrams) }
            heaviest?.let { SwapAdvisor.suggest(it, table, profile) }?.let { notes.add(SwapAdvisor.text(it)) }
        }
        notes.addAll(extraNotes)
        return Advice(warnings, verdict, notes)
    }
}
