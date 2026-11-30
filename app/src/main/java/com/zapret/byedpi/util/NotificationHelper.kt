package com.zapret.byedpi.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zapret.byedpi.MainActivity
import com.zapret.byedpi.R
import com.zapret.byedpi.core.AppLog
import com.zapret.byedpi.core.VpnPhase
import com.zapret.byedpi.core.VpnRuntime
import com.zapret.byedpi.core.VpnState
import com.zapret.byedpi.service.ZapretVpnService
import com.zapret.byedpi.telegram.TelegramPhase
import com.zapret.byedpi.telegram.TelegramProxyService
import com.zapret.byedpi.telegram.TelegramRuntime
import com.zapret.byedpi.telegram.TelegramState
import com.zapret.byedpi.ui.LogActivity
import com.zapret.byedpi.ui.TelegramActivity
import java.util.concurrent.ConcurrentHashMap

/**
 * Уведомления приложения: два независимых «набора» — обход (VPN) и
 * Telegram-прокси.
 *
 * Раньше у обеих служб был один общий канал проблем `vpn_problems` и один
 * идентификатор 1002. Из-за этого сообщение прокси («канал переключён»,
 * «порт не слушается») вставало в шторке рядом с уведомлением обхода и
 * выглядело как его часть. Теперь у каждого набора свой канал, свой
 * notification id, своя группа и свой заголовок:
 *
 *   VPN   — `vpn_status`   + группа `...VPN_STATUS`   (проблемы: `vpn_problems`)
 *   прокси — `tg_ws_proxy`  + группа `...TG_PROXY_STATUS` (проблемы: `tg_problems`)
 *
 * Внутри группы «главное» постоянное уведомление службы — summary, а
 * сообщения о проблемах встают вложенными в него. Поэтому всё, что
 * относится к прокси, видно под его уведомлением, а не под уведомлением VPN.
 *
 * Пока служба активна, её уведомления (и основные, и о проблемах) помечаются
 * `setOngoing(true)` и получают delete-intent: если пользователь всё-таки
 * смахнул шторку (Android 13+ разрешает это для foreground-служб), уведомление
 * тут же возвращается. После выключения публикуется финальное уведомление
 * без `ongoing` — его уже можно спокойно смахнуть.
 */
object NotificationHelper {
    private const val TAG = "Notifications"

    // --- Каналы -----------------------------------------------------------
    // Имена старых каналов не меняем: у пользователя могли быть настроены
    // звук/важность, а смена id сбросила бы эти настройки.
    const val CHANNEL_ID = "vpn_status"
    const val PROBLEM_CHANNEL_ID = "vpn_problems"
    const val PROXY_CHANNEL_ID = "tg_ws_proxy"
    const val PROXY_PROBLEM_CHANNEL_ID = "tg_problems"

    // --- Идентификаторы уведомлений --------------------------------------
    const val NOTIFICATION_ID = 1001
    const val PROBLEM_NOTIFICATION_ID = 1002
    const val PROXY_NOTIFICATION_ID = 42
    const val PROXY_PROBLEM_NOTIFICATION_ID = 43

    // --- Группы -----------------------------------------------------------
    const val GROUP_VPN = "com.zapret.byedpi.group.VPN_STATUS"
    const val GROUP_PROXY = "com.zapret.byedpi.group.TG_PROXY_STATUS"

    // --- Служебные extras для delete-intent -------------------------------
    const val ACTION_NOTIFICATION_DISMISSED =
        "com.zapret.byedpi.action.NOTIFICATION_DISMISSED"
    const val EXTRA_TARGET = "target"
    const val EXTRA_KIND = "kind"

    /** К какому набору относится уведомление. */
    enum class Target(
        val id: Int,
        val problemId: Int,
        val channel: String,
        val problemChannel: String,
        val group: String
    ) {
        VPN(
            NOTIFICATION_ID,
            PROBLEM_NOTIFICATION_ID,
            CHANNEL_ID,
            PROBLEM_CHANNEL_ID,
            GROUP_VPN
        ),
        PROXY(
            PROXY_NOTIFICATION_ID,
            PROXY_PROBLEM_NOTIFICATION_ID,
            PROXY_CHANNEL_ID,
            PROXY_PROBLEM_CHANNEL_ID,
            GROUP_PROXY
        )
    }

