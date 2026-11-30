package com.zapret.byedpi.service

import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.zapret.byedpi.MainActivity
import com.zapret.byedpi.R
import com.zapret.byedpi.core.VpnPhase
import com.zapret.byedpi.core.VpnRuntime

/**
 * Плитка «Обход DPI» в шторке быстрых настроек.
 *
 * Один тап включает или выключает VPN — без открытия приложения.
 * Если разрешение VPN ещё не выдано, плитка открывает приложение:
 * согласие можно получить только диалогом системы.
 */
class VpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        when (VpnRuntime.state.value.phase) {
            VpnPhase.RUNNING, VpnPhase.STARTING -> {
                VpnController.stop(this)
                render()
            }
            else -> startVpn()
        }
    }

    private fun startVpn() {
        if (VpnService.prepare(this) != null) {
            // Нужно согласие пользователя — показываем приложение.
            openAppForConsent()
            return
        }
        VpnController.start(this)
        render()
    }

    // На Android 14+ используем PendingIntent-вариант, на старых — Intent;
    // lint ругается на deprecated-перегрузку, поэтому подавляем точечно.
    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
    private fun openAppForConsent() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+: запуск Activity из плитки требует явного разрешения.
            startActivityAndCollapse(
                android.app.PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
        // Плитку обновим при следующем открытии шторки.
        render()
    }

    private fun render() {
        val tile: Tile = qsTile ?: return
        val phase = VpnRuntime.state.value.phase
        val running = phase == VpnPhase.RUNNING || phase == VpnPhase.STARTING

        tile.state = when {
            running -> Tile.STATE_ACTIVE
            phase == VpnPhase.ERROR -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = getString(R.string.tile_vpn_label)
        tile.contentDescription = getString(
            if (running) R.string.tile_vpn_state_on else R.string.tile_vpn_state_off
        )
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_shield)
        tile.updateTile()
    }

    companion object {
        /**
         * Просит систему перерисовать плитку, не дожидаясь открытия шторки.
         * Нужно, когда состояние меняют из приложения или уведомления.
         */
        fun refresh(context: android.content.Context) {
            try {
                TileService.requestListeningState(
                    context,
                    android.content.ComponentName(context, VpnTileService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }
}
