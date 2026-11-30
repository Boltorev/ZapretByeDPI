package com.zapret.byedpi.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Delete-intent уведомлений.
 *
 * Android 13+ разрешает смахивать уведомления foreground-служб, а на части
 * прошивок «Очистить всё» убирает и постоянные уведомления. Чтобы шторка
 * службы не исчезала, пока служба работает, уведомление несёт этот
 * delete-intent: получив его, [NotificationHelper] проверяет состояние и,
 * если служба ещё активна, публикует уведомление заново.
 *
 * После выключения службы уведомление помечено как обычное (не ongoing),
 * delete-intent у него нет — смахнуть его можно и нужно.
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NotificationHelper.ACTION_NOTIFICATION_DISMISSED) return
        NotificationHelper.onDismissed(
            context.applicationContext,
            intent.getStringExtra(NotificationHelper.EXTRA_TARGET),
            intent.getStringExtra(NotificationHelper.EXTRA_KIND)
        )
    }
}
