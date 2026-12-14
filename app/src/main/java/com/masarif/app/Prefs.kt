package com.masarif.app

import android.content.Context

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("masarif", Context.MODE_PRIVATE)
    var apiKey: String
        get() = p.getString("api_key", "") ?: ""
        set(v) = p.edit().putString("api_key", v.trim()).apply()
    var geminiKey: String
        get() = p.getString("gemini_key", "") ?: ""
        set(v) = p.edit().putString("gemini_key", v.trim()).apply()
    /** "gemini" (default) or "claude" */
    var provider: String
        get() = p.getString("provider", "gemini") ?: "gemini"
        set(v) = p.edit().putString("provider", v).apply()
    /** Key of the currently selected provider. */
    val activeKey: String get() = if (provider == "gemini") geminiKey else apiKey
    /** Second, free model (Groq) that cross-checks every Gemini answer. */
    var groqKey: String
        get() = p.getString("groq_key", "") ?: ""
        set(v) = p.edit().putString("groq_key", v.trim()).apply()
    var groqModel: String
        // llama-3.3-70b has no strict JSON mode on Groq and kept breaking: move old saves to the new default.
        get() = (p.getString("groq_model", Ai.GROQ_MODEL) ?: Ai.GROQ_MODEL).let { if (it == "llama-3.3-70b-versatile") Ai.GROQ_MODEL else it }
        set(v) = p.edit().putString("groq_model", v.trim().ifBlank { Ai.GROQ_MODEL }).apply()
    var geminiModel: String
        get() = p.getString("gemini_model", Ai.GEMINI_MODEL) ?: Ai.GEMINI_MODEL
        set(v) = p.edit().putString("gemini_model", v.trim().ifBlank { Ai.GEMINI_MODEL }).apply()
    var lock: Boolean
        get() = p.getBoolean("lock", false)
        set(v) = p.edit().putBoolean("lock", v).apply()
    var theme: String
        get() = p.getString("theme", "emerald") ?: "emerald"
        set(v) = p.edit().putString("theme", v).apply()
    var themeMode: String
        get() = p.getString("theme_mode", "system") ?: "system"
        set(v) = p.edit().putString("theme_mode", v).apply()
    var quickAdd: Boolean
        get() = p.getBoolean("quick_add", false)
        set(v) = p.edit().putBoolean("quick_add", v).apply()
    var weekly: Boolean
        get() = p.getBoolean("weekly", true)
        set(v) = p.edit().putBoolean("weekly", v).apply()
    var periodKind: String
        get() = p.getString("period_kind", "month") ?: "month"
        set(v) = p.edit().putString("period_kind", v).apply()
    var fullAi: Boolean
        get() = p.getBoolean("full_ai", true)
        set(v) = p.edit().putBoolean("full_ai", v).apply()
    var useAi: Boolean
        get() = p.getBoolean("use_ai", true)
        set(v) = p.edit().putBoolean("use_ai", v).apply()
    var daysBack: Int
        get() = p.getInt("days_back", 60)
        set(v) = p.edit().putInt("days_back", v).apply()
    var lastStatus: String
        get() = p.getString("last_status", "") ?: ""
        set(v) = p.edit().putString("last_status", v).apply()
    /** Read bank/wallet app notifications through the notification listener (in addition to SMS). */
    var notifEnabled: Boolean
        get() = p.getBoolean("notif_enabled", true)
        set(v) = p.edit().putBoolean("notif_enabled", v).apply()
}
