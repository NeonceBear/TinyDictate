package com.tinydictate.app

import android.content.Context

object DictationPrefs {
    private const val PREFS_NAME = "tinydictate_prefs"
    private const val KEY_LANG = "selected_lang"

    const val LANG_EN = "en"
    const val LANG_HI = "hi"

    fun getLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lang = prefs.getString(KEY_LANG, LANG_EN)
        return if (lang == LANG_HI) LANG_HI else LANG_EN
    }

    fun setLanguage(context: Context, lang: String) {
        val normalized = if (lang == LANG_HI) LANG_HI else LANG_EN
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANG, normalized)
            .apply()
    }

    fun toggleLanguage(context: Context): String {
        val next = if (getLanguage(context) == LANG_EN) LANG_HI else LANG_EN
        setLanguage(context, next)
        return next
    }

    fun displayLabel(lang: String): String {
        return if (lang == LANG_HI) "HI" else "EN"
    }
}
