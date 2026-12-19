package com.nexus.nexa

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.KeyEvent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Serviço de Acessibilidade opcional do Nexa (fase seguinte).
 *
 * O que ele faz, e só isso:
 * 1. Segurar volume + ou − por ~550 ms (tela ligada, qualquer app) acorda o
 *    Nexa já ouvindo. Toque curto NÃO é engolido: o evento passa para o
 *    sistema e o volume ajusta normalmente. Se segurar, os eventos de
 *    repetição são engolidos para o volume não ficar subindo/descendo.
 * 2. Executa ações globais pedidas por voz (voltar, home, recentes,
 *    notificações, configurações rápidas, captura de tela, bloquear,
 *    dividir tela) via [performGlobalAction].
 *
 * 3. Toca em botões visíveis do YouTube quando um comando de voz pede
 *    (curtir, legendas, tela cheia...). Para achar o botão ele precisa
 *    ler os rótulos da tela atual (`canRetrieveWindowContent=true`),
 *    mas só procura no YouTube, só no momento do comando, e não grava
 *    nem guarda conteúdo nenhum da tela.
 *
 * Diagnóstico do segurar-volume (aparelho do Fernando: serviços ligados,
 * mas segurar volume não acordava): cada etapa grava horário/resultado nas
 * prefs "nexa" e a MainActivity mostra na seção "Acessibilidade e
 * notificações". Ao detectar o gesto, vibra DUAS vezes imediatamente,
 * antes de tentar abrir qualquer tela — se vibrar e não abrir, o problema
 * é abertura em segundo plano; se nem vibrar, a tecla não está chegando
 * ao serviço. A abertura é em camadas: activity trampolim transparente
 * ([NexaWakeActivity]) e, se o Nexa não vier para a frente em ~1 s,
 * notificação de alta prioridade com full-screen intent (tocável).
 *
 * Limitação honesta: com a tela apagada o Android não entrega teclas de
 * volume a aplicativo comum (nem com acessibilidade), então segurar volume
 * só acorda o Nexa com a tela ligada.
 */
class NexaAccessibilityService : AccessibilityService() {

    companion object {
        /** Tempo segurando volume para acordar o Nexa. */
        const val HOLD_MS = 550L

        // Mesmas prefs da MainActivity.
        const val PREFS_NAME = "nexa"
        const val KEY_DIAG_SERVICE_CONNECTED_AT = "diag_service_connected_at"
        const val KEY_DIAG_LAST_KEY_AT = "diag_last_volume_key_at"
        const val KEY_DIAG_LAST_KEY_NAME = "diag_last_volume_key_name"
        const val KEY_DIAG_LAST_HOLD_AT = "diag_last_hold_at"
        const val KEY_DIAG_LAST_BUTTON_AT = "diag_last_accessibility_button_at"
        const val KEY_DIAG_LAST_WAKE_AT = "diag_last_wake_attempt_at"
        const val KEY_DIAG_LAST_WAKE_RESULT = "diag_last_wake_result"
        const val KEY_MAIN_FOREGROUND = "diag_main_foreground"
        const val KEY_MAIN_RESUMED_AT = "diag_main_resumed_at"
        // Faixa inferior tem marcador PRÓPRIO: ela herda de MainActivity,
        // mas "app inteiro em primeiro plano" NUNCA prova que a faixa
        // abriu (era o bug: falar "Nexa" com o app aberto não abria a
        // faixa e o Fernando ficava no app inteiro).
        const val KEY_STRIP_FOREGROUND = "diag_strip_foreground"
        const val KEY_STRIP_RESUMED_AT = "diag_strip_resumed_at"

        private const val WAKE_CHANNEL_ID = "nexa_acordar_silencioso"
        private const val WAKE_NOTIFICATION_ID = 4201
        private const val VERIFY_FOREGROUND_MS = 1000L

        // Canal Activity -> serviço: referência fraca, sem vazar contexto.
        @Volatile
        private var instanceRef: WeakReference<NexaAccessibilityService>? = null

        /** Instância viva do serviço, ou null se desligado/não conectado. */
        fun instance(): NexaAccessibilityService? = instanceRef?.get()

        fun isRunning(): Boolean = instance() != null

        /**
         * O Fernando ligou o serviço na tela de acessibilidade?
         * (Lê a configuração do sistema; independe de o processo já ter
         * conectado o serviço.)
         */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val mine = ComponentName(context, NexaAccessibilityService::class.java)
            return enabled.split(':').any { entry ->
                val component = ComponentName.unflattenFromString(entry)
                component != null &&
                    component.packageName == mine.packageName &&
                    component.className == mine.className
            }
        }

