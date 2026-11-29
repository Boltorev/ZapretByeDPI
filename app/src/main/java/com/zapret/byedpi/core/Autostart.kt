package com.zapret.byedpi.core

/**
 * Автозапуск после перезагрузки.
 *
 * По умолчанию выключен: пользователь сам решает, что поднимать при старте
 * системы — VPN, Telegram-прокси или и то и другое. Настройка живёт в
 * «Настройках» и срабатывает в [com.zapret.byedpi.service.BootReceiver].
 */
object Autostart {
    private const val KEY_VPN = "autostart_vpn"
    private const val KEY_PROXY = "autostart_proxy"

    fun vpnEnabled(): Boolean = Prefs.getBool(KEY_VPN, false)

    fun proxyEnabled(): Boolean = Prefs.getBool(KEY_PROXY, false)

    fun setVpn(enabled: Boolean) = Prefs.putBool(KEY_VPN, enabled)

    fun setProxy(enabled: Boolean) = Prefs.putBool(KEY_PROXY, enabled)

    fun anyEnabled(): Boolean = vpnEnabled() || proxyEnabled()
}
