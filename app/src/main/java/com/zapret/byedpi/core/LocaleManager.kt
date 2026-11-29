package com.zapret.byedpi.core

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * Язык интерфейса.
 *
 * По умолчанию — язык системы: приложение показывает тот перевод, который
 * подходит телефону (русский, английский, китайский). Пользователь может
 * выбрать язык принудительно в настройках.
 *
 * Реализация намеренно простая и предсказуемая: язык подменяется в
 * `attachBaseContext` каждой активности и службы через
 * `createConfigurationContext`. Это работает на всех версиях Android
 * одинаково и не зависит от системного per-app языка.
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

    /** Сохраняет выбор. Активность сама пересоздаётся вызывающим кодом. */
    fun set(tag: String) {
        val value = if (supported.contains(tag)) tag else SYSTEM
        Prefs.putString(KEY, value)
        AppLog.i(TAG, "Язык интерфейса: ${if (value == SYSTEM) "как в системе" else value}")
    }

    /**
     * Оборачивает контекст с нужной локалью. Возвращает исходный контекст,
     * если выбран язык системы.
     */
    fun wrap(base: Context): Context {
        val tag = current()
        if (tag == SYSTEM) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.setLocale(Locale.forLanguageTag(tag))
            base.createConfigurationContext(config)
        } catch (t: Throwable) {
            AppLog.w(TAG, "Не удалось применить язык $tag: ${t.message}")
            base
        }
    }

    /**
     * Один раз очищает языковые настройки AppCompat, которые могли остаться
     * от прошлой версии приложения. Иначе старая «системная» локаль могла
     * перебивать нашу.
     */
    fun resetLegacyOnce() {
        if (Prefs.getBool(KEY_LEGACY_RESET, false)) return
        try {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        } catch (_: Throwable) {
            // На старых сборках AppCompat может не поддерживать — не критично.
        }
        Prefs.putBool(KEY_LEGACY_RESET, true)
    }

    private const val KEY_LEGACY_RESET = "locale_legacy_reset"
    private const val TAG = "Locale"
    /**
     * Проверяет, совпадает ли локаль уже открытой активности с выбранной,
     * и пересоздаёт её при расхождении.
     *
     * Нужно потому, что смена языка в настройках пересоздаёт только экран
     * настроек: главный экран остаётся в back stack со старой локалью и
     * обновляется лишь при следующем открытии.
     */
    fun applyIfNeeded(activity: android.app.Activity) {
        val want = current()
        val applied = activity.resources.configuration.locales[0].language
        val expected = if (want == SYSTEM) {
            Locale.getDefault().language
        } else {
            want
        }
        if (applied != expected) {
            AppLog.i(TAG, "Локаль экрана ($applied) не совпадает с выбранной ($expected) — пересоздаём")
            activity.recreate()
        }
    }
}