    /** Основное уведомление службы или разовое сообщение о проблеме. */
    enum class Kind { MAIN, PROBLEM }

    /** Последний текст проблемы по каждому набору: нужен для возврата шторки. */
    private val problemMessages = ConcurrentHashMap<Target, String>()

    /**
     * Каналы нужно создать до первого startForeground().
     * Повторный вызов безопасен: если канал уже есть, ничего не делаем.
     */
    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        createServiceChannel(
            manager,
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            context.getString(R.string.notification_channel_description)
        )
        createServiceChannel(
            manager,
            PROXY_CHANNEL_ID,
            context.getString(R.string.telegram_channel_name),
            context.getString(R.string.telegram_channel_description)
        )
        createProblemChannel(
            manager,
            PROBLEM_CHANNEL_ID,
            context.getString(R.string.problem_channel_name),
            context.getString(R.string.problem_channel_description)
        )
        createProblemChannel(
            manager,
            PROXY_PROBLEM_CHANNEL_ID,
            context.getString(R.string.proxy_problem_channel_name),
            context.getString(R.string.proxy_problem_channel_description)
        )
    }

    private fun createServiceChannel(
        manager: NotificationManager,
        id: String,
        name: String,
        description: String
    ) {
        if (manager.getNotificationChannel(id) != null) return
        // minSdk = 26, поэтому NotificationChannel доступен всегда.
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW).apply {
            this.description = description
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun createProblemChannel(
        manager: NotificationManager,
        id: String,
        name: String,
        description: String
    ) {
        if (manager.getNotificationChannel(id) != null) return
        // DEFAULT, а не LOW: о проблеме нужно узнать сразу.
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            this.description = description
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    // -----------------------------------------------------------------------
    // Сборка уведомлений
    // -----------------------------------------------------------------------

    /** Уведомление обхода. [swipeable] = true — финальное «выключено». */
    fun build(context: Context, state: VpnState, swipeable: Boolean = false): Notification =
        buildVpn(context, state, swipeable)

    fun buildVpn(context: Context, state: VpnState, swipeable: Boolean = false): Notification {
        // Тап по уведомлению открывает главный экран.
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // «Остановить» отправляет службе ACTION_STOP.
        val stopPendingIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, ZapretVpnService::class.java).apply {
                action = ZapretVpnService.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // «Перезапустить» — служба сама погасит туннель и поднимет заново.
        val restartPendingIntent = PendingIntent.getService(
            context,
            2,
            Intent(context, ZapretVpnService::class.java).apply {
                action = ZapretVpnService.ACTION_RESTART
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // «Журнал» — сразу на экран логов, чтобы не искать его в приложении.
        val logsPendingIntent = PendingIntent.getActivity(
            context,
            3,
            Intent(context, LogActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = when (state.phase) {
            VpnPhase.ERROR -> context.getString(
                R.string.notification_text_error,
                state.errorMessage ?: context.getString(R.string.state_value_error)
            )
            VpnPhase.RUNNING -> buildString {
                append(context.getString(R.string.notification_text_running, state.presetName))
                val event = state.lastEvent
                if (!event.isNullOrBlank()) {
                    append('\n').append(event)
                }
            }
            VpnPhase.STOPPING -> context.getString(R.string.notification_text_stopping)
            VpnPhase.STOPPED -> buildString {
                append(context.getString(R.string.notification_text_stopped))
                // Причину остановки (например, включился чужой VPN) оставляем
                // в финальном уведомлении, чтобы её было видно и после выхода.
                val event = state.lastEvent
                if (!event.isNullOrBlank()) {
                    append('\n').append(event)
                }
            }
            else -> context.getString(R.string.notification_text_starting)
        }

        val running = state.phase == VpnPhase.RUNNING ||
            state.phase == VpnPhase.STARTING ||
            state.phase == VpnPhase.STOPPING

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setColor(
                ContextCompat.getColor(
                    context,
                    if (state.phase == VpnPhase.ERROR) R.color.state_off else R.color.brand_green
                )
            )
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(GROUP_VPN)
            .setGroupSummary(true)

        if (swipeable) {
            // Служба выключена: даём спокойно убрать уведомление из шторки.
            builder.setOngoing(false).setAutoCancel(true)
        } else {
            builder.setOngoing(true)
                .setDeleteIntent(dismissalIntent(context, Target.VPN, Kind.MAIN))
            // Кнопки управления нужны только пока служба жива.
            builder.addAction(
                R.drawable.ic_stat_stop,
                context.getString(R.string.notification_action_stop),
                stopPendingIntent
            )
            builder.addAction(
                0,
                context.getString(R.string.notification_action_restart),
                restartPendingIntent
            )
            builder.addAction(
                0,
                context.getString(R.string.notification_action_logs),
                logsPendingIntent
            )
            if (!running) {
                // Уже не работает (например, ошибка), но уведомление ещё висит —
                // пусть его можно будет убрать.
                builder.setOngoing(false)
            }
        }

        return builder.build()
    }

    /** Уведомление Telegram WS-прокси. [swipeable] = true — финальное «остановлен». */
    fun buildProxy(
        context: Context,
        state: TelegramState,
        swipeable: Boolean = false
    ): Notification {
        // Тап открывает экран Telegram, а не главный: это его уведомление.
        val openPending = PendingIntent.getActivity(
            context,
            10,
            Intent(context, TelegramActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            context,
            11,
            Intent(context, TelegramProxyService::class.java).apply {
                action = TelegramProxyService.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // «Сменить канал»: переключаем TLS 443 ↔ HTTP 80 для этой сети.
        val currentSecure = state.secure ?: true
        val flipPending = PendingIntent.getService(
            context,
            12,
            Intent(context, TelegramProxyService::class.java).apply {
                action = TelegramProxyService.ACTION_SET_CHANNEL
                putExtra(TelegramProxyService.EXTRA_SECURE, !currentSecure)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val logsPending = PendingIntent.getActivity(
            context,
            13,
            Intent(context, LogActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = when (state.phase) {
            TelegramPhase.RUNNING -> buildString {
                append(
                    context.getString(
                        R.string.telegram_running_channel,
                        state.port,
                        state.channel ?: context.getString(R.string.telegram_channel_none)
                    )
                )
                val event = state.lastEvent
                if (!event.isNullOrBlank()) {
                    append('\n').append(event)
                }
            }
            TelegramPhase.STARTING -> context.getString(R.string.telegram_starting)
            TelegramPhase.ERROR -> context.getString(
                R.string.telegram_error,
                state.error ?: context.getString(R.string.state_value_error)
            )
            TelegramPhase.STOPPED -> context.getString(R.string.telegram_status_off)
        }

        val active = state.phase == TelegramPhase.RUNNING ||
            state.phase == TelegramPhase.STARTING

        val builder = NotificationCompat.Builder(context, PROXY_CHANNEL_ID)
            .setContentTitle(context.getString(R.string.telegram_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_nav_logs)
            .setColor(
                ContextCompat.getColor(
                    context,
                    if (state.phase == TelegramPhase.ERROR) R.color.state_off else R.color.brand_green
                )
            )
            .setContentIntent(openPending)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setGroup(GROUP_PROXY)
            .setGroupSummary(true)

        if (swipeable) {
            builder.setOngoing(false).setAutoCancel(true)
        } else {
            builder.setOngoing(active)
                .addAction(
                    0,
                    context.getString(R.string.notification_action_stop),
                    stopPending
                )
                .addAction(
                    0,
                    context.getString(R.string.notification_action_channel),
                    flipPending
                )
                .addAction(
                    0,
                    context.getString(R.string.notification_action_logs),
                    logsPending
                )
            if (active) {
                builder.setDeleteIntent(dismissalIntent(context, Target.PROXY, Kind.MAIN))
            }
        }

        return builder.build()
    }

    /**
     * Разовое уведомление о проблеме. Канал, группа, заголовок и экран-получатель
     * зависят от [target], поэтому сообщение прокси никогда не выглядит как
     * сообщение обхода (и наоборот).
     */
    fun notifyProblem(context: Context, target: Target, message: String) {
        problemMessages[target] = message
        postProblem(context, target, message)
    }

    private fun postProblem(context: Context, target: Target, message: String) {
        val manager = NotificationManagerCompat.from(context)
        val active = isActive(target)
        val title = when (target) {
            Target.VPN -> context.getString(R.string.problem_title)
            Target.PROXY -> context.getString(R.string.proxy_problem_title)
        }
        val openPending = PendingIntent.getActivity(
            context,
            if (target == Target.VPN) 4 else 14,
            Intent(
                context,
                if (target == Target.VPN) MainActivity::class.java else TelegramActivity::class.java
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, target.problemChannel)
            .setSmallIcon(
                if (target == Target.VPN) R.drawable.ic_stat_shield else R.drawable.ic_nav_logs
            )
            .setColor(ContextCompat.getColor(context, R.color.state_off))
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openPending)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setGroup(target.group)

        if (active) {
            // Пока служба работает, проблему не даём смахнуть: она часть
            // уведомления этой службы.
            builder.setOngoing(true)
                .setDeleteIntent(dismissalIntent(context, target, Kind.PROBLEM))
        } else {
            builder.setOngoing(false).setAutoCancel(true)
        }

        try {
            manager.notify(target.problemId, builder.build())
        } catch (_: SecurityException) {
            // Уведомления запрещены — ничего не поделать.
        }
    }

    /** Убирает сообщение о проблеме (при выключении службы). */
    fun clearProblem(context: Context, target: Target) {
        problemMessages.remove(target)
        cancelProblemNotification(context, target)
    }

    private fun cancelProblemNotification(context: Context, target: Target) {
        try {
            NotificationManagerCompat.from(context).cancel(target.problemId)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Финальное уведомление после выключения службы. Публикуется уже после
     * `stopForeground(STOP_FOREGROUND_REMOVE)` и с тем же id, поэтому заменяет
     * постоянное. Оно без `ongoing` — пользователь может его смахнуть.
     *
     * Если перед выключением было сообщение о проблеме, оно переопубликуется
     * как обычное (свайпаемое) и останется в группе, чтобы причина не пропала.
     */
    fun notifyStopped(context: Context, target: Target) {
        val pending = problemMessages.remove(target)
        if (pending != null) {
            postProblem(context, target, pending)
        } else {
            cancelProblemNotification(context, target)
        }
        val notification = when (target) {
            Target.VPN -> buildVpn(context, VpnRuntime.state.value, swipeable = true)
            Target.PROXY -> buildProxy(context, TelegramRuntime.state.value, swipeable = true)
        }
        try {
            NotificationManagerCompat.from(context).notify(target.id, notification)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Обработка delete-intent: пользователь смахнул уведомление.
     *
     * Если служба ещё работает — возвращаем шторку на место. Если выключена —
     * ничего не делаем, уведомление и должно уйти.
     */
    fun onDismissed(context: Context, targetName: String?, kindName: String?) {
        val target = Target.values().firstOrNull { it.name == targetName } ?: return
        val kind = Kind.values().firstOrNull { it.name == kindName } ?: return
        if (!isActive(target)) {
            AppLog.i(TAG, "Уведомление ${target.name}/${kind.name} убрано после выключения")
            return
        }
        AppLog.w(
            TAG,
            "Уведомление ${target.name}/${kind.name} смахнули при работающей службе — возвращаю"
        )
        when (kind) {
            Kind.MAIN -> repostMain(context, target)
            Kind.PROBLEM -> problemMessages[target]?.let { notifyProblem(context, target, it) }
        }
    }

    private fun repostMain(context: Context, target: Target) {
        val notification = when (target) {
            Target.VPN -> buildVpn(context, VpnRuntime.state.value)
            Target.PROXY -> buildProxy(context, TelegramRuntime.state.value)
        }
        try {
            NotificationManagerCompat.from(context).notify(target.id, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun dismissalIntent(context: Context, target: Target, kind: Kind): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_NOTIFICATION_DISMISSED
            putExtra(EXTRA_TARGET, target.name)
            putExtra(EXTRA_KIND, kind.name)
        }
        val requestCode = target.ordinal * 10 + kind.ordinal
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Работает ли сейчас служба этого набора. */
    fun isActive(target: Target): Boolean = when (target) {
        Target.VPN -> when (VpnRuntime.state.value.phase) {
            VpnPhase.RUNNING, VpnPhase.STARTING, VpnPhase.STOPPING -> true
            else -> false
        }

        Target.PROXY -> when (TelegramRuntime.state.value.phase) {
            TelegramPhase.RUNNING, TelegramPhase.STARTING -> true
            else -> false
        }
    }
}
