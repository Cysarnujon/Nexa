package com.nexus.nexa

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference

/**
 * Ouvinte de notificações opcional do Nexa (fase seguinte).
 *
 * Serve para "lê as notificações", "limpa as notificações" e "abre a
 * última notificação". Privacidade: o conteúdo é lido na hora, falado em
 * voz e mostrado na tela do Nexa — NADA é gravado em disco, nada sai do
 * aparelho, e [onNotificationPosted] não guarda histórico.
 */
class NexaNotificationService : NotificationListenerService() {

    /** Resumo de uma notificação ativa, pronto para falar. */
    data class Summary(
        val appName: String,
        val title: String,
        val text: String,
        val postTime: Long
    )

    companion object {
        // Canal Activity -> serviço: referência fraca, sem vazar contexto.
        @Volatile
        private var instanceRef: WeakReference<NexaNotificationService>? = null

        /** Instância viva do serviço, ou null se acesso não concedido. */
        fun instance(): NexaNotificationService? = instanceRef?.get()

        fun isRunning(): Boolean = instance() != null

        /**
         * O Fernando concedeu acesso a notificações ao Nexa?
         * (Lê a configuração do sistema; independe de o serviço já ter
         * conectado neste processo.)
         */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val mine = ComponentName(context, NexaNotificationService::class.java)
            return enabled.split(':').any { entry ->
                val component = ComponentName.unflattenFromString(entry)
                component != null &&
                    component.packageName == mine.packageName &&
                    component.className == mine.className
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
    }

    override fun onListenerDisconnected() {
        if (instanceRef?.get() === this) instanceRef = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) instanceRef = null
        super.onDestroy()
    }

    /** Não guardamos nada: só respondemos quando o Fernando pede. */
    override fun onNotificationPosted(sbn: StatusBarNotification?) = Unit

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit

    // ------------------------------------------------------------- leitura

    /**
     * Notificações ativas mais recentes primeiro, no máximo [limit].
     * Ignora o resumo de grupo (evita ler a mesma conversa duas vezes) e
     * notificações do próprio Nexa.
     */
    fun summaries(limit: Int = 5): List<Summary> {
        val active = activeNotificationsOrEmpty()
        return active
            .filter { it.packageName != packageName }
            .filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
            .sortedByDescending { it.postTime }
            .take(limit)
            .map { sbn ->
                val extras = sbn.notification.extras
                val title = extras?.getCharSequence(Notification.EXTRA_TITLE)
                    ?.toString()?.trim().orEmpty()
                val text = sequenceOf(
                    extras?.getCharSequence(Notification.EXTRA_BIG_TEXT),
                    extras?.getCharSequence(Notification.EXTRA_TEXT),
                    extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)
                ).firstNotNullOfOrNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                    .orEmpty()
                Summary(
                    appName = appLabel(sbn.packageName),
                    title = title,
                    text = text,
                    postTime = sbn.postTime
                )
            }
    }

    /** Quantidade de notificações ativas (sem as do próprio Nexa). */
    fun count(): Int = activeNotificationsOrEmpty()
        .count {
            it.packageName != packageName &&
                (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
        }

    // -------------------------------------------------------------- ações

    /**
     * Descarta as notificações dispensáveis. Retorna quantas havia antes.
     * Notificações fixas/em andamento (ex.: música tocando) o Android não
     * deixa descartar — elas ficam, e quem chama avisa isso.
     */
    fun clearAll(): Int {
        val before = count()
        try {
            cancelAllNotifications()
        } catch (_: Exception) {
            // Sem acesso conectado o sistema recusa; quem chama trata.
        }
        return before
    }

    /**
     * Abre a notificação mais recente que tem ação de toque.
     * Retorna o nome do app aberto, ou null se nenhuma abriu.
     */
    fun openLatest(): String? {
        val candidates = activeNotificationsOrEmpty()
            .filter { it.packageName != packageName }
            .filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
            .sortedByDescending { it.postTime }
        for (sbn in candidates) {
            val intent = sbn.notification.contentIntent ?: continue
            try {
                intent.send()
                return appLabel(sbn.packageName)
            } catch (_: Exception) {
                // Notificação expirada/cancelada: tenta a próxima.
            }
        }
        return null
    }

    // -------------------------------------------------------------- apoio

    private fun activeNotificationsOrEmpty(): List<StatusBarNotification> =
        try {
            activeNotifications?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }

    private fun appLabel(packageName: String): String =
        try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
}
