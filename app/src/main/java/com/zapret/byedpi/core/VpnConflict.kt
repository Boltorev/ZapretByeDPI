package com.zapret.byedpi.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import java.net.Inet4Address

/**
 * Поиск «чужого» VPN.
 *
 * Зачем: обход и Telegram-прокси ломаются не только от блокировок, но и от
 * сторонних VPN-приложений. Типичный случай с устройства пользователя —
 * включённый блокировщик рекламы (AdGuard и подобные): он поднимает свой
 * локальный VpnService, забирает весь трафик и/или отзывает туннель обхода.
 * Внешне это выглядит как «приложение не работает», хотя виноват чужой VPN.
 *
 * Что умеем определять без особых разрешений:
 *  - активные VPN-сети, которые не наши. Свою узнаём по адресу туннеля
 *    [VpnConfig.ADDRESS_V4]: он есть только у нашего TUN;
 *  - Always-on VPN другого приложения (Settings.Secure `always_on_vpn_app`) —
 *    его часто включают для блокировщика рекламы, и тогда он блокирует
 *    запуск нашего туннеля;
 *  - список установленных приложений с VpnService — чтобы подсказать имя
 *    вероятного виновника, когда он единственный.
 */
object VpnConflict {

    /**
     * Результат проверки.
     *
     * @param foreignVpnActive есть VPN-сеть, которая не наша;
     * @param ownTunnelPresent наша TUN-сеть сейчас существует;
     * @param alwaysOnApp пакет Always-on VPN, если он включён и это не мы;
     * @param suspects названия установленных VPN-приложений (кроме нас);
     * @param names имена, которые можно показать пользователю.
     */
    data class Report(
        val foreignVpnActive: Boolean = false,
        val ownTunnelPresent: Boolean = false,
        val alwaysOnApp: String? = null,
        val suspects: List<String> = emptyList(),
        val names: List<String> = emptyList()
    ) {
        /** Есть ли причина предупреждать пользователя. */
        val detected: Boolean get() = foreignVpnActive || alwaysOnApp != null
    }

    fun check(context: Context): Report {
        var foreign = false
        var ours = false

        // Если наша служба считает, что туннель поднят, но система не отдала
        // адреса этой VPN-сети (бывает на отдельных прошивках), не объявляем
        // её чужой: иначе пользователь увидит ложную плашку при рабочем VPN.
        val ourPhase = VpnRuntime.state.value.phase
        val ourVpnShouldRun = ourPhase == VpnPhase.RUNNING || ourPhase == VpnPhase.STARTING

        try {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            if (manager != null) {
                val vpnNetworks = mutableListOf<Network>()
                @Suppress("DEPRECATION")
                for (network in manager.allNetworks) {
                    val caps = manager.getNetworkCapabilities(network) ?: continue
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    vpnNetworks += network
                }

                // Сначала ищем нашу сеть по адресу туннеля. Если не нашли,
                // но служба уверена, что VPN работает, считаем нашей первую
                // VPN-сеть: на такой прошивке чужих сетей всё равно быть не
                // должно, а ложное предупреждение хуже пропущенного.
                var ownIndex = vpnNetworks.indexOfFirst { isOurTunnel(manager, it) }
                if (ownIndex < 0 && ourVpnShouldRun && vpnNetworks.isNotEmpty()) {
                    ownIndex = 0
                }
                ours = ownIndex >= 0
                foreign = vpnNetworks.indices.any { it != ownIndex }
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "Не удалось перечислить VPN-сети: ${t.message}")
        }

        val alwaysOn = alwaysOnVpnPackage(context)
        val suspects = installedVpnApps(context)

        val names = buildList {
            if (alwaysOn != null) {
                add(label(context, alwaysOn))
            } else if (foreign && suspects.size == 1) {
                // Один сторонний VPN-клиент — почти наверняка он и включён.
                add(suspects[0])
            }
        }

        return Report(
            foreignVpnActive = foreign,
            ownTunnelPresent = ours,
            alwaysOnApp = alwaysOn,
            suspects = suspects,
            names = names
        )
    }

