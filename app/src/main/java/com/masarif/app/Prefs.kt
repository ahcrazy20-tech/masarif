package com.masarif.app

import android.content.Context

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("masarif", Context.MODE_PRIVATE)
    var apiKey: String
        get() = p.getString("api_key", "") ?: ""
        set(v) = p.edit().putString("api_key", v.trim()).apply()
    var useAi: Boolean
        get() = p.getBoolean("use_ai", true)
        set(v) = p.edit().putBoolean("use_ai", v).apply()
    var daysBack: Int
        get() = p.getInt("days_back", 60)
        set(v) = p.edit().putInt("days_back", v).apply()
    var lastStatus: String
        get() = p.getString("last_status", "") ?: ""
        set(v) = p.edit().putString("last_status", v).apply()
}
