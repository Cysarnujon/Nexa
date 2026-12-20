package com.nexus.nexa

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * BroadcastReceiver que cancela automações e paradas de gravação via
 * intent explícita. É disparado por ações do sistema ou por outros
 * componentes do Nexa.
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
                    NexaTtsManager.init(context)
                    NexaTtsManager.speak(
                        if (stoppedScroll) "Auto rolagem parada."
                        else "Automação cancelada."
                    )
                }
            }
            ACTION_STOP_RECORDING -> {
                val path = service.stopRecordingPath() ?: return
                NexaTtsManager.init(context)
                if (path.steps.isEmpty() || path.packageName.isBlank()) {
                    NexaTtsManager.speak(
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
                    NexaTtsManager.speak(
                        "Caminho “${path.name}” guardado com " +
                            "${path.steps.size} toques. Diga “executa o " +
                            "caminho ${path.name}” quando quiser."
                    )
                }
            }
        }
    }
}