    /**
     * Текст предупреждения для UI и уведомлений. Если имя виновника известно —
     * называем его, иначе пишем нейтрально: пугать пользователя догадками,
     * которые могут быть неверными, не нужно.
     */
    fun describe(context: Context, report: Report): String {
        val names = report.names.joinToString(", ")
        return when {
            // Чужой VPN реально работает прямо сейчас.
            report.foreignVpnActive && names.isNotBlank() ->
                context.getString(com.zapret.byedpi.R.string.vpn_conflict_hint, names)

            report.foreignVpnActive ->
                context.getString(com.zapret.byedpi.R.string.vpn_conflict_hint_generic)

            // Активного чужого VPN нет, но за ним закреплён Always-on VPN:
            // при следующем запуске он заберёт туннель.
            names.isNotBlank() ->
                context.getString(com.zapret.byedpi.R.string.vpn_conflict_always_on, names)

            else ->
                context.getString(com.zapret.byedpi.R.string.vpn_conflict_always_on_generic)
        }
    }

    /** Короткий «виновник» для журнала: имя, список подозреваемых или null. */
    fun culprit(report: Report): String? = when {
        report.names.isNotEmpty() -> report.names.joinToString(", ")
        report.suspects.isNotEmpty() -> report.suspects.joinToString(", ")
        else -> null
    }

    /**
     * Текст на случай, когда система отозвала наш VPN — обычно потому, что
     * включился другой VPN. Формулировка зависит от того, знаем ли мы имя.
     */
    fun revokedText(context: Context, report: Report): String {
        val names = report.names.joinToString(", ")
        return if (names.isNotBlank()) {
            context.getString(com.zapret.byedpi.R.string.vpn_conflict_revoked, names)
        } else {
            context.getString(com.zapret.byedpi.R.string.vpn_conflict_revoked_generic)
        }
    }

    /** Текст для случая «туннель не поднимается из-за чужого VPN». */
    fun blockedText(context: Context, report: Report): String {
        val names = report.names.joinToString(", ")
        return if (names.isNotBlank()) {
            context.getString(com.zapret.byedpi.R.string.vpn_conflict_blocked, names)
        } else {
            context.getString(com.zapret.byedpi.R.string.vpn_conflict_blocked_generic)
        }
    }

    /** Наша ли это VPN-сеть: узнаём по адресу, который мы добавили в Builder. */
    private fun isOurTunnel(manager: ConnectivityManager, network: Network): Boolean {
        return try {
            val link = manager.getLinkProperties(network) ?: return false
            link.linkAddresses.any { address ->
                val ip = address.address
                ip is Inet4Address && ip.hostAddress == VpnConfig.ADDRESS_V4
            }
        } catch (t: Throwable) {
            false
        }
    }

    private fun alwaysOnVpnPackage(context: Context): String? = try {
        val value = Settings.Secure.getString(
            context.contentResolver,
            ALWAYS_ON_VPN_APP
        )
        value?.takeIf { it.isNotBlank() && it != context.packageName }
    } catch (t: Throwable) {
        AppLog.w(TAG, "Не удалось прочитать Always-on VPN: ${t.message}")
        null
    }

    /**
     * Приложения, у которых есть служба с фильтром `android.net.VpnService`.
     * Видимость таких пакетов разрешает `<queries>` в манифесте (Android 11+).
     */
    private fun installedVpnApps(context: Context): List<String> {
        val pm = context.packageManager
        val result = mutableListOf<String>()
        try {
            val services = pm.queryIntentServices(Intent(ACTION_VPN_SERVICE), 0)
            for (info in services) {
                val packageName = info.serviceInfo?.packageName ?: continue
                if (packageName == context.packageName) continue
                if (result.size >= MAX_SUSPECTS) break
                val application = try {
                    pm.getApplicationInfo(packageName, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                if (application != null && isBundledSystemApp(application)) continue
                val name = label(context, packageName)
                if (result.none { it.equals(name, ignoreCase = true) }) {
                    result += name
                }
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "Не удалось получить список VPN-приложений: ${t.message}")
        }
        return result
    }

    private fun isBundledSystemApp(info: ApplicationInfo): Boolean {
        val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val updated = info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        return system && !updated
    }

    private fun label(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        val application = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(application).toString()
    } catch (_: Throwable) {
        packageName
    }

    private const val TAG = "VpnConflict"
    private const val ACTION_VPN_SERVICE = "android.net.VpnService"
    private const val ALWAYS_ON_VPN_APP = "always_on_vpn_app"
    private const val MAX_SUSPECTS = 5
}
