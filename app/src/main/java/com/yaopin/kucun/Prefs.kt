package com.yaopin.kucun

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("model", v).apply()

    /** Optional; only needed if the update repository is private. */
    var githubToken: String
        get() = sp.getString("gh_token", "") ?: ""
        set(v) = sp.edit().putString("gh_token", v.trim()).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    var lastCustomer: String
        get() = sp.getString("last_customer", "") ?: ""
        set(v) = sp.edit().putString("last_customer", v).apply()

    var bubbleEnabled: Boolean
        get() = sp.getBoolean("bubble_enabled", true)
        set(v) = sp.edit().putBoolean("bubble_enabled", v).apply()

    /** Show the floating button only while WeChat is in front. */
    var bubbleWeChatOnly: Boolean
        get() = sp.getBoolean("bubble_wechat_only", true)
        set(v) = sp.edit().putBoolean("bubble_wechat_only", v).apply()

    var bubbleX: Int
        get() = sp.getInt("bubble_x", -1)
        set(v) = sp.edit().putInt("bubble_x", v).apply()

    var bubbleY: Int
        get() = sp.getInt("bubble_y", -1)
        set(v) = sp.edit().putInt("bubble_y", v).apply()

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
        val MODELS = listOf(
            "claude-opus-5-5" to "Claude Opus 5.5（最准确）",
            "claude-sonnet-5-5" to "Claude Sonnet 5.5（均衡）",
            "claude-haiku-5-5" to "Claude Haiku 5.5（最便宜）",
        )
    }
}
