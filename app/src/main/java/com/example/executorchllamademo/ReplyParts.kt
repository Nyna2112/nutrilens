package com.example.executorchllamademo

/**
 * Splits an assistant reply into parts the chat styles differently:
 * allergy/vegetarian warnings (amber), an emergency message (red), the body, and the disclaimer (small grey footnote).
 * Pure Kotlin so it can be unit tested.
 */
data class ReplyParts(
    val warnings: List<String>,
    val urgent: Boolean,
    val body: String,
    val hasDisclaimer: Boolean
) {
    companion object {
        private const val WARNING_SIGN = "⚠️"

        fun of(text: String): ReplyParts {
            var rest = text.trim()
            val hasDisclaimer = rest.endsWith(SafetyFilter.DISCLAIMER)
            if (hasDisclaimer) rest = rest.removeSuffix(SafetyFilter.DISCLAIMER).trim()

            val lines = rest.lines()
            val warnings = lines.takeWhile { it.startsWith(WARNING_SIGN) || it.startsWith("Note: ") }
            val body = lines.drop(warnings.size).joinToString("\n").trim()
            return ReplyParts(
                warnings = warnings.map { it.removePrefix(WARNING_SIGN).trim() },
                urgent = body.startsWith(SafetyFilter.URGENT_REPLY),
                body = body,
                hasDisclaimer = hasDisclaimer
            )
        }
    }
}