        /** Grava diagnóstico (commit: precisa sobreviver e ser lido já). */
        fun logDiag(context: Context, key: String, value: Any) {
            try {
                val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                when (value) {
                    is Long -> editor.putLong(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    else -> editor.putString(key, value.toString())
                }
                editor.commit()
            } catch (_: Exception) {
                // Diagnóstico nunca pode derrubar o serviço.
            }
        }

        private fun formatTime(millis: Long): String =
            if (millis <= 0L) "nunca"
            else SimpleDateFormat("HH:mm:ss", Locale("pt", "BR")).format(Date(millis))

        /** Texto do diagnóstico exibido na MainActivity. */
        fun diagnosticText(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val connectedAt = prefs.getLong(KEY_DIAG_SERVICE_CONNECTED_AT, 0L)
            val lastKeyAt = prefs.getLong(KEY_DIAG_LAST_KEY_AT, 0L)
            val lastKeyName = prefs.getString(KEY_DIAG_LAST_KEY_NAME, null)
            val lastHoldAt = prefs.getLong(KEY_DIAG_LAST_HOLD_AT, 0L)
            val lastButtonAt = prefs.getLong(KEY_DIAG_LAST_BUTTON_AT, 0L)
            val lastWakeAt = prefs.getLong(KEY_DIAG_LAST_WAKE_AT, 0L)
            val lastWakeResult = prefs.getString(KEY_DIAG_LAST_WAKE_RESULT, null)
            return buildString {
                append("Diagnóstico do segurar volume:\n")
                append("• Serviço conectado: ")
                append(if (isRunning()) "sim, agora" else "não agora")
                append(" (última conexão: ").append(formatTime(connectedAt)).append(")\n")
                append("• Última tecla de volume vista pelo serviço: ")
                append(formatTime(lastKeyAt))
                if (lastKeyName != null) append(" (").append(lastKeyName).append(")")
                append("\n")
                append("• Último segurar volume detectado: ")
                append(if (lastHoldAt <= 0L) "nunca detectado" else formatTime(lastHoldAt))
                append("\n")
                append("• Último toque no botão flutuante: ")
                append(if (lastButtonAt <= 0L) "nunca" else formatTime(lastButtonAt))
                append("\n")
                append("• Última tentativa de abertura: ").append(formatTime(lastWakeAt))
                if (lastWakeResult != null) append(" — ").append(lastWakeResult)
            }
        }
        fun verifyForegroundOrNotify(context: Context, attemptAt: Long) {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                // Só a FAIXA conta como sucesso — app inteiro aberto
                // não é a faixa ouvindo.
                val resumedAt = prefs.getLong(KEY_STRIP_RESUMED_AT, 0L)
                if (resumedAt >= attemptAt) {
                    logDiag(context, KEY_DIAG_LAST_WAKE_RESULT, "faixa inferior veio para a frente ✅")
                    return
                }
                postWakeNotification(context)
            } catch (e: Exception) {
                logDiag(
                    context, KEY_DIAG_LAST_WAKE_RESULT,
                    "falha ao conferir/postar notificação (${e.javaClass.simpleName}: ${e.message ?: "sem detalhe"})"
                )
            }
        }

