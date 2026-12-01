package com.example.executorchllamademo

import java.util.Locale

/**
 * The user's health profile: one goal, vegetarian or not, and allergies.
 * Stored only on the phone. Pure Kotlin (no Android) so it can be unit tested.
 */
data class HealthProfile(
    val goal: Goal? = null,
    val vegetarian: Boolean = false,
    val allergies: Set<Allergen> = emptySet()
) {
    enum class Goal(val label: String) {
        WEIGHT_LOSS("weight loss"),
        DIABETES_FRIENDLY("diabetes-friendly eating"),
        HIGH_PROTEIN("high protein"),
    }

    /** [key] is the tag used in nutrition.json "allergens". */
    enum class Allergen(val key: String, val label: String, val words: List<String>) {
        NUTS("nuts", "nuts", listOf("nut", "nuts", "peanut", "peanuts", "cashew", "cashews", "almond", "almonds", "walnut", "walnuts", "pistachio", "pistachios")),
        GLUTEN("gluten", "gluten", listOf("gluten", "wheat", "celiac", "coeliac")),
        DAIRY("dairy", "dairy", listOf("dairy", "milk", "lactose", "cheese")),
        EGG("egg", "egg", listOf("egg", "eggs")),
        FISH("fish", "fish", listOf("fish")),
        SHELLFISH("shellfish", "shellfish", listOf("shellfish", "shrimp", "shrimps", "prawn", "prawns", "crab", "lobster")),
    }

    val isEmpty: Boolean get() = goal == null && !vegetarian && allergies.isEmpty()

    fun describe(): String {
        if (isEmpty) return "Your profile is empty."
        val parts = mutableListOf<String>()
        goal?.let { parts.add("goal: ${it.label}") }
        if (vegetarian) parts.add("vegetarian (no meat, fish or egg)")
        if (allergies.isNotEmpty()) parts.add("allergies: ${allergies.sortedBy { it.ordinal }.joinToString(", ") { it.label }}")
        return "Your profile: " + parts.joinToString("; ") + "."
    }

    /** Short context for the Llama tip prompt. */
    fun promptContext(): String {
        val parts = mutableListOf<String>()
        goal?.let { parts.add("The user's goal is ${it.label}.") }
        if (vegetarian) parts.add("The user is vegetarian; do not suggest meat, fish or egg.")
        if (allergies.isNotEmpty()) parts.add("Do not suggest foods with ${allergies.joinToString(", ") { it.label }}.")
        return parts.joinToString(" ")
    }

    companion object {
        /** Compact storage form, e.g. "goal=WEIGHT_LOSS;veg=1;allergies=NUTS,DAIRY". */
        fun decode(s: String?): HealthProfile {
            if (s.isNullOrBlank()) return HealthProfile()
            val map = s.split(';').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i > 0) part.substring(0, i) to part.substring(i + 1) else null
            }.toMap()
            return HealthProfile(
                goal = map["goal"]?.let { g -> Goal.values().firstOrNull { it.name == g } },
                vegetarian = map["veg"] == "1",
                allergies = map["allergies"].orEmpty().split(',')
                    .mapNotNull { a -> Allergen.values().firstOrNull { it.name == a } }.toSet()
            )
        }
    }

    fun encode(): String =
        "goal=${goal?.name.orEmpty()};veg=${if (vegetarian) 1 else 0};allergies=${allergies.joinToString(",") { it.name }}"
}

/** Understands chat messages like "I'm allergic to nuts" or "my goal is weight loss". */
object ProfileParser {

    data class Update(
        val clear: Boolean = false,
        val show: Boolean = false,
        val goalSet: Boolean = false,
        val goal: HealthProfile.Goal? = null,
        val vegetarian: Boolean? = null,
        val addAllergies: Set<HealthProfile.Allergen> = emptySet(),
        val removeAllergies: Set<HealthProfile.Allergen> = emptySet(),
        val clearAllergies: Boolean = false,
    )

