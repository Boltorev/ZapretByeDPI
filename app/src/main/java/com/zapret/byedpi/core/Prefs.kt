package com.zapret.byedpi.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Единая точка доступа к настройкам приложения (SharedPreferences).
 *
 * На этапе 1 хранится только выбранный пресет. На следующих этапах сюда
 * добавятся:
 *  - режим Per-App VPN (все / только выбранные / все кроме выбранных);
 *  - набор выбранных пакетов;
 *  - пользовательский список доменов;
 *  - флаги IPSet/Game Filter и порты.
 *
 * init() вызывается один раз из ZapretApp.onCreate(), поэтому остальной код
 * может обращаться к Prefs без передачи Context.
 */
object Prefs {
    private const val FILE_NAME = "zapret_prefs"
    private const val KEY_PRESET = "preset_name"
    private const val DEFAULT_PRESET = "AUTO"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
        }
    }

    /**
     * Имя текущего пресета. Пока это просто строка: на этапе 3 PresetManager
     * начнёт загружать одноимённый файл из assets/presets/.
     */
    var presetName: String
        get() = prefs.getString(KEY_PRESET, DEFAULT_PRESET) ?: DEFAULT_PRESET
        set(value) = prefs.edit().putString(KEY_PRESET, value).apply()

    fun getString(key: String, default: String = ""): String =
        prefs.getString(key, default) ?: default

    fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun getBool(key: String, default: Boolean = false): Boolean =
        prefs.getBoolean(key, default)

    fun putBool(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    /** Все сохранённые значения — для резервной копии настроек. */
    fun all(): Map<String, Any?> = prefs.all

    /**
     * Заменяет настройки набором из резервной копии.
     * Ключи, которых нет в копии, сбрасываются к значениям по умолчанию.
     */
    fun replaceAll(values: Map<String, Any?>) {
        val editor = prefs.edit().clear()
        for ((key, value) in values) {
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
            }
        }
        editor.apply()
    }
}
