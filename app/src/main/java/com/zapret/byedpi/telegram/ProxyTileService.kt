package com.zapret.byedpi.telegram

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.zapret.byedpi.R
import com.zapret.byedpi.core.AppLog

/**
 * Плитка «Telegram-прокси» в шторке.
 *
 * Включает и выключает WS-прокси для Telegram. Плитки VPN и прокси
 * независимы: можно держать в шторке обе и включать по отдельности.
 */
class ProxyTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        val running = TelegramRuntime.state.value.phase == TelegramPhase.RUNNING ||
            TelegramRuntime.state.value.phase == TelegramPhase.STARTING
        if (running) {
            TelegramProxyService.stop(this)
        } else {
            startProxy()
        }
        render()
    }

    private fun startProxy() {
        try {
            TelegramProxyService.start(this)
        } catch (t: Throwable) {
            AppLog.e(TAG, "Плитка: не удалось запустить прокси: ${t.message}", t)
        }
    }

    private fun render() {
        val tile: Tile = qsTile ?: return
        val phase = TelegramRuntime.state.value.phase
        val running = phase == TelegramPhase.RUNNING || phase == TelegramPhase.STARTING
        tile.state = when {
            running -> Tile.STATE_ACTIVE
            phase == TelegramPhase.ERROR -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = getString(R.string.tile_proxy_label)
        tile.contentDescription = getString(
            if (running) R.string.tile_proxy_state_on else R.string.tile_proxy_state_off
        )
        tile.icon = Icon.createWithResource(this, R.drawable.ic_nav_telegram)
        tile.updateTile()
    }

    companion object {
        private const val TAG = "ProxyTile"

        /** Требуется ли перезапуск после смены канала (для тестов). */
        fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N

        /**
         * Просит систему перерисовать плитку сразу, а не при следующем
         * открытии шторки: состояние меняют и из приложения, и из уведомления.
         */
        fun refresh(context: android.content.Context) {
            try {
                TileService.requestListeningState(
                    context,
                    android.content.ComponentName(context, ProxyTileService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }
}