        private fun postWakeNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager == null) {
                logDiag(context, KEY_DIAG_LAST_WAKE_RESULT, "sem serviço de notificações no aparelho")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                logDiag(
                    context, KEY_DIAG_LAST_WAKE_RESULT,
                    "abertura barrada e sem permissão de notificação (libere nas configurações do app)"
                )
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    WAKE_CHANNEL_ID,
                    "Acordar o Nexa",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Reserva silenciosa para falar com o Nexa " +
                        "ao segurar o volume"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
            val openIntent = Intent(context, NexaStripActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
                putExtra(MainActivity.EXTRA_LISTEN, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                WAKE_NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, WAKE_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            val notification = builder
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Nexa")
                .setContentText("Toque para falar com o Nexa")
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setDefaults(0)
                .setContentIntent(pendingIntent)
                .setFullScreenIntent(pendingIntent, true)
                .setAutoCancel(true)
                .setTimeoutAfter(30_000L)
                .build()
            try {
                manager.notify(WAKE_NOTIFICATION_ID, notification)
                val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    if (manager.canUseFullScreenIntent()) {
                        "com tela cheia permitida"
                    } else {
                        "sem permissão de tela cheia (aviso tocável)"
                    }
                } else {
                    "com full-screen intent"
                }
                logDiag(
                    context, KEY_DIAG_LAST_WAKE_RESULT,
                    "abertura direta não veio; notificação postada ($fullScreen)"
                )
            } catch (e: SecurityException) {
                logDiag(
                    context, KEY_DIAG_LAST_WAKE_RESULT,
                    "notificação recusada (SecurityException: ${e.message ?: "sem detalhe"})"
                )
            }
        }

        /** Vibração dupla curta: confirma a DETECÇÃO do gesto, na hora. */
        fun vibrateDouble(context: Context) {
            try {
                val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                        ?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (vibrator?.hasVibrator() == true) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(
                            VibrationEffect.createWaveform(longArrayOf(0, 80, 60, 80), -1)
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(longArrayOf(0, 80, 60, 80), -1)
                    }
                }
            } catch (_: Exception) {
                // Vibração é só confirmação do gesto; sem ela, segue o jogo.
            }
        }

    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Estado da tecla de volume segurada.
    private var heldKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var holdTriggered = false
    private var holdRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        logDiag(this, KEY_DIAG_SERVICE_CONNECTED_AT, System.currentTimeMillis())
        // Garante a filtragem de teclas mesmo se o XML for alterado:
        // sem FLAG_REQUEST_FILTER_KEY_EVENTS o onKeyEvent não é chamado.
        try {
            serviceInfo?.let { info ->
                info.flags = info.flags or
                    AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or
                    // Botão flutuante de acessibilidade do sistema:
                    // o clique chega pelo AccessibilityButtonController.
                    AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
                serviceInfo = info
            }
        } catch (_: Exception) {
            // Se o aparelho recusar, o XML já pede a flag; ações globais
            // continuam funcionando, só o segurar-volume pode falhar.
        }
        registerButtonCallback()
        registerTriggerListeners()
    }

    // Botão flutuante de acessibilidade do sistema (o ícone que já fica
    // na tela do Fernando): mecanismo público é registrar callback no
    // AccessibilityButtonController (API 26+), com a flag
    // FLAG_REQUEST_ACCESSIBILITY_BUTTON no config. NÃO existe atributo
    // android:accessibilityButtonTargetActivity no config XML — ele
    // quebra o link de recursos (AAPT: attribute not found).
    private var buttonCallback:
        AccessibilityButtonController.AccessibilityButtonCallback? = null

    private fun registerButtonCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (buttonCallback != null) return
        try {
            val callback =
                object : AccessibilityButtonController.AccessibilityButtonCallback() {
                    override fun onClicked(
                        controller: AccessibilityButtonController
                    ) {
                        onButtonClicked()
                    }
                }
            accessibilityButtonController.registerAccessibilityButtonCallback(
                callback, mainHandler
            )
            buttonCallback = callback
        } catch (_: Exception) {
            // Sem botão flutuante neste aparelho: segurar volume e
            // widget/tile continuam valendo.
        }
    }

    private fun unregisterButtonCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            buttonCallback?.let {
                accessibilityButtonController.unregisterAccessibilityButtonCallback(it)
            }
        } catch (_: Exception) {
            // Serviço já desconectando; nada a fazer.
        }
        buttonCallback = null
    }

    private fun onButtonClicked() {
        logDiag(this, KEY_DIAG_LAST_BUTTON_AT, System.currentTimeMillis())
        vibrateDouble(this)
        wakeNexa("botao")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearInstance()
        cancelHold()
        unregisterButtonCallback()
        unregisterTriggerListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        cancelHold()
        unregisterButtonCallback()
        unregisterTriggerListeners()
        super.onDestroy()
    }

    private fun clearInstance() {
        if (instanceRef?.get() === this) instanceRef = null
    }

    /**
     * Eventos só servem ao gatilho "ao abrir aplicativo" (nome do
     * pacote). A leitura de rótulos da tela acontece apenas quando um
     * comando do YouTube pede um botão (ver [clickYoutubeSequence]).
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == lastForegroundPackage) return
        lastForegroundPackage = pkg
        val appLabel = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        } catch (_: Exception) {
            pkg
        }
        fireTriggers("app", appLabel)
        fireTriggers("app", pkg)
    }

    // ---------------------------------------------------- gatilhos de automação

    private var lastForegroundPackage: String? = null
    private var triggerReceiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val lastTriggerAt = mutableMapOf<String, Long>()

    private fun registerTriggerListeners() {
        if (triggerReceiver != null) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        Intent.ACTION_HEADSET_PLUG -> {
                            if (intent.getIntExtra("state", 0) == 1) {
                                fireTriggers("fone", "fone")
                            }
                        }
                        Intent.ACTION_POWER_CONNECTED ->
                            fireTriggers(NexaAutomationTriggers.CARREGADOR_CONECTADO, "")
                        Intent.ACTION_POWER_DISCONNECTED ->
                            fireTriggers(NexaAutomationTriggers.CARREGADOR_DESCONECTADO, "")
                        Intent.ACTION_SCREEN_ON ->
                            fireTriggers(NexaAutomationTriggers.TELA_LIGADA, "")
                        Intent.ACTION_SCREEN_OFF ->
                            fireTriggers(NexaAutomationTriggers.TELA_DESLIGADA, "")
                        Intent.ACTION_BATTERY_LOW ->
                            fireTriggers(NexaAutomationTriggers.BATERIA_BAIXA, "")
                        Intent.ACTION_BATTERY_OKAY -> Unit
                        Intent.ACTION_BATTERY_CHANGED -> {
                            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                            val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
                            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                            if (percent >= 0) {
                                fireTriggers(
                                    NexaAutomationTriggers.BATERIA_BAIXA,
                                    percent.toString()
                                )
                                if (percent >= 100 ||
                                    status == BatteryManager.BATTERY_STATUS_FULL
                                ) {
                                    fireTriggers(
                                        NexaAutomationTriggers.BATERIA_CHEIA,
                                        percent.toString()
                                    )
                                }
                            }
                        }
                        BluetoothDevice.ACTION_ACL_CONNECTED -> {
                            val device: BluetoothDevice? =
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    intent.getParcelableExtra(
                                        BluetoothDevice.EXTRA_DEVICE,
                                        BluetoothDevice::class.java
                                    )
                                } else {
                                    @Suppress("DEPRECATION")
                                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                                }
                            val name = try {
                                device?.name
                            } catch (_: SecurityException) {
                                null
                            }
                            if (!name.isNullOrBlank()) fireTriggers("bluetooth", name)
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_HEADSET_PLUG)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_BATTERY_OKAY)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            registerReceiver(receiver, filter)
            triggerReceiver = receiver
        } catch (_: Exception) {
            // Sem receiver neste aparelho: gatilhos de fone/Bluetooth não
            // disparam, o resto continua.
        }
        try {
            val connectivity =
                getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    mainHandler.postDelayed({ checkWifiTrigger() }, 1500)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities
                ) {
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        mainHandler.postDelayed({ checkWifiTrigger() }, 1500)
                    }
                }
            }
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build(),
                callback
            )
            networkCallback = callback
        } catch (_: Exception) {
            // Sem callback de rede: gatilho de Wi-Fi não dispara.
        }
    }

    private fun checkWifiTrigger() {
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val ssid = wifi.connectionInfo?.ssid
                ?.trim('"')
                ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
                ?: return
            fireTriggers("wifi", ssid)
        } catch (_: Exception) {
            // Sem permissão/SSID oculto: não dispara.
        }
    }

    private fun unregisterTriggerListeners() {
        try {
            triggerReceiver?.let { unregisterReceiver(it) }
        } catch (_: Exception) {
        }
        triggerReceiver = null
        try {
            val connectivity =
                getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            networkCallback?.let { connectivity.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        networkCallback = null
    }

    private fun automationContext(): NexaAutomationContext {
        val battery = registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else null
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val ssid = try {
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifi.connectionInfo?.ssid?.trim('"')
                ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        } catch (_: Exception) {
            null
        }
        return NexaAutomationContext.fromCalendar(
            java.util.Calendar.getInstance(), percent, ssid, charging
        )
    }

    /** Dispara rotinas dos gatilhos e automações que casam com o evento. */
    private fun fireTriggers(eventType: String, eventValue: String) {
        val now = System.currentTimeMillis()
        val routines = try {
            NexaRoutineStore.loadRoutines(this)
        } catch (_: Exception) {
            return
        }
        for (trigger in NexaMemoryStore.triggers(this)) {
            if (!NexaMemoryCodec.triggerMatches(trigger, eventType, eventValue)) continue
            // Evita disparo repetido do mesmo gatilho em rajada (ex.:
            // callbacks de rede seguidos): no máximo 1x a cada 60 s.
            val last = lastTriggerAt[trigger.id.toString()] ?: 0L
            if (now - last < 60_000L) continue
            lastTriggerAt[trigger.id.toString()] = now
            val routine = routines.firstOrNull {
                CommandParser.normalize(it.name) ==
                    CommandParser.normalize(trigger.routineName)
            } ?: continue
            try {
                startActivity(
                    Intent(this, NexaStripActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        putExtra(MainActivity.EXTRA_ROUTINE_ID, routine.id)
                    }
                )
            } catch (_: Exception) {
                // Abertura barrada em segundo plano: sem notificação aqui
                // para não virar spam; o gatilho tenta no próximo evento.
            }
        }
        fireAutomations(eventType, eventValue)
    }

    private fun fireAutomations(eventType: String, eventValue: String) {
        val now = System.currentTimeMillis()
        val context = automationContext()
        val firing = try {
            NexaAutomationStore.firing(this, eventType, eventValue, context)
        } catch (_: Exception) {
            return
        }
        if (firing.isEmpty()) return
        val routines = try {
            NexaRoutineStore.loadRoutines(this)
        } catch (_: Exception) {
            emptyList()
        }
        val actions = try {
            NexaCustomActionStore.load(this)
        } catch (_: Exception) {
            emptyList()
        }
        for (automation in firing) {
            val key = "automacao:" + automation.id
            val last = lastTriggerAt[key] ?: 0L
            // Bateria muda toda hora: no máximo 1x a cada 10 min nesses
            // eventos; os demais, 1x por minuto como os gatilhos antigos.
            val cooldown = if (
                eventType == NexaAutomationTriggers.BATERIA_BAIXA ||
                eventType == NexaAutomationTriggers.BATERIA_CHEIA
            ) 600_000L else 60_000L
            if (now - last < cooldown) continue
            lastTriggerAt[key] = now
            val routine = NexaRoutineStore.findBySpokenName(
                routines, automation.targetName
            )
            val action = if (routine == null) {
                NexaCustomActionStore.findBySpokenName(actions, automation.targetName)
            } else null
            if (routine == null && action == null) continue
            try {
                startActivity(
                    Intent(this, NexaStripActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        if (routine != null) {
                            putExtra(MainActivity.EXTRA_ROUTINE_ID, routine.id)
                        } else if (action != null) {
                            putExtra(MainActivity.EXTRA_ACTION_ID, action.id)
                        }
                    }
                )
            } catch (_: Exception) {
                // Abertura barrada em segundo plano: tenta no próximo evento.
            }
        }
    }

    override fun onInterrupt() = Unit

    // ---------------------------------------------------- segurar volume

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val isVolume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!isVolume) return false

        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    // Toque inicial: NÃO engolir — o sistema ajusta o
                    // volume normalmente (1 passo), como sem o serviço.
                    logDiag(this, KEY_DIAG_LAST_KEY_AT, System.currentTimeMillis())
                    logDiag(
                        this, KEY_DIAG_LAST_KEY_NAME,
                        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) "volume +" else "volume −"
                    )
                    heldKeyCode = event.keyCode
                    holdTriggered = false
                    scheduleHold(event.keyCode)
                    false
                } else {
                    // Repetição de tecla segurada: engolir para o volume
                    // não ficar repetindo enquanto o Fernando segura.
                    // (Segurar vira o gesto de acordar o Nexa.)
                    // Se o DOWN inicial não chegou (alguns aparelhos só
                    // entregam as repetições), adota a tecla agora e
                    // começa a contar o tempo daqui.
                    if (heldKeyCode == KeyEvent.KEYCODE_UNKNOWN && !holdTriggered) {
                        logDiag(this, KEY_DIAG_LAST_KEY_AT, System.currentTimeMillis())
                        logDiag(
                            this, KEY_DIAG_LAST_KEY_NAME,
                            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                                "volume + (só repetição)"
                            } else {
                                "volume − (só repetição)"
                            }
                        )
                        heldKeyCode = event.keyCode
                        scheduleHold(event.keyCode)
                    }
                    true
                }
            }
            KeyEvent.ACTION_UP -> {
                val wasTriggered = holdTriggered && event.keyCode == heldKeyCode
                if (event.keyCode == heldKeyCode) cancelHold()
                // Se acordou o Nexa, engole a soltura; toque curto passa.
                wasTriggered
            }
            else -> false
        }
    }

    private fun scheduleHold(keyCode: Int) {
        cancelHoldRunnable()
        val runnable = Runnable {
            if (heldKeyCode == keyCode && !holdTriggered) {
                holdTriggered = true
                onHoldDetected()
            }
        }
        holdRunnable = runnable
        mainHandler.postDelayed(runnable, HOLD_MS)
    }

    private fun cancelHoldRunnable() {
        holdRunnable?.let { mainHandler.removeCallbacks(it) }
        holdRunnable = null
    }

    private fun cancelHold() {
        cancelHoldRunnable()
        heldKeyCode = KeyEvent.KEYCODE_UNKNOWN
        holdTriggered = false
    }

    /**
     * Gesto detectado: vibra DUAS vezes na hora (antes de abrir qualquer
     * tela) e registra. Se o Fernando sentir a vibração dupla e o Nexa
     * não abrir, a tecla chega e o problema é abertura em segundo plano.
     */
    private fun onHoldDetected() {
        logDiag(this, KEY_DIAG_LAST_HOLD_AT, System.currentTimeMillis())
        vibrateDouble(this)
        wakeNexa("volume")
    }

    /**
     * Abertura em camadas:
     * 1. Activity trampolim transparente ([NexaWakeActivity]), que abre a
     *    faixa inferior ([NexaStripActivity]) já ouvindo e se fecha.
     *    Serviço de acessibilidade +
     *    trampolim passa em aparelhos que barram startActivity direto do
     *    serviço (ColorOS/realme costuma barrar).
     * 2. Se em ~1 s a faixa não estiver em primeiro plano,
     *    notificação de alta prioridade com full-screen intent: com a tela
     *    desbloqueada vira aviso tocável no topo; bloqueada, pode abrir
     *    direto (Android 14+ pode exigir permissão de tela cheia, aí
     *    continua tocável). Nunca fica sem caminho.
     */
    /**
     * Palavra-chave detectada: abre a faixa já ouvindo a partir DESTE
     * serviço. Serviço de acessibilidade é ligado pelo sistema e tem
     * isenção da barreira de abertura em segundo plano — é o caminho
     * principal para "Nexa" abrir sem tocar em notificação. Quem
     * confere se a faixa veio e cai para as próximas camadas é o
     * serviço da palavra-chave, por isso aqui não há notificação de
     * reserva própria. Retorna false se o sistema recusar na hora.
     */
    internal fun wakeStripListening(origin: String, attemptAt: Long): Boolean =
        openStripLikeButton(origin, attemptAt, suppressFallback = true)

    /**
     * ÚNICO caminho de abertura da faixa já ouvindo: bolinha flutuante,
     * segurar volume e palavra "Nexa" passam TODOS por aqui (trampolim
     * -> faixa com EXTRA_LISTEN). Falar "Nexa" = tocar na bolinha.
     */
    private fun openStripLikeButton(
        origin: String,
        attemptAt: Long,
        suppressFallback: Boolean
    ): Boolean {
        logDiag(this, KEY_DIAG_LAST_WAKE_AT, attemptAt)
        return try {
            val trampoline = Intent(this, NexaWakeActivity::class.java).apply {
                putExtra(NexaWakeActivity.EXTRA_ORIGIN, origin)
                putExtra(NexaWakeActivity.EXTRA_ATTEMPT_AT, attemptAt)
                putExtra(NexaWakeActivity.EXTRA_SUPPRESS_FALLBACK, suppressFallback)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
            startActivity(trampoline)
            logDiag(
                this, KEY_DIAG_LAST_WAKE_RESULT,
                "$origin: acessibilidade disparou o trampolim, conferindo…"
            )
            true
        } catch (e: Exception) {
            logDiag(
                this, KEY_DIAG_LAST_WAKE_RESULT,
                "$origin: trampolim recusado " +
                    "(${e.javaClass.simpleName}: ${e.message ?: "sem detalhe"})"
            )
            false
        }
    }

    private fun wakeNexa(origin: String) {
        val attemptAt = System.currentTimeMillis()
        openStripLikeButton(origin, attemptAt, suppressFallback = false)
        mainHandler.postDelayed({ verifyForegroundOrNotify(this, attemptAt) }, VERIFY_FOREGROUND_MS)
    }

    // ------------------------------------------------------ ações globais

    /**
     * Executa uma ação global pedida por voz.
     * [action]: back|home|recents|notifications|quick_settings|screenshot|
     * lock|split_screen. Retorna false se o aparelho recusar (ex.: dividir
     * tela sem suporte) ou se a versão do Android não tiver a ação
     * (captura/bloquear exigem Android 9 / API 28+).
     */
    fun perform(action: String): Boolean {
        val globalAction = when (action) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "split_screen" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            "screenshot" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT
                } else {
                    return false
                }
            "lock" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_LOCK_SCREEN
                } else {
                    return false
                }
            else -> return false
        }
        return try {
            performGlobalAction(globalAction)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Agenda uma ação global para depois que a faixa inferior fechar.
     * Usado em "volta" e "captura a tela": com a faixa por cima, o
     * voltar fecharia a faixa (não o app anterior) e a captura
     * fotografaria a faixa. O atraso roda no serviço, que continua
     * vivo depois que a faixa fecha.
     */
    fun performDelayed(action: String, delayMs: Long) {
        mainHandler.postDelayed({ perform(action) }, delayMs)
    }

    // ------------------------------------------- botões do YouTube na tela

    /**
     * Toca, em sequência, nos botões de [sequence] (cada passo é uma
     * lista de rótulos alternativos) na tela atual do YouTube.
     * [onResult] recebe true só se TODOS os passos acharam e tocaram
     * um botão; false se o YouTube não estiver em primeiro plano ou
     * algum botão não estiver visível — quem chama responde com
     * honestidade, sem fingir que fez. Nada da tela é gravado.
     */
    fun clickYoutubeSequence(
        sequence: List<List<String>>,
        onResult: (Boolean) -> Unit
    ) {
        if (sequence.isEmpty()) {
            onResult(false)
            return
        }
        clickYoutubeStep(sequence, 0, onResult)
    }

    private fun clickYoutubeStep(
        sequence: List<List<String>>,
        index: Int,
        onResult: (Boolean) -> Unit
    ) {
        if (index >= sequence.size) {
            onResult(true)
            return
        }
        val clicked = try {
            val root = rootInActiveWindow
            root != null &&
                root.packageName?.toString() == NexaYoutube.PACKAGE &&
                clickNodeWithLabel(root, sequence[index])
        } catch (_: Exception) {
            false
        }
        if (!clicked) {
            onResult(false)
            return
        }
        // Menu aberto pelo toque anterior precisa de um respiro para
        // desenhar antes de procurar o próximo botão.
        mainHandler.postDelayed(
            { clickYoutubeStep(sequence, index + 1, onResult) }, 650L
        )
    }

    /** Abre o primeiro resultado de vídeo visível na busca do YouTube. */
    fun clickYoutubeFirstResult(onResult: (Boolean) -> Unit) {
        val clicked = try {
            val root = rootInActiveWindow
            if (root == null ||
                root.packageName?.toString() != NexaYoutube.PACKAGE
            ) {
                false
            } else {
                val candidates = mutableListOf<AccessibilityNodeInfo>()
                collectNodes(root) { node ->
                    val label = nodeLabel(node)
                    val looksLikeVideo = label.contains("visualizac") ||
                        label.contains("views") ||
                        Regex("""\b\d{1,2}:\d{2}(:\d{2})?\b""").containsMatchIn(label)
                    if (looksLikeVideo) clickableSelfOrParent(node)?.let {
                        candidates.add(it)
                    }
                }
                // O resultado mais alto da tela, abaixo da barra de busca.
                val bounds = Rect()
                val best = candidates.minByOrNull { node ->
                    node.getBoundsInScreen(bounds)
                    if (bounds.height() < 80) Int.MAX_VALUE else bounds.top
                }
                best?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        } catch (_: Exception) {
            false
        }
        onResult(clicked)
    }

    private fun clickNodeWithLabel(
        root: AccessibilityNodeInfo,
        alternatives: List<String>
    ): Boolean {
        var found: AccessibilityNodeInfo? = null
        collectNodes(root) { node ->
            if (found == null) {
                val label = nodeLabel(node)
                if (label.isNotBlank() && alternatives.any { wanted ->
                        label == wanted || label.contains(wanted)
                    }
                ) {
                    found = clickableSelfOrParent(node)
                }
            }
        }
        return found?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        CommandParser.normalize(
            listOfNotNull(
                node.text?.toString(),
                node.contentDescription?.toString()
            ).joinToString(" ")
        )

    private fun clickableSelfOrParent(
        node: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        visit: (AccessibilityNodeInfo) -> Unit
    ) {
        visit(node)
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectNodes(it, visit) }
        }
    }
}

