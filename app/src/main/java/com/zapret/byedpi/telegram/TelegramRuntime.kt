package com.zapret.byedpi.telegram

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TelegramPhase {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

data class TelegramState(
    val phase: TelegramPhase = TelegramPhase.STOPPED,
    val port: Int = TelegramPrefs.DEFAULT_PORT,
    /** Полный секрет с префиксом dd/ee, пригодный для tg://proxy. */
    val secret: String? = null,
    val error: String? = null,
    /**
     * Через что сейчас ходит прокси: `Cloudflare TLS 443`, `Cloudflare HTTP 80`
     * или `напрямую`. Видно в UI и в отчёте: по этому полю сразу понятно,
     * какой канал проверял тестировщик.
     */
    val channel: String? = null,
    /** true — TLS 443, false — HTTP 80, null — прокси остановлен. */
    val secure: Boolean? = null,
    /** Идёт ли сейчас автоматический подбор канала под эту сеть. */
    val probing: Boolean = false,
    /**
     * Последнее событие прокси (смена канала, перезапуск, подсказка).
     *
     * Показывается в уведомлении прокси и на его экране. Раньше такие
     * события уходили отдельным уведомлением в общий канал проблем VPN,
     * и в шторке выглядели как сообщения обхода. Теперь они живут внутри
     * уведомления самого прокси.
     */
    val lastEvent: String? = null
)

object TelegramRuntime {
    private val _state = MutableStateFlow(TelegramState(port = TelegramPrefs.DEFAULT_PORT))
    val state: StateFlow<TelegramState> = _state.asStateFlow()

    fun update(transform: (TelegramState) -> TelegramState) {
        _state.update(transform)
    }
}
