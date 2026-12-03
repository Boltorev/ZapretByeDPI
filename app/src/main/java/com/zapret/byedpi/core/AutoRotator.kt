package com.zapret.byedpi.core

import kotlin.concurrent.thread

/**
 * Канарейка этапа 3.
 *
 * Раз в 10 секунд проверяет ключи через локальный SOCKS5:
 *   x  — api.x.com (API X/Twitter);
 *   xm — pbs.twimg.com (медиа X: картинки и видео-плейлисты);
 *   yt — youtubei.googleapis.com (API YouTube);
 *   dc — discord.com.
 *
 * `xm` появился после логов 0.6.2: `api.x.com` проходит TLS-рукопожатие
 * на любой стратегии (он за Cloudflare), а медиа-хосты на Fastly отдают
 * только серверный полёт и закрываются. Из-за этого ротатор считал X
 * рабочим, хотя картинки и комментарии не грузились. Проверка `xm` идёт
 * с реальным HTTP-запросом (см. ByeDpiProcess.probeHttpsResult).
 *
 * Порог: X перебирается быстрее (2), остальные — 4 отказа в окне 60 с.
 */
/**
 * Одна проверка канарейки: ключ состояния, хост и порог отказов.
 */
/**
 * Одна проверка канарейки: ключ состояния, хост и порог отказов.
 */
private data class AutoRotatorCheck(val key: String, val host: String, val threshold: Int)

class AutoRotator(
    private val check: (String) -> ProbeResult,
    private val onRotate: (String) -> Unit
) {
    companion object {
        const val FAILS_THRESHOLD = 4
        const val WINDOW_MS = 60_000L

        // 10 секунд, чтобы несколько отказов реально укладывались в окно.
        const val INTERVAL_MS = 10_000L

        private val baseChecks = listOf(
            // X перебираем быстрее: там 6 вариантов, и пользователь ждёт.
            AutoRotatorCheck("x", "api.x.com", 2),
            // Медиа X проверяем отдельно: именно оно ломается чаще всего.
            AutoRotatorCheck("xm", "pbs.twimg.com", 2),
            AutoRotatorCheck("yt", "youtubei.googleapis.com", FAILS_THRESHOLD),
            // Медиа YouTube: API может работать, а redirector/googlevideo —
            // нет. Проверяем отдельно и ротируем media-вариант.
            AutoRotatorCheck("ym", "redirector.googlevideo.com", 2),
            // Discord блокируется жёстко: перебираем быстрее (2 отказа).
            AutoRotatorCheck("dc", "discord.com", 2)
        )

        /**
         * nld=2: ключ по последним двум меткам домена, но YouTube/Discord
         * сводим в отдельные ключи, чтобы их ротация не пересекалась.
         * twimg.com — отдельный ключ `xm`: медиа X ротируется независимо
         * от API X.
         */
        fun keyForHost(host: String): String {
            val lower = host.lowercase()
            return when {
                lower.endsWith("youtube.com") ||
                    lower.endsWith("googlevideo.com") ||
                    lower.endsWith("ytimg.com") ||
                    lower.endsWith("ggpht.com") -> "yt"
                lower.endsWith("discord.com") ||
                    lower.endsWith("discordapp.com") ||
                    lower.endsWith("discord.gg") ||
                    lower.endsWith("discord.media") -> "dc"
                lower.endsWith("twimg.com") -> "xm"
                lower.endsWith("x.com") ||
                    lower.endsWith("twitter.com") ||
                    lower.endsWith("t.co") -> "x"
                else -> lower.split('.').takeLast(2).joinToString(".")
            }
        }
    }

    /** Базовые проверки: YouTube, Discord, X и медиа X. */
    private val checks = baseChecks

    @Volatile
    private var running = false
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "auto-rotator", isDaemon = true) {
            AppLog.i("Auto", "канарейка запущена: fails=$FAILS_THRESHOLD, time=${WINDOW_MS / 1000}s")
            while (running) {
                try {
                    Thread.sleep(INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                if (!running) break

                for (item in checks) {
                    if (!running) break
                    val key = item.key
                    val host = item.host
                    val threshold = item.threshold
                    val result = try {
                        check(host)
                    } catch (t: Throwable) {
                        ProbeResult.fail(ProbeFailure.IO, "${t.javaClass.simpleName}: ${t.message}")
                    }

                    if (result.ok) {
                        AutoStateStore.resetFails(key)
                        AppLog.d("Auto", "$key: $host OK")
                    } else if (result.isNetworkProblem) {
                        // Это не ошибка стратегии. Менять split/disorder бессмысленно,
                        // пока не появится DNS/маршрут.
                        AppLog.w(
                            "Auto",
                            "$key: $host ${result.failure} — сеть/DNS, ротация пропущена (${result.detail})"
                        )
                    } else {
                        val state = AutoStateStore.load(key)
                        val now = System.currentTimeMillis()
                        val fails = if (
                            state.lastFailAt == 0L ||
                            now - state.lastFailAt > WINDOW_MS
                        ) {
                            1
                        } else {
                            state.fails + 1
                        }
                        AutoStateStore.save(
                            key,
                            state.copy(fails = fails, lastFailAt = now)
                        )
                        AppLog.w("Auto", "$key: $host FAIL $fails/$threshold")

                        if (fails >= threshold) {
                            AutoStateStore.save(
                                key,
                                state.copy(fails = 0, lastFailAt = now)
                            )
                            AppLog.w("Auto", "$key: порог $threshold — ротация")
                            try {
                                onRotate(key)
                            } catch (t: Throwable) {
                                AppLog.e("Auto", "ротация $key не запустилась: ${t.message}", t)
                            }
                        }
                    }
                }
            }
            AppLog.i("Auto", "канарейка остановлена")
        }
    }

    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
    }
}
