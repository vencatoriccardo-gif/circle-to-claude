package app.circletoclaude

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "").orEmpty().trim()
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = sp.getString("model", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("model", v.trim()).apply()

    var prompt: String
        get() = sp.getString("prompt", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_PROMPT
        set(v) = sp.edit().putString("prompt", v.trim()).apply()

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        const val DEFAULT_PROMPT = "Cos'è? Spiegamelo in breve."
    }
}