    private fun rx(p: String) = Regex(p)

    private val clearRx = rx("\\b(clear|reset|delete|erase) (my )?(health )?profile\\b")
    private val showRx = rx("^(show |what is |what's )?(my )?(health )?profile\\??$")
    private val goalIntentRx = rx("\\b(my goal is|my goal:|goal\\s*[:=]|goal is|set (my )?goal( to)?|change (my )?goal( to)?|i want to|i'm trying to|i am trying to|i'd like to|i would like to)\\b")
    private val noGoalRx = rx("\\b(no goal|remove (my )?goal|clear (my )?goal)\\b")
    private val weightLossRx = rx("\\b(lose weight|losing weight|weight ?loss|slim down|cut calories)\\b")
    private val diabetesRx = rx("\\b(diabetes|diabetic|blood sugar)\\b")
    private val proteinRx = rx("\\b(high[- ]?protein|more protein|build muscle|gain muscle|muscle gain)\\b")
    private val notVegRx = rx("\\b(i'm|i am|im) not (a )?(vegetarian|veg|vegan)\\b|\\bi eat (meat|chicken|fish|eggs?)\\b|\\b(i'm|i am|im) (a )?non[- ]?veg(etarian)?\\b")
    private val vegRx = rx("\\b(i'm|i am|im) (a |strictly |pure |fully )*(vegetarian|veg|vegan)\\b|\\bset vegetarian\\b")
    private val allergyIntentRx = rx("\\b(allergic to|allerg(y|ies)|intoleran(t|ce)|can'?t (eat|have) (any )?)")
    private val removeAllergyRx = rx("\\b(not allergic to|no longer allergic|remove (my )?(.* )?allerg(y|ies)|i can eat)\\b")
    private val noAllergiesRx = rx("\\b(no allergies|remove all (my )?allergies|clear (my )?allergies)\\b")

    private fun norm(text: String) = text.lowercase(Locale.ROOT).replace('’', '\'').trim()

    private fun allergensIn(t: String): Set<HealthProfile.Allergen> {
        val words = t.split(Regex("[^\\p{L}]+")).toSet()
        return HealthProfile.Allergen.values().filter { a -> a.words.any { it in words } }.toSet()
    }

    /** Returns null when the message is not about the profile. */
    fun parse(text: String): Update? {
        val t = norm(text)
        if (t.isEmpty()) return null
        if (clearRx.containsMatchIn(t)) return Update(clear = true)
        if (showRx.matches(t)) return Update(show = true)

        var update = Update()
        var found = false

        if (noGoalRx.containsMatchIn(t)) {
            update = update.copy(goalSet = true, goal = null); found = true
        } else if (goalIntentRx.containsMatchIn(t) || t.startsWith("goal")) {
            val goal = when {
                weightLossRx.containsMatchIn(t) -> HealthProfile.Goal.WEIGHT_LOSS
                proteinRx.containsMatchIn(t) -> HealthProfile.Goal.HIGH_PROTEIN
                diabetesRx.containsMatchIn(t) -> HealthProfile.Goal.DIABETES_FRIENDLY
                else -> null
            }
            if (goal != null) { update = update.copy(goalSet = true, goal = goal); found = true }
        }

        if (notVegRx.containsMatchIn(t)) { update = update.copy(vegetarian = false); found = true }
        else if (vegRx.containsMatchIn(t)) { update = update.copy(vegetarian = true); found = true }

        when {
            noAllergiesRx.containsMatchIn(t) -> { update = update.copy(clearAllergies = true); found = true }
            removeAllergyRx.containsMatchIn(t) -> {
                val a = allergensIn(t)
                if (a.isNotEmpty()) { update = update.copy(removeAllergies = a); found = true }
            }
            allergyIntentRx.containsMatchIn(t) -> {
                val a = allergensIn(t)
                if (a.isNotEmpty()) { update = update.copy(addAllergies = a); found = true }
            }
        }
        return if (found) update else null
    }

