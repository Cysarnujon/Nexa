package com.nexus.nexa

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Serviço de Acessibilidade opcional do Nexa (fase seguinte).
 *
 * O que ele faz, e só isso:
 * 1. Segurar volume + ou − por ~600 ms (tela ligada, qualquer app) abre o
 *    Nexa já ouvindo. Toque curto NÃO é engolido: o evento passa para o
 *    sistema e o volume ajusta normalmente. Se segurar, os eventos de
 *    repetição são engolidos para o volume não ficar subindo/descendo.
 * 2. Executa ações globais pedidas por voz (voltar, home, recentes,
 *    notificações, configurações rápidas, captura de tela, bloquear,
 *    dividir tela) via [performGlobalAction].
 *
 * O que ele NÃO faz: não lê o conteúdo da tela
 * (`canRetrieveWindowContent=false` na configuração), não grava nada.
 *
 * Limitação honesta: com a tela apagada o Android não entrega teclas de
 * volume a aplicativo comum (nem com acessibilidade), então segurar volume
 * só acorda o Nexa com a tela ligada.
 */
class NexaAccessibilityService : AccessibilityService() {

    companion object {
        /** Tempo segurando volume para acordar o Nexa. */
        const val HOLD_MS = 600L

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
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Estado da tecla de volume segurada.
    private var heldKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var holdTriggered = false
    private var holdRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        // Garante a filtragem de teclas mesmo se o XML for alterado:
        // sem FLAG_REQUEST_FILTER_KEY_EVENTS o onKeyEvent não é chamado.
        try {
            serviceInfo?.let { info ->
                info.flags = info.flags or
                    AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                serviceInfo = info
            }
        } catch (_: Exception) {
            // Se o aparelho recusar, o XML já pede a flag; ações globais
            // continuam funcionando, só o segurar-volume pode falhar.
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearInstance()
        cancelHold()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        cancelHold()
        super.onDestroy()
    }

    private fun clearInstance() {
        if (instanceRef?.get() === this) instanceRef = null
    }

    /** Não lemos a tela: eventos de acessibilidade são ignorados. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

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
                    heldKeyCode = event.keyCode
                    holdTriggered = false
                    scheduleHold(event.keyCode)
                    false
                } else {
                    // Repetição de tecla segurada: engolir para o volume
                    // não ficar repetindo enquanto o Fernando segura.
                    // (Segurar vira o gesto de acordar o Nexa.)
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
                wakeNexa()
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

    /** Abre o Nexa já ouvindo (mesmo caminho do widget/tile). */
    private fun wakeNexa() {
        vibrateShort()
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(MainActivity.EXTRA_LISTEN, true)
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Alguns aparelhos restringem abrir tela de serviço em segundo
            // plano; nesse caso o widget/tile continuam sendo o caminho.
        }
    }

    private fun vibrateShort() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                    ?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(60)
                }
            }
        } catch (_: Exception) {
            // Vibração é só confirmação do gesto; sem ela, segue o jogo.
        }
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
}
