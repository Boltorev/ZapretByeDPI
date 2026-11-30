package com.zapret.byedpi.core

import android.content.Context
import com.zapret.byedpi.telegram.TelegramPhase
import com.zapret.byedpi.telegram.TelegramPrefs
import com.zapret.byedpi.telegram.TelegramRuntime
import com.zapret.byedpi.util.PowerHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * «Проверить обход» — одна кнопка вместо десяти вопросов.
 *
 * Проверяем по порядку: есть ли сеть и DNS, поднят ли VPN, слушает ли порт
 * Telegram-прокси, открываются ли YouTube, Discord и Telegram, не душит ли
 * систему оптимизация батареи. В конце — короткий вердикт, что именно
 * сломано, чтобы это можно было пересказать или приложить в issue.
 */
object CheckupRunner {

    data class Line(val text: String, val ok: Boolean)

    data class Result(
        val lines: List<Line>,
        val verdict: String,
        val healthy: Boolean
    )

    private data class Target(val title: String, val url: String)

    private val targets = listOf(
        Target("YouTube", "https://www.youtube.com/generate_204"),
        Target("Discord", "https://discord.com/"),
        Target("Telegram", "https://web.telegram.org/")
    )

    suspend fun run(context: Context): Result = withContext(Dispatchers.IO) {
        val lines = mutableListOf<Line>()
        var healthy = true

        coroutineContext.ensureActive()
        // 1. Сеть и DNS.
        val net = NetworkDiagnostics.check(context)
        val netOk = net.network != "none"
        lines += Line(
            if (netOk) "Сеть: ${net.network}, DNS ${net.dns}" else "Сети нет",
            netOk
        )
        if (!netOk) {
            return@withContext Result(lines, "Нет подключения к интернету — проверьте Wi-Fi или мобильные данные.", false)
        }

        coroutineContext.ensureActive()
        // 1.5. Сторонний VPN. Блокировщик рекламы (AdGuard и подобные) держит
        // свой локальный VpnService и ломает обход/прокси — без этой строки
        // выглядит так, будто «всё включено, но ничего не работает».
        val conflict = VpnConflict.check(context)
        if (conflict.detected) {
            val culprit = VpnConflict.culprit(conflict)
            lines += Line(
                if (culprit != null) {
                    "Сторонний VPN: $culprit — может мешать обходу"
                } else {
                    "Включён сторонний VPN — может мешать обходу"
                },
                false
            )
        }

        coroutineContext.ensureActive()
        // 2. VPN.
        val vpn = VpnRuntime.state.value
        val vpnRunning = vpn.phase == VpnPhase.RUNNING
        lines += Line(
            if (vpnRunning) {
                "Обход включён: пресет ${vpn.presetName}" +
                    (vpn.engineLabel?.let { ", $it" } ?: "")
            } else {
                "Обход выключен (${vpn.phase.name.lowercase()})"
            },
            vpnRunning
        )
        if (!vpnRunning) healthy = false

        coroutineContext.ensureActive()
        // 3. Telegram-прокси, если он включён.
        val tg = TelegramRuntime.state.value
        if (tg.phase == TelegramPhase.RUNNING) {
            val port = TelegramPrefs.port()
            val listening = portOpen(port)
            lines += Line(
                if (listening) "Telegram-прокси слушает порт $port (${tg.channel ?: "канал ?"})"
                else "Telegram-прокси не слушает порт $port",
                listening
            )
            if (!listening) healthy = false
        }

        coroutineContext.ensureActive()
        // 4. Реальные запросы. Идём с таймаутом 6 секунд на цель.
        for (target in targets) {
            coroutineContext.ensureActive()
            val started = System.currentTimeMillis()
            val code = httpCode(target.url)
            val spent = System.currentTimeMillis() - started
            val ok = code in 200..499
            if (!ok) healthy = false
            lines += Line(
                if (ok) "${target.title}: ответ $code за $spent мс"
                else "${target.title}: не открылся (${if (code < 0) "таймаут/ошибка" else "код $code"})",
                ok
            )
        }

        coroutineContext.ensureActive()
        // 5. Батарея.
        val battery = PowerHelper.isIgnoringBatteryOptimizations(context)
        lines += Line(
            if (battery) "Оптимизация батареи: отключена для приложения"
            else "Оптимизация батареи включена — фон может «засыпать»",
            battery
        )

        // 6. Автозапуск.
        val auto = Autostart.anyEnabled()
        lines += Line(
            if (auto) {
                "Автозапуск: " + buildList {
                    if (Autostart.vpnEnabled()) add("VPN")
                    if (Autostart.proxyEnabled()) add("прокси")
                }.joinToString(" + ")
            } else {
                "Автозапуск выключен — после перезагрузки обход не включится сам"
            },
            auto
        )

        val verdict = when {
            conflict.detected -> buildString {
                append("Похоже, мешает сторонний VPN")
                VpnConflict.culprit(conflict)?.let { append(" ($it)") }
                append(". Пока он включён, обход и Telegram-прокси могут не работать — ")
                append("отключите его и проверьте снова.")
            }
            healthy -> "Всё работает: обход включён, сайты открываются."
            !vpnRunning && battery.not() ->
                "Обход выключен, и системе разрешено душить фон. Включите обход и отключите оптимизацию батареи."
            !vpnRunning -> "Обход выключен — включите его на главном экране."
            else -> "Обход включён, но не все сайты открываются. Попробуйте другой пресет или канал."
        }

        Result(lines, verdict, healthy)
    }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1500) }
        true
    } catch (t: Throwable) {
        false
    }

    private fun httpCode(url: String): Int = try {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 6_000
            instanceFollowRedirects = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", "ZapretByeDPI-checkup")
        }
        try {
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        -1
    }
}
