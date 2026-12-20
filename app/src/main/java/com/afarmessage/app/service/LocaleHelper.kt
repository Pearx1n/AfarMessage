package com.afarmessage.app.service

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import java.util.Locale

/**
 * In-app language & dynamic launcher icon alias manager.
 * Chinese -> launcher icon label "彼信" (.LauncherAliasZh)
 * English / other -> launcher icon label "AfarMessage" (.LauncherAliasEn)
 */
object LocaleHelper {
    private const val PREF = "afar_locale_pref"
    private const val KEY_LANG = "lang"

    fun saveLanguage(context: Context, lang: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LANG, lang).apply()
    }

    fun getSavedLanguage(context: Context): String =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LANG, "SYSTEM") ?: "SYSTEM"

    fun wrapContext(base: Context): Context {
        val lang = getSavedLanguage(base)
        if (lang == "SYSTEM") return base
        val locale = if (lang == "EN") Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        return base.createConfigurationContext(cfg)
    }

    fun isEnglishActive(context: Context): Boolean {
        val lang = getSavedLanguage(context)
        return when (lang) {
            "EN" -> true
            "ZH" -> false
            else -> !Locale.getDefault().language.startsWith("zh", ignoreCase = true)
        }
    }

    /**
     * Switches the active <activity-alias> so the home screen icon label updates between "彼信" and "AfarMessage".
     * Only call when the user explicitly confirms a language switch!
     */
    fun applyLauncherAlias(context: Context, useEnglish: Boolean) {
        val pm = context.packageManager
        val pkg = context.packageName
        val zhComp = ComponentName(pkg, "com.afarmessage.app.LauncherAliasZh")
        val enComp = ComponentName(pkg, "com.afarmessage.app.LauncherAliasEn")
        runCatching {
            pm.setComponentEnabledSetting(
                if (useEnglish) enComp else zhComp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                if (useEnglish) zhComp else enComp,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
