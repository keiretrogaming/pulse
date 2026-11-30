package com.kei.pulse.i18n

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

object LocaleHelper {
    fun applyLanguage(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
            val desired = when (language) {
                AppLanguage.SYSTEM -> LocaleList.getEmptyLocaleList()
                AppLanguage.EN -> LocaleList(Locale.ENGLISH)
                AppLanguage.ZH_TW -> LocaleList(Locale.TRADITIONAL_CHINESE)
            }
            if (localeManager.applicationLocales != desired) {
                localeManager.applicationLocales = desired
            }
        } else {
            val targetLocale = when (language) {
                AppLanguage.SYSTEM -> null
                AppLanguage.EN -> Locale.ENGLISH
                AppLanguage.ZH_TW -> Locale.TRADITIONAL_CHINESE
            } ?: return
            Locale.setDefault(targetLocale)
            val config = context.resources.configuration
            config.setLocale(targetLocale)
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(config, context.resources.displayMetrics)
        }
    }
}
