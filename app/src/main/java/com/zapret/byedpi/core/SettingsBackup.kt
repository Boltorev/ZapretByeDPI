package com.zapret.byedpi.core

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File

/**
 * Резервная копия настроек: пресет, правила приложений, свои домены,
 * настройки Telegram и автозапуска.
 *
 * Формат — обычный JSON, чтобы копию можно было прочитать глазами и
 * перенести на новый телефон. Файл пользователь выбирает сам (SAF),
 * поэтому разрешений на хранилище не нужно.
 */
object SettingsBackup {

    private const val VERSION = 1
    private const val KEY_VERSION = "backup_version"
    private const val KEY_APP = "app"
    private const val KEY_PREFS = "prefs"
    private const val KEY_DOMAINS = "domains"

    /** Сохраняет настройки в выбранный файл. true — успех. */
    fun export(context: Context, uri: Uri): Boolean {
        return try {
            writeBackup(context, uri)
        } catch (t: Throwable) {
            AppLog.e(TAG, "Не удалось сохранить настройки: ${t.message}", t)
            false
        }
    }

    private fun writeBackup(context: Context, uri: Uri): Boolean {
        return try {
        val root = JSONObject()
        root.put(KEY_VERSION, VERSION)
        root.put(KEY_APP, "ZapretByeDPI")

        val prefsJson = JSONObject()
        for ((key, value) in Prefs.all()) {
            when (value) {
                is String, is Boolean, is Int, is Long, is Float -> prefsJson.put(key, value)
            }
        }
        root.put(KEY_PREFS, prefsJson)
        root.put(KEY_DOMAINS, DomainStore.loadText(context))

            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(root.toString(2).toByteArray(Charsets.UTF_8))
            } ?: return false
            AppLog.i(TAG, "Настройки сохранены в $uri")
            true
        } catch (t: Throwable) {
            AppLog.e(TAG, "Не удалось сохранить настройки: ${t.message}", t)
            false
        }
    }

    /** Читает копию и применяет её. Возвращает число восстановленных ключей или -1. */
    fun import(context: Context, uri: Uri): Int {
        return try {
            val text = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()?.use { it.readText() }
                ?: return -1
            val root = JSONObject(text)
            val prefsJson = root.optJSONObject(KEY_PREFS) ?: return -1

            val values = mutableMapOf<String, Any?>()
            val names = prefsJson.keys()
            while (names.hasNext()) {
                val key = names.next()
                values[key] = prefsJson.get(key)
            }
            Prefs.replaceAll(values)

            val domains = root.optString(KEY_DOMAINS, "")
            if (domains.isNotEmpty()) DomainStore.save(context, domains)

            AppLog.i(
                TAG,
                "Настройки восстановлены: ключей ${values.size}, доменов ${DomainStore.load(context).size}"
            )
            values.size
        } catch (t: Throwable) {
            AppLog.e(TAG, "Не удалось загрузить настройки: ${t.message}", t)
            -1
        }
    }

    /** Имя файла по умолчанию для диалога сохранения. */
    fun suggestFileName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        return "zapret-settings-$stamp.json"
    }

    private const val TAG = "SettingsBackup"

    /** true — файл похож на нашу копию (для предупреждения при импорте). */
    fun looksLikeBackup(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val head = reader.readText().take(4096)
            head.contains("\"app\"") && head.contains("ZapretByeDPI")
        } ?: false
    } catch (t: Throwable) {
        false
    }

    /** Забыть все настройки (кнопка «сбросить»). Не используется в UI пока. */
    fun clearAll(context: Context) {
        Prefs.replaceAll(emptyMap())
        DomainStore.file(context).delete()
    }

    private fun File.existsText(): Boolean = isFile && length() > 0
}
