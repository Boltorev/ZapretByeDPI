package com.zapret.byedpi.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import com.zapret.byedpi.core.AppLog
import com.zapret.byedpi.core.Prefs

/**
 * Оптимизация батареи.
 *
 * Android душит фоновые службы, и обход «умирает» через несколько минут,
 * особенно на Xiaomi, Huawei и Samsung. Пользователю нужно разрешить
 * приложению работать без оптимизации — просим об этом явно и показываем
 * состояние на главном экране.
 */
object PowerHelper {
    private const val TAG = "PowerHelper"

    /** Пользователь уже отправлял запрос на работу в фоне. */
    const val KEY_REQUESTED = "battery_banner_requested"

    /** Плашку про фон скрыли вручную или после запроса. */
    const val KEY_DISMISSED = "battery_banner_dismissed"

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val manager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true
        return manager.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Пользователь уже просил исключение из оптимизации. На MIUI системный
     * флаг часто не обновляется, поэтому одного запроса достаточно, чтобы
     * не показывать плашку и не считать это ошибкой в проверке обхода.
     */
    fun batteryRequestAccepted(): Boolean =
        Prefs.getBool(KEY_REQUESTED, false) || Prefs.getBool(KEY_DISMISSED, false)

    /** Открывает системный диалог «не оптимизировать». */
    fun requestIgnore(context: Context) {
        val intent = Intent(
            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (t: ActivityNotFoundException) {
            AppLog.w(TAG, "Диалог батареи недоступен: ${t.message}")
            openBatterySettings(context)
        } catch (t: Throwable) {
            AppLog.w(TAG, "Не удалось открыть диалог батареи: ${t.message}")
        }
    }

    /** Запасной путь: список оптимизаций в настройках системы. */
    fun openBatterySettings(context: Context) {
        val intent = Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            AppLog.w(TAG, "Настройки батареи недоступны: ${t.message}")
        }
    }
}