/**
 * Activity trampolim transparente: o serviço de acessibilidade abre esta
 * telinha invisível, que abre a faixa inferior já ouvindo e se fecha na
 * hora. Declarada no manifest gerado pelo workflow (tema translúcido,
 * sem aparecer nos recentes). Fica neste arquivo para não mudar a lista
 * de arquivos copiados pelo workflow.
 */
class NexaWakeActivity : Activity() {

    companion object {
        /**
         * "volume" = segurar-volume, "palavra-chave" = detector local
         * ouviu "Nexa"; ausente = botão flutuante de acessibilidade.
         */
        const val EXTRA_ORIGIN = "com.nexus.nexa.EXTRA_ORIGEM_ACORDAR"

        /** Horário do disparo original (conferência de primeiro plano). */
        const val EXTRA_ATTEMPT_AT = "com.nexus.nexa.EXTRA_TENTATIVA_EM"

        /**
         * true = quem chamou confere e tenta as próximas camadas de
         * abertura; o trampolim não posta notificação por conta própria.
         */
        const val EXTRA_SUPPRESS_FALLBACK = "com.nexus.nexa.EXTRA_SEM_RESERVA"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val attemptAt = intent?.getLongExtra(EXTRA_ATTEMPT_AT, 0L)
            ?.takeIf { it > 0L } ?: System.currentTimeMillis()
        val origin = intent?.getStringExtra(EXTRA_ORIGIN)
        val fromButton = origin != "volume" && origin != "palavra-chave"
        val suppressFallback =
            intent?.getBooleanExtra(EXTRA_SUPPRESS_FALLBACK, false) == true
        if (fromButton) {
            // Toque no botão flutuante de acessibilidade do sistema.
            NexaAccessibilityService.logDiag(
                this, NexaAccessibilityService.KEY_DIAG_LAST_BUTTON_AT, attemptAt
            )
            NexaAccessibilityService.logDiag(
                this, NexaAccessibilityService.KEY_DIAG_LAST_WAKE_AT, attemptAt
            )
            NexaAccessibilityService.vibrateDouble(this)
        }
        try {
            val intent = Intent(this, NexaStripActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
                putExtra(MainActivity.EXTRA_LISTEN, true)
            }
            startActivity(intent)
            NexaAccessibilityService.logDiag(
                this,
                NexaAccessibilityService.KEY_DIAG_LAST_WAKE_RESULT,
                "trampolim abriu a faixa inferior, conferindo…"
            )
        } catch (e: Exception) {
            NexaAccessibilityService.logDiag(
                this,
                NexaAccessibilityService.KEY_DIAG_LAST_WAKE_RESULT,
                "trampolim falhou (${e.javaClass.simpleName}: ${e.message ?: "sem detalhe"})"
            )
        }
        // Mesma conferência do segurar-volume: se a faixa não vier
        // para a frente, posta a notificação tocável de reserva —
        // exceto quando quem chamou (palavra-chave) já está tentando
        // as camadas seguintes e postaria aviso duplicado.
        if (!suppressFallback) {
            val appContext = applicationContext
            Handler(Looper.getMainLooper()).postDelayed(
                { NexaAccessibilityService.verifyForegroundOrNotify(appContext, attemptAt) },
                1000L
            )
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
