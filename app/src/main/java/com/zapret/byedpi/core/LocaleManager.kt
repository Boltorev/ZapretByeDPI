package com.zapret.byedpi.core

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * Язык интерфейса.
 *
 * По умолчанию — язык системы: приложение показывает тот перевод, который
 * подходит телефону (русский, английский, китайский). Пользователь может
 * выбрать язык принудительно в настройках; выбор хранится в Prefs и
 * применяется при старте процесса.
 */
object LocaleManager {
    private const val KEY = "app_language"

    /** Пустая строка — «как в системе». */
    const val SYSTEM = ""
    const val RUSSIAN = "ru"
    const val ENGLISH = "en"
    const val CHINESE = "zh"

    val supported: List<String> = listOf(SYSTEM, RUSSIAN, ENGLISH, CHINESE)

    fun current(): String {
        val stored = Prefs.getString(KEY, SYSTEM)
        return if (supported.contains(stored)) stored else SYSTEM
    }

    /** Применяет сохранённый язык. Вызывается из ZapretApp.onCreate(). */
    fun apply() {
        val tag = current()
        val wanted = if (tag == SYSTEM) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        if (AppCompatDelegate.getApplicationLocales() != wanted) {
            AppCompatDelegate.setApplicationLocales(wanted)
        }
    }

    /** Меняет язык и сохраняет выбор. Активности пересоздадутся сами. */
    fun set(context: Context, tag: String) {
        val value = if (supported.contains(tag)) tag else SYSTEM
        Prefs.putString(KEY, value)
        apply()
        AppLog.i(TAG, "Язык интерфейса: ${if (value == SYSTEM) "как в системе" else value}")
    }

    /** Строка для показа в настройках: «как в системе» / код языка. */
    fun displayTag(): String = current()

    private const val TAG = "Locale"
}
