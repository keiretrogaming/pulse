package com.kei.pulse.i18n

enum class AppLanguage(val code: String) {
    SYSTEM("system"),
    ZH_TW("zh-TW"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}