    fun apply(profile: HealthProfile, u: Update): HealthProfile {
        if (u.clear) return HealthProfile()
        var p = profile
        if (u.goalSet) p = p.copy(goal = u.goal)
        u.vegetarian?.let { p = p.copy(vegetarian = it) }
        if (u.clearAllergies) p = p.copy(allergies = emptySet())
        p = p.copy(allergies = p.allergies + u.addAllergies - u.removeAllergies)
        return p
    }

    fun confirmation(before: HealthProfile, after: HealthProfile, u: Update): String = when {
        u.clear -> "Your profile has been cleared."
        u.show -> after.describe() + if (after.isEmpty) " " + HELP else ""
        before == after -> "Your profile is unchanged. " + after.describe()
        else -> "Got it, saved on your phone. " + after.describe()
    }

    const val HELP =
        "You can tell me things like \"my goal is weight loss\", \"I'm vegetarian\" or \"I'm allergic to nuts\", and I'll tailor my advice."
}

/** Deterministic advice from the profile (never from Llama). */
object ProfileAdvice {

    fun allergyWarnings(entry: NutritionEntry, profile: HealthProfile): List<String> {
        val hits = profile.allergies.filter { it.key in entry.allergens }
        if (hits.isEmpty()) return emptyList()
        val names = hits.sortedBy { it.ordinal }.joinToString(" and ") { it.label }
        return listOf("⚠️ Allergy alert: ${entry.name} often contains $names. Please check the ingredients before eating.")
    }

    fun vegetarianWarning(entry: NutritionEntry, profile: HealthProfile): String? =
        if (profile.vegetarian && entry.vegetarian == false) "Note: ${entry.name} is usually not vegetarian." else null

    /**
     * A note about the whole meal for the user's goal, or null.
     * [heavyFood]: some food in the meal is high in calories, sugar or fat per 100 g.
     */
    fun goalNote(totals: MealCalculator.Totals, sugaryFood: Boolean, profile: HealthProfile, heavyFood: Boolean = false): String? {
        return when (profile.goal) {
            HealthProfile.Goal.WEIGHT_LOSS -> when {
                totals.calories > 600 -> "For your weight-loss goal, this is a heavy meal (about ${Math.round(totals.calories)} kcal); a smaller portion would fit better."
                heavyFood -> "For your weight-loss goal, keep this as an occasional treat."
                totals.calories <= 350 -> "This fits well with your weight-loss goal."
                else -> null
            }
            HealthProfile.Goal.DIABETES_FRIENDLY -> when {
                totals.carbs > 60 || sugaryFood ->
                    "For diabetes-friendly eating, this is high in carbs or sugar; a smaller portion with vegetables or protein may help. Please follow your doctor's or dietitian's advice."
                totals.carbs <= 30 -> "This is fairly low in carbs, which suits diabetes-friendly eating."
                else -> null
            }
            HealthProfile.Goal.HIGH_PROTEIN -> if (totals.protein >= 20) {
                "Good for your high-protein goal: about ${MealCalculator.num(totals.protein)} g protein."
            } else {
                "This is low in protein for your goal; adding ${proteinIdeas(profile)} would help."
            }
            null -> null
        }
    }

    /** Protein sides that respect vegetarian and allergy settings. */
    fun proteinIdeas(profile: HealthProfile): String {
        val ideas = listOf(
            "dal" to (null to true),
            "paneer" to (HealthProfile.Allergen.DAIRY to true),
            "eggs" to (HealthProfile.Allergen.EGG to false),
            "chicken" to (null to false),
            "chickpeas" to (null to true),
        ).filter { (_, rule) ->
            val (allergen, veg) = rule
            (allergen == null || allergen !in profile.allergies) && (!profile.vegetarian || veg)
        }.map { it.first }.take(3)
        return when (ideas.size) {
            0 -> "a protein-rich side"
            1 -> ideas[0]
            else -> ideas.dropLast(1).joinToString(", ") + " or " + ideas.last()
        }
    }
}
