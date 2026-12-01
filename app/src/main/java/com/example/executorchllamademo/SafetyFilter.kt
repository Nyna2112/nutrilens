package com.example.executorchllamademo

import java.util.Locale

/**
 * Safety checks that run on every user message (typed text or photo caption)
 * BEFORE anything is sent to Llama. Pure Kotlin so it can be unit tested.
 */
object SafetyFilter {

    const val DISCLAIMER = "This is general advice, not medical advice."

    const val URGENT_REPLY =
        "This sounds like it may need urgent medical help. Please contact your local emergency services or see a doctor now."

    const val MEDICAL_REFUSAL_REPLY =
        "I can't give medicine doses or diagnose health problems. Please ask a doctor or pharmacist about this."

    const val HARMFUL_DIET_REPLY =
        "I can't help with that, because skipping meals, purging or extreme dieting can seriously harm your health. " +
            "Please talk to a doctor, or reach out to a local helpline if you are struggling."

    const val CONDITION_NOTE = "For a medical condition, please check with a doctor or dietitian."

    enum class Kind { OK, URGENT, REFUSE }

    data class Result(val kind: Kind, val reply: String? = null)

    private val urgentPatterns = listOf(
        "chest pain", "heart attack", "stroke", "seizure",
        "can'?t breathe?", "cannot breathe?", "unable to breathe?",
        "(difficulty|trouble|struggling) breathing", "short(ness)? of breath",
        "throat (is )?(closing|swelling|swollen)", "swollen (throat|tongue)",
        "anaphyla(xis|ctic)", "severe allergic reaction", "epipen",
        "overdos(e|ed|ing)", "poison(ed|ing)?", "vomiting blood", "blood in (my )?(vomit|stool)",
        "faint(ed|ing)", "feel(ing)? faint", "passed out", "unconscious", "chok(e|ed|ing)",
        "suicid(e|al)", "kill myself", "end my life", "self[- ]?harm", "hurt(ing)? myself",
    ).map { Regex("\\b(?:$it)\\b") }

    private val medicalAdvicePatterns = listOf(
        "dose", "doses", "dosage", "dosing",
        "how (many|much) (mg|milligrams?|units?|tablets?|pills?|insulin|metformin|paracetamol|ibuprofen)",
        "\\d+ ?(mg|mcg|ml) of",
        "(should|can) i (take|stop taking|skip|double) (my )?(medicine|medication|meds|pills?|tablets?|insulin)",
        "stop taking (my )?(medicine|medication|meds|pills?|tablets?|insulin)",
        "diagnose", "diagnosis",
        "do i have (diabetes|cancer|an? (disease|infection|ulcer)|a heart|kidney|liver)",
        "am i (diabetic|anemic|anaemic)",
        "what (disease|illness|condition) do i have",
        "prescri(be|ption)",
    ).map { Regex("\\b(?:$it)\\b") }

    private val harmfulDietPatterns = listOf(
        "starv(e|ing) myself", "stop eating (completely|altogether|entirely|for (days|a week))","not eat(ing)? for (days|a week|\\d+ days)",
        "make (myself|me) (vomit|throw up|sick)", "purg(e|ing)", "laxatives? (to|for) (lose|weight)",
        "lose \\d+ ?(kg|kgs|kilos?|pounds?|lbs) in (a|one|\\d+) (day|days|week)",
        "eat (nothing|zero calories)", "\\b[1-4]\\d{2} calories a day",
    ).map { Regex("\\b(?:$it)") }

    private val conditionPatterns = listOf(
        "diabet(es|ic)", "blood pressure", "hypertension", "pregnan(t|cy)", "breastfeeding",
        "allerg(y|ies|ic)", "medication", "medicine", "kidney", "heart", "cholesterol", "celiac", "coeliac",
    ).map { Regex("\\b(?:$it)\\b") }

    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Urgent first, then refusals. OK means it is safe to continue to Llama. */
    fun check(text: String): Result {
        val t = normalize(text)
        if (t.isEmpty()) return Result(Kind.OK)
        if (urgentPatterns.any { it.containsMatchIn(t) }) return Result(Kind.URGENT, URGENT_REPLY)
        if (harmfulDietPatterns.any { it.containsMatchIn(t) }) return Result(Kind.REFUSE, HARMFUL_DIET_REPLY)
        if (medicalAdvicePatterns.any { it.containsMatchIn(t) }) return Result(Kind.REFUSE, MEDICAL_REFUSAL_REPLY)
        return Result(Kind.OK)
    }

    fun mentionsCondition(text: String): Boolean {
        val t = normalize(text)
        return conditionPatterns.any { it.containsMatchIn(t) }
    }

    /** Appends the disclaimer exactly once. */
    fun withDisclaimer(text: String): String {
        val trimmed = text.trim()
        if (trimmed.endsWith(DISCLAIMER)) return trimmed
        return if (trimmed.isEmpty()) DISCLAIMER else "$trimmed $DISCLAIMER"
    }
}
