package com.example.executorchllamademo

import java.util.Locale

/**
 * Matches food names (and their aliases) against text. Pure Kotlin so it can be unit tested.
 *
 * - [findInText] is for typed messages: finds whole-word phrases inside a sentence,
 *   preferring the longest phrase ("cheese fries" wins over "fries").
 * - [exactMatch] is for classifier labels: the whole label must equal a name or alias,
 *   so "Apple dumpling" never gets the nutrition of "Apple".
 */
object FoodMatcher {

    /** Lowercase words with simple plural handling, so "Samosas" and "samosa" match. */
    fun tokens(text: String): List<String> =
        text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace("'s ", " ")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .map { singular(it) }

    private fun singular(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") -> word.dropLast(1)
        else -> word
    }

    private fun phrasesOf(entry: NutritionEntry): List<List<String>> =
        (listOf(entry.name) + entry.aliases).map { tokens(it) }.filter { it.isNotEmpty() }

    fun exactMatch(label: String, entries: List<NutritionEntry>): NutritionEntry? {
        val labelTokens = tokens(label)
        if (labelTokens.isEmpty()) return null
        return entries.firstOrNull { entry -> phrasesOf(entry).any { it == labelTokens } }
    }

    fun findInText(text: String, entries: List<NutritionEntry>, max: Int = 3): List<NutritionEntry> {
        val words = tokens(text)
        if (words.isEmpty()) return emptyList()

        data class Hit(val entry: NutritionEntry, val start: Int, val length: Int)

        val hits = mutableListOf<Hit>()
        for (entry in entries) {
            for (phrase in phrasesOf(entry)) {
                for (start in 0..(words.size - phrase.size)) {
                    if (words.subList(start, start + phrase.size) == phrase) {
                        hits.add(Hit(entry, start, phrase.size))
                    }
                }
            }
        }

        // Longest phrases first; skip hits that overlap words already used.
        val used = BooleanArray(words.size)
        val chosen = mutableListOf<Hit>()
        for (hit in hits.sortedWith(compareByDescending<Hit> { it.length }.thenBy { it.start })) {
            val range = hit.start until hit.start + hit.length
            if (range.any { used[it] }) continue
            if (chosen.any { it.entry.name == hit.entry.name }) continue
            range.forEach { used[it] = true }
            chosen.add(hit)
        }
        return chosen.sortedBy { it.start }.take(max).map { it.entry }
    }
}
