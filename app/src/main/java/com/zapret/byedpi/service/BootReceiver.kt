package com.zapret.byedpi.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.zapret.byedpi.core.AppLog
import com.zapret.byedpi.core.Autostart
import com.zapret.byedpi.core.VpnPhase
import com.zapret.byedpi.core.VpnRuntime
import com.zapret.byedpi.telegram.TelegramProxyService
import com.zapret.byedpi.telegram.TelegramRuntime
import com.zapret.byedpi.util.NotificationHelper

/**
 * Автозапуск обхода после перезагрузки телефона и после обновления приложения.
 *
 * Что именно поднимать, решает пользователь в настройках (по умолчанию —
 * ничего). VPN стартует без диалога согласия только если разрешение уже было
 * выдано раньше; иначе система просто не даст поднять туннель, и мы честно
 * пишем об этом в журнал и в уведомление о проблеме.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val relevant = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!relevant) return

        if (!Autostart.anyEnabled()) {
            AppLog.i(TAG, "Автозапуск отключён — ничего не запускаем ($action)")
            return
        }

        AppLog.i(
            TAG,
            "Автозапуск ($action): VPN=${Autostart.vpnEnabled()}, прокси=${Autostart.proxyEnabled()}"
        )

        if (Autostart.vpnEnabled()) startVpn(context)
        if (Autostart.proxyEnabled()) startProxy(context)
    }

    private fun startVpn(context: Context) {
        if (VpnRuntime.state.value.phase == VpnPhase.RUNNING) {
            AppLog.i(TAG, "VPN уже работает — пропускаем автозапуск")
            return
        }
        try {
            VpnController.start(context)
        } catch (t: Throwable) {
            AppLog.e(TAG, "Автозапуск VPN не удался: ${t.message}", t)
            NotificationHelper.notifyProblem(
                context,
                NotificationHelper.Target.VPN,
                context.getString(com.zapret.byedpi.R.string.autostart_vpn_failed)
            )
        }
    }

    private fun startProxy(context: Context) {
        if (TelegramRuntime.state.value.phase == com.zapret.byedpi.telegram.TelegramPhase.RUNNING) {
            AppLog.i(TAG, "Прокси уже работает — пропускаем автозапуск")
            return
        }
        try {
            TelegramProxyService.start(context)
        } catch (t: Throwable) {
            AppLog.e(TAG, "Автозапуск прокси не удался: ${t.message}", t)
            NotificationHelper.notifyProblem(
                context,
                NotificationHelper.Target.PROXY,
                context.getString(com.zapret.byedpi.R.string.autostart_proxy_failed)
            )
        }
    }

    companion object {
        private const val TAG = "BootReceiver"

        /** Нужен ли автозапуск вообще — вынесено для тестов и логов. */
        fun supportedSince(): Int = Build.VERSION.SDK_INT
    }
}
