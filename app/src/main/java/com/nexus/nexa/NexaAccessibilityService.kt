package com.nexus.nexa

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
import android.graphics.Path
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
        private const val AUTOMATION_CHANNEL_ID = "nexa_automacao"
        private const val AUTOMATION_NOTIFICATION_ID = 4202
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
                    // Enxergar a janela do app de baixo com a faixa aberta
                    // (controle de tela: rolar/tocar/digitar no app certo).
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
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
        stopAutoScroll()
        cancelHold()
        unregisterButtonCallback()
        unregisterTriggerListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        stopAutoScroll()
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
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            observeRecordedClick(event)
            return
        }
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
            // Menu de energia (desligar/reiniciar): aplicativo comum
            // não desliga direto; abre o menu e o toque é do Fernando.
            "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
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

    // ---------------------------------- controle de tela em qualquer app

    /**
     * Motor do controle de tela por voz (sem IA): rolar, auto rolagem,
     * tocar por nome/número, digitar/apagar/selecionar/copiar/colar no
     * campo focado e ler a tela sob pedido. Lê os rótulos da janela do
     * app de baixo (nunca a faixa do Nexa) só no momento do comando e
     * não guarda conteúdo nenhum.
     */
    private var autoScrollGeneration = 0
    private var autoScrollRunning = false
    private var autoScrollLevel = NexaScreenControl.AUTO_SCROLL_DEFAULT_LEVEL
    private var autoScrollUnchanged = 0

    fun isAutoScrolling(): Boolean = autoScrollRunning

    /** Executa uma ação de tela; [onResult] recebe (ok, mensagem falável). */
    fun screenControl(
        command: NexaCommand.ScreenControl,
        onResult: (Boolean, String) -> Unit
    ) {
        try {
            when (command.action) {
                NexaScreenControl.SCROLL_DOWN ->
                    scrollOnceVerified(
                        forward = true,
                        fraction = NexaScreenControl.SCROLL_FRACTION
                    ) { changed ->
                        onResult(
                            changed,
                            if (changed) "Rolando pra baixo."
                            else "Não consegui rolar mais pra baixo. " +
                                "Pode ser o fim da tela, ou o aplicativo " +
                                "não aceitou o gesto."
                        )
                    }
                NexaScreenControl.SCROLL_UP ->
                    scrollOnceVerified(
                        forward = false,
                        fraction = NexaScreenControl.SCROLL_FRACTION
                    ) { changed ->
                        onResult(
                            changed,
                            if (changed) "Rolando pra cima."
                            else "Não consegui rolar mais pra cima. " +
                                "Pode ser o topo da tela, ou o aplicativo " +
                                "não aceitou o gesto."
                        )
                    }
                NexaScreenControl.SCROLL_END ->
                    scrollToEdge(forward = true, onResult)
                NexaScreenControl.SCROLL_TOP ->
                    scrollToEdge(forward = false, onResult)
                NexaScreenControl.AUTO_SCROLL_START -> {
                    if (autoScrollRunning) {
                        onResult(
                            true,
                            "A auto rolagem já está ligada, " +
                                NexaScreenControl.speedLabel(autoScrollLevel) +
                                ". Diga “para de rolar” para parar."
                        )
                    } else {
                        startAutoScroll()
                        onResult(
                            true,
                            "Auto rolagem ligada, " +
                                NexaScreenControl.speedLabel(autoScrollLevel) +
                                ". Diga “para de rolar”, “rola mais " +
                                "rápido” ou “rola mais devagar”."
                        )
                    }
                }
                NexaScreenControl.AUTO_SCROLL_STOP -> {
                    if (stopAutoScroll()) {
                        onResult(true, "Parei de rolar.")
                    } else {
                        onResult(false, "A auto rolagem não estava ligada.")
                    }
                }
                NexaScreenControl.AUTO_SCROLL_FASTER,
                NexaScreenControl.AUTO_SCROLL_SLOWER -> {
                    val delta =
                        if (command.action == NexaScreenControl.AUTO_SCROLL_FASTER) 1 else -1
                    val next = NexaScreenControl.clampSpeedLevel(autoScrollLevel + delta)
                    if (!autoScrollRunning) {
                        autoScrollLevel = next
                        onResult(
                            true,
                            "Velocidade da auto rolagem ajustada para " +
                                NexaScreenControl.speedLabel(next) +
                                ". Diga “auto rolagem” para começar."
                        )
                    } else if (next == autoScrollLevel) {
                        onResult(
                            true,
                            "Já está " +
                                (if (delta > 0) "no mais rápido." else "no mais devagar.")
                        )
                    } else {
                        autoScrollLevel = next
                        onResult(
                            true,
                            "Rolando " + NexaScreenControl.speedLabel(next) + "."
                        )
                    }
                }
                NexaScreenControl.TAP_LABEL -> {
                    val label = command.text.orEmpty()
                    val root = targetRoot()
                    val clicked = root != null && clickNodeWithLabel(root, listOf(label))
                    onResult(
                        clicked,
                        if (clicked) "Toquei em “$label”."
                        else "Não achei “$label” visível na tela. " +
                            "O botão pode estar fora da vista ou sem nome acessível."
                    )
                }
                NexaScreenControl.TAP_ITEM -> {
                    val number = command.number ?: 0
                    val clicked = clickVisibleItem(number)
                    onResult(
                        clicked,
                        if (clicked) "Toquei no item $number."
                        else "Não achei o item $number entre os itens " +
                            "visíveis e tocáveis desta tela."
                    )
                }
                NexaScreenControl.TYPE_TEXT -> {
                    val text = command.text.orEmpty()
                    if (text.isBlank()) {
                        onResult(false, "Diga “digita” e o texto que eu escrevo no campo focado.")
                    } else {
                        val ok = typeIntoFocused(text)
                        onResult(
                            ok,
                            if (ok) "Digitei no campo focado."
                            else "Não achei um campo de texto focado nesta tela. " +
                                "Toque no campo primeiro e peça de novo."
                        )
                    }
                }
                NexaScreenControl.DELETE_TEXT -> {
                    val ok = editFocused { field ->
                        val args = Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo
                                    .ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                ""
                            )
                        }
                        field.performAction(
                            AccessibilityNodeInfo.ACTION_SET_TEXT, args
                        )
                    }
                    onResult(
                        ok,
                        if (ok) "Apaguei o texto do campo."
                        else "Não achei um campo de texto focado para apagar."
                    )
                }
                NexaScreenControl.SELECT_ALL -> {
                    val ok = editFocused { field ->
                        val length = field.text?.length ?: 0
                        val args = Bundle().apply {
                            putInt(
                                AccessibilityNodeInfo
                                    .ACTION_ARGUMENT_SELECTION_START_INT, 0
                            )
                            putInt(
                                AccessibilityNodeInfo
                                    .ACTION_ARGUMENT_SELECTION_END_INT, length
                            )
                        }
                        field.performAction(
                            AccessibilityNodeInfo.ACTION_SET_SELECTION, args
                        )
                    }
                    onResult(
                        ok,
                        if (ok) "Selecionei tudo."
                        else "Não achei um campo focado para selecionar."
                    )
                }
                NexaScreenControl.COPY -> {
                    val ok = editFocused {
                        it.performAction(AccessibilityNodeInfo.ACTION_COPY)
                    }
                    onResult(
                        ok,
                        if (ok) "Copiei o texto selecionado."
                        else "Não consegui copiar. Selecione o texto primeiro " +
                            "(“seleciona tudo”) e peça de novo."
                    )
                }
                NexaScreenControl.PASTE -> {
                    val ok = editFocused {
                        it.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    }
                    onResult(
                        ok,
                        if (ok) "Colei no campo focado."
                        else "Não achei um campo focado para colar."
                    )
                }
                NexaScreenControl.READ_SCREEN -> {
                    val summary = NexaScreenControl.summarizeVisibleText(
                        visibleTexts()
                    )
                    onResult(
                        summary.isNotBlank(),
                        if (summary.isNotBlank()) summary
                        else "Não consegui ler texto visível nesta tela. " +
                            "O aplicativo pode não expor o conteúdo à acessibilidade."
                    )
                }
                NexaScreenControl.POWER_MENU -> {
                    val ok = perform("power_dialog")
                    onResult(
                        ok,
                        if (ok) "Abri o menu de energia. Toque em desligar " +
                            "ou reiniciar — aplicativo comum não faz isso direto."
                        else "Não consegui abrir o menu de energia neste aparelho."
                    )
                }
                else -> onResult(false, "Ação de tela desconhecida: ${command.action}.")
            }
        } catch (e: Exception) {
            onResult(
                false,
                "Não consegui fazer isso na tela (${e.message ?: "erro"})."
            )
        }
    }

    /** Agenda uma ação de tela para depois que a faixa fechar. */
    fun screenControlDelayed(
        command: NexaCommand.ScreenControl,
        delayMs: Long,
        onResult: (Boolean, String) -> Unit
    ) {
        mainHandler.postDelayed({ screenControl(command, onResult) }, delayMs)
    }

    // ---------------- blocos de tela genéricos das ações (sem IA) --------
    // Usados pelos blocos tocar/digitar/rolar até achar/esperar
    // aparecer/ler das ⚡ Ações, em qualquer aplicativo. Procuram o
    // elemento pelo nome na janela do app de baixo (nunca na faixa do
    // Nexa), com espera e rolagem opcionais; falha é honesta.

    private fun pollScreen(
        timeoutMs: Long,
        scroll: Boolean,
        tryOnce: () -> Boolean,
        onResult: (Boolean) -> Unit
    ) {
        val startedAt = System.currentTimeMillis()
        var scrolls = 0
        var lastScrollAt = 0L
        fun attempt() {
            val ok = try {
                tryOnce()
            } catch (_: Exception) {
                false
            }
            val elapsed = System.currentTimeMillis() - startedAt
            when {
                ok -> onResult(true)
                elapsed >= timeoutMs -> onResult(false)
                scroll && scrolls < 8 &&
                    System.currentTimeMillis() - lastScrollAt >= 900L -> {
                    scrolls++
                    lastScrollAt = System.currentTimeMillis()
                    scrollScreenForward()
                    mainHandler.postDelayed({ attempt() }, 550L)
                }
                else -> mainHandler.postDelayed({ attempt() }, 350L)
            }
        }
        attempt()
    }

    private fun labelStep(label: String, scroll: Boolean = false) =
        NexaAutoStep(
            kind = NexaAutoStep.CLICK,
            labels = listOf(CommandParser.normalize(label)),
            description = "tocar em “$label”",
            scroll = scroll
        )

    /** Toca no elemento com este nome; rola procurando se [scroll]. */
    fun screenTap(
        label: String,
        scroll: Boolean,
        timeoutMs: Long = 6_000L,
        onResult: (Boolean) -> Unit
    ) {
        pollScreen(timeoutMs, scroll, {
            val root = targetRoot() ?: return@pollScreen false
            val target = findClickable(root, labelStep(label, scroll))
            target != null &&
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }, onResult)
    }

    /** Rola até o elemento aparecer (sem tocar). */
    fun screenScrollUntil(
        label: String,
        timeoutMs: Long = 12_000L,
        onResult: (Boolean) -> Unit
    ) {
        pollScreen(timeoutMs, scroll = true, {
            val root = targetRoot() ?: return@pollScreen false
            findAnyNode(root, labelStep(label, scroll = true)) != null
        }, onResult)
    }

    /** Espera o elemento aparecer, sem rolar. */
    fun screenWaitAppear(
        label: String,
        timeoutMs: Long,
        onResult: (Boolean) -> Unit
    ) {
        pollScreen(timeoutMs, scroll = false, {
            val root = targetRoot() ?: return@pollScreen false
            findAnyNode(root, labelStep(label)) != null
        }, onResult)
    }

    /** true se algum elemento visível tem este nome agora. */
    fun screenHasLabel(label: String): Boolean = try {
        val root = targetRoot() ?: return false
        findAnyNode(root, labelStep(label)) != null
    } catch (_: Exception) {
        false
    }

    /**
     * Digita [text] substituindo o conteúdo do campo: o de nome
     * [field] quando dado (precisa casar o nome), senão o focado ou o
     * primeiro campo editável da tela.
     */
    fun screenType(
        text: String,
        field: String?,
        timeoutMs: Long = 6_000L,
        onResult: (Boolean) -> Unit
    ) {
        pollScreen(timeoutMs, scroll = false, {
            val root = targetRoot() ?: return@pollScreen false
            val target = if (field.isNullOrBlank()) {
                focusedEditable() ?: findEditable(
                    root,
                    NexaAutoStep(
                        kind = NexaAutoStep.TYPE,
                        description = "digitar"
                    )
                )
            } else {
                findEditableByName(root, field)
            }
            target != null && typeInto(target, text)
        }, onResult)
    }

    /** Campo editável cujo nome/dica casa com [field]; sem chute. */
    private fun findEditableByName(
        root: AccessibilityNodeInfo,
        field: String
    ): AccessibilityNodeInfo? {
        val wanted = CommandParser.normalize(field)
        // Sinônimos comuns: "digitar em busca" acha o campo
        // "Pesquisar notas" do Keep e afins.
        val variants = when (wanted) {
            "busca", "pesquisar", "pesquisa", "search" ->
                listOf(wanted, "pesquisar", "buscar", "busca", "search")
            "mensagem", "texto" ->
                listOf(wanted, "mensagem", "digite", "escreva")
            else -> listOf(wanted)
        }
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        collectNodes(root) { node ->
            val editable = node.isEditable ||
                node.className?.toString()?.endsWith("EditText") == true
            if (!editable) return@collectNodes
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
            } else {
                null
            }
            val label = CommandParser.normalize(
                listOfNotNull(
                    node.contentDescription?.toString(), hint
                ).joinToString(" ")
            )
            val idSuffix = node.viewIdResourceName
                ?.substringAfterLast('/')?.lowercase()
            val score = when {
                label == wanted -> 0
                variants.any { label.startsWith("$it ") } -> 1
                variants.any { label.contains(" $it") } -> 2
                idSuffix != null &&
                    CommandParser.normalize(idSuffix.replace('_', ' ')) in
                    variants -> 3
                else -> null
            }
            if (score != null && score < bestScore) {
                best = node
                bestScore = score
            }
        }
        return best
    }

    /**
     * Rola uma vez para baixo ([forward]) ou para cima, com gesto
     * grande e escalada se o conteúdo não mudar. Retorna true se a
     * rolagem foi disparada (a confirmação é assíncrona).
     */
    fun screenScrollOnce(forward: Boolean): Boolean {
        scrollOnceVerified(forward, NexaScreenControl.SCROLL_FRACTION) { }
        return true
    }

    /**
     * Lê um valor da tela: sem [label], o resumo do texto visível;
     * com rótulo, o texto do elemento com esse nome (preferindo o que
     * traz número, ex.: "Total: R$ 50"). Null se não achar. Só lê no
     * momento do bloco e devolve para a variável da ação.
     */
    fun screenReadValue(label: String?): String? {
        return try {
            if (label.isNullOrBlank()) {
                NexaScreenControl.summarizeVisibleText(visibleTexts())
                    .ifBlank { null }
            } else {
                val root = targetRoot() ?: return null
                val wanted = CommandParser.normalize(label)
                var best: String? = null
                var bestScore = Int.MAX_VALUE
                collectNodes(root) { node ->
                    if (!node.isVisibleToUser) return@collectNodes
                    val raw = listOfNotNull(
                        node.text?.toString(),
                        node.contentDescription?.toString()
                    ).joinToString(" ").replace(Regex("\\s+"), " ").trim()
                    if (raw.isBlank()) return@collectNodes
                    val normalized = CommandParser.normalize(raw)
                    val base = when {
                        normalized == wanted -> 10
                        normalized.startsWith("$wanted ") -> 0
                        normalized.contains(" $wanted ") ||
                            normalized.endsWith(" $wanted") -> 2
                        normalized.contains(wanted) -> 4
                        else -> return@collectNodes
                    }
                    // Elemento com número (preço, total) vale mais que
                    // o rótulo sozinho.
                    val score = base -
                        if (raw.any { it.isDigit() }) 3 else 0
                    if (score < bestScore) {
                        best = raw
                        bestScore = score
                    }
                }
                best
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Raiz da janela do aplicativo de baixo. Com a faixa do Nexa aberta
     * a janela ativa é a nossa; por isso procura nas janelas interativas
     * a maior que não seja do Nexa. Sem a flag no config, cai para a
     * janela ativa (comando dado de dentro do app inteiro).
     */
    private fun targetRoot(): AccessibilityNodeInfo? {
        try {
            val candidates = windows
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { window ->
                    val root = window.root ?: return@mapNotNull null
                    if (root.packageName?.toString() == packageName) null
                    else {
                        val bounds = Rect()
                        window.getBoundsInScreen(bounds)
                        root to (bounds.width().toLong() * bounds.height())
                    }
                }
            candidates.maxByOrNull { it.second }?.let { return it.first }
        } catch (_: Exception) {
            // Sem lista de janelas: usa a ativa abaixo.
        }
        val active = rootInActiveWindow
        return if (active?.packageName?.toString() == packageName) null else active
    }

    /**
     * Maior nó rolável da janela do aplicativo de baixo (o feed, não a
     * fileira de chips): devolve o nó e os limites dele na tela.
     */
    private fun largestScrollable(): Pair<AccessibilityNodeInfo, Rect>? {
        val root = targetRoot() ?: return null
        val metrics = resources.displayMetrics
        var best: AccessibilityNodeInfo? = null
        var bestBounds: Rect? = null
        var bestScore = -1L
        collectNodes(root) { node ->
            if (node.isScrollable && node.isVisibleToUser) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val score = NexaScreenControl.scrollableScore(
                    bounds.width(), bounds.height(),
                    metrics.widthPixels, metrics.heightPixels
                )
                if (score > bestScore) {
                    best = node
                    bestBounds = Rect(bounds)
                    bestScore = score
                }
            }
        }
        val node = best ?: return null
        return node to (bestBounds ?: Rect())
    }

    /** Dispara o arrastar grande; [onDone] = gesto terminou/cancelou. */
    private fun dispatchSwipe(
        forward: Boolean,
        fraction: Float,
        bounds: Rect?,
        onDone: (Boolean) -> Unit
    ): Boolean {
        return try {
            val metrics = resources.displayMetrics
            val geometry = NexaScreenControl.swipeGeometry(
                bounds?.left ?: 0, bounds?.top ?: 0,
                bounds?.right ?: 0, bounds?.bottom ?: 0,
                metrics.widthPixels, metrics.heightPixels,
                fraction, forward
            )
            val path = Path().apply {
                moveTo(geometry.startX, geometry.startY)
                lineTo(geometry.endX, geometry.endY)
            }
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(
                        GestureDescription.StrokeDescription(
                            path, 0L,
                            NexaScreenControl.swipeDurationMs(fraction)
                        )
                    )
                    .build(),
                object : GestureResultCallback() {
                    override fun onCompleted(
                        gestureDescription: GestureDescription?
                    ) {
                        onDone(true)
                    }

                    override fun onCancelled(
                        gestureDescription: GestureDescription?
                    ) {
                        onDone(false)
                    }
                },
                mainHandler
            )
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Rola uma vez e CONFERE se o conteúdo mudou.
     *
     * Correção do YouTube (2026-12-19): antes, ACTION_SCROLL_FORWARD
     * no nó rolável tinha prioridade e retornava true avançando só
     * um item do feed — "dá só uma mexida" — e o gesto nunca acontecia.
     * Agora a ordem é: 1) arrastar grande ([fraction] da tela) dentro
     * do maior nó rolável; 2) se o conteúdo visível não mudou,
     * arrastar maior ainda; 3) só então ACTION_SCROLL_* como reserva
     * (aplicativo que ignora gesto). [onDone] recebe se mudou de
     * verdade; sem mudança = provavelmente fim/topo.
     *
     * [escalate] falso = uma tentativa só (busca de elemento em
     * automação, para não pular por cima do alvo).
     */
    private fun scrollOnceVerified(
        forward: Boolean,
        fraction: Float,
        escalate: Boolean = true,
        onDone: (Boolean) -> Unit
    ) {
        val before = screenSignature()
        fun changed() = screenSignature() != before

        fun actionFallback() {
            val target = largestScrollable()?.first
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            val accepted = try {
                target?.performAction(action) == true
            } catch (_: Exception) {
                false
            }
            if (!accepted) {
                onDone(changed())
                return
            }
            mainHandler.postDelayed({ onDone(changed()) }, 550L)
        }

        fun swipeAttempt(attemptFraction: Float, isRetry: Boolean) {
            val bounds = largestScrollable()?.second
            val dispatched = dispatchSwipe(
                forward, attemptFraction, bounds
            ) { completed ->
                if (!completed) {
                    // Gesto cancelado (outro toque no meio): reserva.
                    if (escalate) actionFallback() else onDone(changed())
                    return@dispatchSwipe
                }
                // Espera assentar/carregar antes de conferir.
                mainHandler.postDelayed({
                    when {
                        changed() -> onDone(true)
                        escalate && !isRetry -> swipeAttempt(
                            NexaScreenControl.escalatedFraction(
                                attemptFraction
                            ),
                            isRetry = true
                        )
                        escalate -> actionFallback()
                        else -> onDone(false)
                    }
                }, 600L)
            }
            if (!dispatched) {
                if (escalate) actionFallback() else onDone(changed())
            }
        }

        swipeAttempt(fraction, isRetry = false)
    }

    /** Rola repetindo até o conteúdo parar de mudar (fim/topo) ou teto. */
    private fun scrollToEdge(forward: Boolean, onResult: (Boolean, String) -> Unit) {
        var steps = 0
        fun step() {
            if (steps >= 30) {
                onResult(
                    true,
                    if (forward) "Rolei bastante; se ainda não é o fim, peça de novo."
                    else "Rolei bastante; se ainda não é o topo, peça de novo."
                )
                return
            }
            steps++
            scrollOnceVerified(forward, fraction = 0.80f) { changed ->
                if (!changed) {
                    onResult(
                        true,
                        if (forward) "Cheguei ao fim da tela."
                        else "Cheguei ao topo da tela."
                    )
                } else {
                    // Pausa curta para o próximo lote carregar.
                    mainHandler.postDelayed({ step() }, 350L)
                }
            }
        }
        step()
    }

    private fun startAutoScroll() {
        autoScrollRunning = true
        autoScrollUnchanged = 0
        val generation = ++autoScrollGeneration
        showAutomationNotification(
            "Auto rolagem ligada — diga “para de rolar”",
            recording = false
        )
        // Primeira rolada quase imediata (a faixa já fechou); as
        // seguintes respeitam a pausa do nível para carregar.
        scheduleAutoScroll(generation, initialDelayMs = 250L)
    }

    fun stopAutoScroll(): Boolean {
        if (!autoScrollRunning) return false
        autoScrollRunning = false
        autoScrollGeneration++
        if (!autoRunning && recordingName == null) cancelAutomationNotification()
        return true
    }

    private fun scheduleAutoScroll(
        generation: Int,
        initialDelayMs: Long? = null
    ) {
        val (interval, fraction) =
            NexaScreenControl.AUTO_SCROLL_SPEEDS[
                NexaScreenControl.clampSpeedLevel(autoScrollLevel)
            ]
        mainHandler.postDelayed({
            if (!autoScrollRunning || generation != autoScrollGeneration) {
                return@postDelayed
            }
            scrollOnceVerified(forward = true, fraction = fraction) { changed ->
                if (!autoScrollRunning || generation != autoScrollGeneration) {
                    return@scrollOnceVerified
                }
                if (changed) {
                    autoScrollUnchanged = 0
                } else {
                    autoScrollUnchanged++
                }
                if (autoScrollUnchanged >= 2) {
                    stopAutoScroll()
                    NexaSpeechOutput.init(this)
                    NexaSpeechOutput.speak(
                        "Cheguei ao fim da tela e parei a auto rolagem."
                    )
                } else {
                    scheduleAutoScroll(generation)
                }
            }
        }, initialDelayMs ?: interval)
    }

    /**
     * Assinatura barata do conteúdo visível, para detectar mudança e
     * fim/topo. Só rótulos, SEM posição: uma "mexidinha" que mantém
     * os mesmos itens na tela conta como não mudou (é o que dispara
     * a escalada do gesto), e o quique no fim não finge progresso.
     */
    private fun screenSignature(): String {
        val root = targetRoot() ?: return ""
        val parts = mutableListOf<String>()
        collectNodes(root) { node ->
            if (parts.size < 80 && node.isVisibleToUser) {
                val label = nodeLabel(node)
                if (label.isNotBlank() && parts.lastOrNull() != label) {
                    parts.add(label)
                }
            }
        }
        return parts.joinToString("|")
    }

    private fun visibleTexts(): List<String> {
        val root = targetRoot() ?: return emptyList()
        val texts = mutableListOf<Pair<Int, String>>()
        collectNodes(root) { node ->
            if (!node.isVisibleToUser) return@collectNodes
            val text = listOfNotNull(
                node.text?.toString(),
                node.contentDescription?.toString()
            ).joinToString(" ").trim()
            if (text.isBlank()) return@collectNodes
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            texts.add(bounds.top * 10_000 + bounds.left to text)
        }
        return texts.sortedBy { it.first }.map { it.second }
    }

    /**
     * Toca no enésimo item visível e tocável, na ordem da tela
     * (cima para baixo, esquerda para direita), sem contar o próprio
     * contêiner rolável nem itens repetidos pelo mesmo retângulo.
     */
    private fun clickVisibleItem(number: Int): Boolean {
        val root = targetRoot() ?: return false
        val items = mutableListOf<Pair<Rect, AccessibilityNodeInfo>>()
        val seenRects = mutableSetOf<String>()
        collectNodes(root) { node ->
            if (!node.isVisibleToUser || !node.isEnabled) return@collectNodes
            if (node.isScrollable) return@collectNodes
            val clickable = clickableSelfOrParent(node) ?: return@collectNodes
            if (clickable.isScrollable) return@collectNodes
            val bounds = Rect()
            clickable.getBoundsInScreen(bounds)
            if (bounds.width() < 24 || bounds.height() < 24) return@collectNodes
            val key = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
            if (seenRects.add(key)) items.add(Rect(bounds) to clickable)
        }
        val ordered = items.sortedWith(
            compareBy({ it.first.top / 40 }, { it.first.left }, { it.first.top })
        )
        val target = ordered.getOrNull(number - 1)?.second ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val root = targetRoot() ?: return null
        var focused: AccessibilityNodeInfo? = null
        var firstEditable: AccessibilityNodeInfo? = null
        collectNodes(root) { node ->
            val editable = node.isEditable ||
                node.className?.toString()?.endsWith("EditText") == true
            if (!editable || !node.isVisibleToUser) return@collectNodes
            if (firstEditable == null) firstEditable = node
            if (node.isFocused || node.isAccessibilityFocused) focused = node
        }
        return focused ?: firstEditable
    }

    private fun typeIntoFocused(text: String): Boolean {
        val field = focusedEditable() ?: return false
        return try {
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val current = field.text?.toString().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                field.hintText?.toString()
            } else {
                null
            }
            // Campo com dica aparecendo como texto não conta como conteúdo.
            val existing = if (current == hint) "" else current
            val separator =
                if (existing.isNotEmpty() && !existing.endsWith(" ")) " " else ""
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    existing + separator + text
                )
            }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) {
            false
        }
    }

    private fun editFocused(action: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val field = focusedEditable() ?: return false
        return try {
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            action(field)
        } catch (_: Exception) {
            false
        }
    }

    // ---------------------------------- autonomia por mapeamento de apps

    /**
     * Motor genérico dos planos de [NexaAppMaps]: executa os passos em
     * sequência no app-alvo, procurando cada elemento por rótulo/id
     * (nunca por posição fixa), com espera, rolagem e timeout por passo.
     * Falha é honesta: para no passo que não achou e devolve o motivo.
     * Cancelável por voz ("cancela a automação") ou pelo botão da
     * notificação de progresso. Sem IA em nenhum ponto.
     */
    private var autoGeneration = 0
    private var autoRunning = false
    private var autoTitle: String? = null

    fun isAutomationRunning(): Boolean = autoRunning

    fun cancelAutomation(): Boolean {
        if (!autoRunning) return false
        autoGeneration++
        autoRunning = false
        autoTitle = null
        cancelAutomationNotification()
        return true
    }

    fun runAppPlan(
        plan: NexaAppPlan,
        onProgress: (String) -> Unit,
        onResult: (Boolean, String) -> Unit
    ) {
        if (autoRunning) {
            onResult(
                false,
                "Já estou executando “${autoTitle ?: "outra automação"}”. " +
                    "Diga “cancela a automação” se quiser parar."
            )
            return
        }
        val generation = ++autoGeneration
        autoRunning = true
        autoTitle = plan.title
        showAutomationNotification(plan.title, recording = false)
        onProgress("Automatizando: ${plan.title}…")
        runAutoStep(plan, 0, generation, onProgress) { ok, message ->
            if (generation == autoGeneration) {
                autoRunning = false
                autoTitle = null
                cancelAutomationNotification()
            }
            onResult(ok, message)
        }
    }

    private fun runAutoStep(
        plan: NexaAppPlan,
        index: Int,
        generation: Int,
        onProgress: (String) -> Unit,
        onResult: (Boolean, String) -> Unit
    ) {
        if (generation != autoGeneration) {
            onResult(false, "Automação cancelada.")
            return
        }
        if (index >= plan.steps.size) {
            onResult(true, plan.successText)
            return
        }
        val step = plan.steps[index]
        onProgress("Automatizando: ${step.description}…")
        val startedAt = System.currentTimeMillis()
        var scrolls = 0

        fun next() {
            // Respiro para a tela do app desenhar após o toque.
            mainHandler.postDelayed(
                { runAutoStep(plan, index + 1, generation, onProgress, onResult) },
                650L
            )
        }
        fun fail(reason: String) {
            if (step.optional) next() else onResult(false, reason)
        }
        lateinit var attempt: () -> Unit
        fun retryOrFail(reason: String) {
            val elapsed = System.currentTimeMillis() - startedAt
            when {
                generation != autoGeneration ->
                    onResult(false, "Automação cancelada.")
                step.scroll && scrolls < 5 && elapsed < step.timeoutMs + 4_000L -> {
                    scrolls++
                    scrollScreenForward()
                    mainHandler.postDelayed({ attempt() }, 550L)
                }
                elapsed < step.timeoutMs ->
                    mainHandler.postDelayed({ attempt() }, 400L)
                else -> fail(reason)
            }
        }
        attempt = attempt@{
            if (generation != autoGeneration) {
                onResult(false, "Automação cancelada.")
                return@attempt
            }
            try {
                when (step.kind) {
                    NexaAutoStep.OPEN_PACKAGE -> {
                        val pkg = step.text.orEmpty()
                        val launch = packageManager.getLaunchIntentForPackage(pkg)
                        if (launch == null) {
                            fail(
                                "Não achei o aplicativo ${plan.appLabel} " +
                                    "instalado neste aparelho."
                            )
                        } else {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(launch)
                            waitForPackage(pkg, step, generation) { ok ->
                                if (ok) next() else fail(
                                    "Abri o ${plan.appLabel}, mas ele não " +
                                        "veio para a frente a tempo."
                                )
                            }
                        }
                    }
                    NexaAutoStep.WAIT_PACKAGE -> {
                        waitForPackage(step.text.orEmpty(), step, generation) { ok ->
                            if (ok) next() else fail(
                                "O ${plan.appLabel} não abriu a tempo. " +
                                    "Confira se ele está instalado e tente de novo."
                            )
                        }
                    }
                    NexaAutoStep.CLICK -> {
                        val root = rootInActiveWindow
                        val target = root?.let { findClickable(it, step) }
                        if (target != null &&
                            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        ) {
                            next()
                        } else {
                            retryOrFail(
                                "Não achei “${step.labels.firstOrNull() ?: step.description}” " +
                                    "na tela do ${plan.appLabel} para ${step.description}. " +
                                    "O aplicativo pode ter mudado o visual ou o " +
                                    "elemento não tem nome acessível."
                            )
                        }
                    }
                    NexaAutoStep.TYPE -> {
                        val root = rootInActiveWindow
                        val field = root?.let { findEditable(it, step) }
                        val typed = field != null && typeInto(field, step.text.orEmpty())
                        if (typed) {
                            next()
                        } else {
                            retryOrFail(
                                "Não achei o campo para ${step.description} " +
                                    "na tela do ${plan.appLabel}."
                            )
                        }
                    }
                    NexaAutoStep.BACK -> {
                        if (performGlobalAction(GLOBAL_ACTION_BACK)) next()
                        else fail("Não consegui voltar na tela do ${plan.appLabel}.")
                    }
                    NexaAutoStep.WAIT_MS -> {
                        val waitMs = (step.text?.toLongOrNull() ?: 0L)
                            .coerceIn(0L, 120_000L)
                        mainHandler.postDelayed({
                            if (generation == autoGeneration) next()
                            else onResult(false, "Automação cancelada.")
                        }, waitMs)
                    }
                    NexaAutoStep.COND_CLICK_ELSE_BACK -> {
                        // Condição de caminho editado: espera o nome
                        // aparecer (rolando) e toca; se não aparecer,
                        // volta. Não aparecer não é falha.
                        val root = rootInActiveWindow
                        val target = root?.let { findClickable(it, step) }
                        when {
                            target != null && target.performAction(
                                AccessibilityNodeInfo.ACTION_CLICK
                            ) -> next()
                            System.currentTimeMillis() - startedAt <
                                step.timeoutMs -> {
                                if (step.scroll) scrollScreenForward()
                                mainHandler.postDelayed({ attempt() }, 550L)
                            }
                            else -> {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                                next()
                            }
                        }
                    }
                    NexaAutoStep.WAIT_TEXT -> {
                        val root = rootInActiveWindow
                        val found = root != null && findAnyNode(root, step) != null
                        if (found) next() else retryOrFail(
                            "Não vi “${step.labels.firstOrNull().orEmpty()}” " +
                                "na tela do ${plan.appLabel}."
                        )
                    }
                    NexaAutoStep.FIRST_YOUTUBE_RESULT -> {
                        if (clickFirstYoutubeResultNow()) {
                            next()
                        } else {
                            retryOrFail(
                                "Não achei um resultado de vídeo visível " +
                                    "na busca do YouTube."
                            )
                        }
                    }
                    else -> fail("Passo de automação desconhecido: ${step.kind}.")
                }
            } catch (e: Exception) {
                fail(
                    "Não consegui ${step.description} no ${plan.appLabel} " +
                        "(${e.message ?: "erro"})."
                )
            }
        }
        attempt()
    }

    private fun waitForPackage(
        pkg: String,
        step: NexaAutoStep,
        generation: Int,
        onDone: (Boolean) -> Unit
    ) {
        val startedAt = System.currentTimeMillis()
        fun poll() {
            if (generation != autoGeneration) {
                onDone(false)
                return
            }
            val current = try {
                rootInActiveWindow?.packageName?.toString()
            } catch (_: Exception) {
                null
            }
            when {
                current == pkg -> onDone(true)
                System.currentTimeMillis() - startedAt < step.timeoutMs ->
                    mainHandler.postDelayed({ poll() }, 350L)
                else -> onDone(false)
            }
        }
        poll()
    }

    /** Pontuação do casamento rótulo/id; menor é melhor, null não casa. */
    private fun matchScore(
        node: AccessibilityNodeInfo,
        step: NexaAutoStep
    ): Int? {
        val idSuffix = node.viewIdResourceName
            ?.substringAfterLast('/')?.lowercase()
        if (idSuffix != null && idSuffix in step.ids) return 0
        val label = nodeLabel(node)
        if (label.isBlank()) return null
        var best: Int? = null
        for (wanted in step.labels) {
            val score = when {
                label == wanted -> 1
                label.startsWith("$wanted ") -> 2
                label.contains(" $wanted ") || label.endsWith(" $wanted") -> 3
                else -> null
            }
            if (score != null && (best == null || score < best)) best = score
        }
        return best
    }

    private fun findClickable(
        root: AccessibilityNodeInfo,
        step: NexaAutoStep
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        collectNodes(root) { node ->
            val score = matchScore(node, step)
            if (score != null && score < bestScore) {
                // Campo editável com o texto procurado não é o botão
                // (ex.: busca já digitada); só vale por id exato.
                if (node.isEditable && score > 0) return@collectNodes
                val clickable = clickableSelfOrParent(node)
                if (clickable != null) {
                    best = clickable
                    bestScore = score
                }
            }
        }
        return best
    }

    private fun findAnyNode(
        root: AccessibilityNodeInfo,
        step: NexaAutoStep
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        collectNodes(root) { node ->
            val score = matchScore(node, step)
            if (score != null && score < bestScore) {
                best = node
                bestScore = score
            }
        }
        return best
    }

    private fun findEditable(
        root: AccessibilityNodeInfo,
        step: NexaAutoStep
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        var firstEditable: AccessibilityNodeInfo? = null
        collectNodes(root) { node ->
            val editable = node.isEditable ||
                node.className?.toString()?.endsWith("EditText") == true
            if (!editable) return@collectNodes
            if (firstEditable == null) firstEditable = node
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
            } else {
                null
            }
            val label = CommandParser.normalize(
                listOfNotNull(
                    node.text?.toString(),
                    node.contentDescription?.toString(),
                    hint
                ).joinToString(" ")
            )
            val idSuffix = node.viewIdResourceName
                ?.substringAfterLast('/')?.lowercase()
            val score = when {
                idSuffix != null && idSuffix in step.ids -> 0
                step.labels.any { label == it } -> 1
                step.labels.any { label.startsWith(it) } -> 2
                node.isFocused -> 3
                else -> null
            }
            if (score != null && score < bestScore) {
                best = node
                bestScore = score
            }
        }
        // Sem casamento de nome, o primeiro campo da tela de busca/editor
        // é o destino natural da digitação.
        return best ?: firstEditable
    }

    private fun typeInto(field: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    text
                )
            }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Rola a tela para baixo procurando elemento (automação): gesto
     * de 55% dentro do maior nó rolável da janela do app de baixo,
     * sem escalada para não pular por cima do alvo. Antes pegava o
     * primeiro nó rolável da janela ativa e ACTION_SCROLL_FORWARD,
     * que no feed do YouTube avança só um item.
     */
    private fun scrollScreenForward() {
        try {
            scrollOnceVerified(
                forward = true, fraction = 0.55f, escalate = false
            ) { }
        } catch (_: Exception) {
            // Sem rolagem, o passo falha pelo timeout com motivo honesto.
        }
    }

    // ------------------------------------------- gravar caminho (ensinar)

    private var recordingName: String? = null
    private var recordingPackage: String? = null
    private val recordingSteps = mutableListOf<NexaAutoStep>()
    private var lastRecordedKey: String? = null
    private var lastRecordedAt = 0L

    fun isRecordingPath(): Boolean = recordingName != null

    fun startRecordingPath(name: String): Boolean {
        if (recordingName != null || autoRunning) return false
        recordingName = name
        recordingPackage = null
        recordingSteps.clear()
        lastRecordedKey = null
        showAutomationNotification("Gravando caminho “$name”", recording = true)
        return true
    }

    /** Para a gravação e devolve o caminho (null se não estava gravando). */
    fun stopRecordingPath(): NexaRecordedPath? {
        val name = recordingName ?: return null
        val path = NexaRecordedPath(
            name = name,
            packageName = recordingPackage.orEmpty(),
            steps = recordingSteps.toList(),
            createdAt = System.currentTimeMillis()
        )
        recordingName = null
        recordingPackage = null
        recordingSteps.clear()
        cancelAutomationNotification()
        return path
    }

    /**
     * Observa cliques durante a gravação explícita. Guarda só o rótulo/id
     * do elemento tocado e o pacote — nunca texto digitado nem conteúdo
     * da tela. Toques no próprio Nexa são ignorados.
     */
    private fun observeRecordedClick(event: AccessibilityEvent) {
        val name = recordingName ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val node = try {
            event.source
        } catch (_: Exception) {
            null
        } ?: return
        val label = nodeLabel(node)
        val idSuffix = node.viewIdResourceName
            ?.substringAfterLast('/')?.lowercase()
        if (label.isBlank() && idSuffix.isNullOrBlank()) return
        val key = "$pkg|$label|$idSuffix"
        val now = System.currentTimeMillis()
        if (key == lastRecordedKey && now - lastRecordedAt < 900L) return
        lastRecordedKey = key
        lastRecordedAt = now
        if (recordingPackage == null) recordingPackage = pkg
        // Caminho é de um app só: toque em outro app não entra.
        if (pkg != recordingPackage) return
        if (recordingSteps.size >= 40) return
        recordingSteps.add(
            NexaAutoStep(
                kind = NexaAutoStep.CLICK,
                labels = if (label.isNotBlank()) listOf(label) else emptyList(),
                ids = if (!idSuffix.isNullOrBlank()) listOf(idSuffix) else emptyList(),
                description = "tocar em “${label.ifBlank { idSuffix.orEmpty() }}” " +
                    "no caminho “$name”",
                scroll = true
            )
        )
    }

    // --------------------------------------- notificação de progresso

    private fun showAutomationNotification(title: String, recording: Boolean) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        AUTOMATION_CHANNEL_ID,
                        "Automações do Nexa",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
            val actionIntent = Intent(
                this, NexaAutomationCancelReceiver::class.java
            ).apply {
                action = if (recording) {
                    NexaAutomationCancelReceiver.ACTION_STOP_RECORDING
                } else {
                    NexaAutomationCancelReceiver.ACTION_CANCEL
                }
            }
            val pending = PendingIntent.getBroadcast(
                this, if (recording) 2 else 1, actionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, AUTOMATION_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Nexa")
                .setContentText(title)
                .setOngoing(true)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    if (recording) "Parar gravação" else "Cancelar",
                    pending
                )
                .build()
            manager.notify(AUTOMATION_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Sem notificação, cancelar por voz continua valendo.
        }
    }

    private fun cancelAutomationNotification() {
        try {
            getSystemService(NotificationManager::class.java)
                ?.cancel(AUTOMATION_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Nada a fazer.
        }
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
        onResult(clickFirstYoutubeResultNow())
    }

    /** Uma tentativa de tocar no primeiro resultado visível do YouTube. */
    private fun clickFirstYoutubeResultNow(): Boolean {
        return try {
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
    }

    private fun clickNodeWithLabel(
        root: AccessibilityNodeInfo,
        alternatives: List<String>
    ): Boolean {
        // Melhor casamento vence: exato antes de começo, começo antes
        // de conter — "parar" toca no Parar, não em "parar gravação".
        var found: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        collectNodes(root) { node ->
            if (!node.isVisibleToUser) return@collectNodes
            val label = nodeLabel(node)
            if (label.isBlank()) return@collectNodes
            var score: Int? = null
            for (wanted in alternatives) {
                val candidate = when {
                    label == wanted -> 0
                    label.startsWith("$wanted ") -> 1
                    label.contains(" $wanted ") ||
                        label.endsWith(" $wanted") -> 2
                    label.contains(wanted) -> 3
                    else -> null
                }
                if (candidate != null && (score == null || candidate < score)) {
                    score = candidate
                }
            }
            if (score != null && score < bestScore) {
                val clickable = clickableSelfOrParent(node)
                if (clickable != null) {
                    found = clickable
                    bestScore = score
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

/**
 * Botões da notificação de automação: cancelar a tarefa em andamento ou
 * parar a gravação de caminho, sem precisar abrir o Nexa.
 */
class NexaAutomationCancelReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CANCEL = "com.nexus.nexa.CANCEL_AUTOMATION"
        const val ACTION_STOP_RECORDING = "com.nexus.nexa.STOP_RECORDING"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val service = NexaAccessibilityService.instance() ?: return
        when (intent.action) {
            ACTION_CANCEL -> {
                val stoppedScroll = service.stopAutoScroll()
                if (service.cancelAutomation() || stoppedScroll) {
                    NexaSpeechOutput.init(context)
                    NexaSpeechOutput.speak(
                        if (stoppedScroll) "Auto rolagem parada."
                        else "Automação cancelada."
                    )
                }
            }
            ACTION_STOP_RECORDING -> {
                val path = service.stopRecordingPath() ?: return
                NexaSpeechOutput.init(context)
                if (path.steps.isEmpty() || path.packageName.isBlank()) {
                    NexaSpeechOutput.speak(
                        "Gravação encerrada sem nenhum toque válido; " +
                            "não guardei o caminho “${path.name}”."
                    )
                } else {
                    val paths = NexaRecordedPathStore.load(context)
                        .filter {
                            CommandParser.normalize(it.name) !=
                                CommandParser.normalize(path.name)
                        } + path
                    NexaRecordedPathStore.save(context, paths)
                    NexaSpeechOutput.speak(
                        "Caminho “${path.name}” guardado com " +
                            "${path.steps.size} toques. Diga “executa o " +
                            "caminho ${path.name}” quando quiser."
                    )
                }
            }
        }
    }
}
