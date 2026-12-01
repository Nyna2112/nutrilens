package com.example.executorchllamademo

import android.content.Context

/**
 * Keeps health profiles on the phone only (SharedPreferences), one per user id.
 * The in-app chat uses [APP_USER]; WhatsApp users are keyed by an id the relay
 * derives from the phone number with a one-way hash, so no number is stored here.
 */
class ProfileStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("health_profiles", Context.MODE_PRIVATE)

    fun get(userId: String): HealthProfile = HealthProfile.decode(prefs.getString(key(userId), null))

    fun set(userId: String, profile: HealthProfile) {
        prefs.edit().apply {
            if (profile.isEmpty) remove(key(userId)) else putString(key(userId), profile.encode())
        }.apply()
    }

    /**
     * Applies a profile command in [text], if there is one.
     * Returns the (possibly updated) profile and a confirmation to show, or null when [text] isn't a command.
     */
    fun handle(userId: String, text: String): Pair<HealthProfile, String?> {
        val before = get(userId)
        val update = ProfileParser.parse(text) ?: return before to null
        val after = ProfileParser.apply(before, update)
        if (after != before) set(userId, after)
        return after to ProfileParser.confirmation(before, after, update)
    }

    private fun key(userId: String) = "p_" + userId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(64)

    companion object {
        const val APP_USER = "app"
        const val DEFAULT_WHATSAPP_USER = "whatsapp"

        /** Text with allergen words removed, so "allergic to eggs" doesn't look up "Boiled egg". */
        fun withoutAllergenWords(text: String): String {
            val words = HealthProfile.Allergen.values().flatMap { it.words }.toSet()
            return text.split(Regex("(?<=\\s)|(?=\\s)")).joinToString("") { token ->
                if (token.lowercase().trim(',', '.', '!', '?') in words) "" else token
            }
        }
    }
}
