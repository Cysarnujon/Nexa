package com.nexus.nexa

import android.content.Context
import com.nexus.nexa.NexaAppTask

/**
 * Callbacks que o [NexaCommandExecutor] precisa para executar comandos
 * que dependem do Android (Activity, Context, SharedPreferences, etc.).
 *
 * A MainActivity implementa essa interface e delega para os métodos privados
 * que já existem. Assim o [NexaCommandExecutor] fica sem dependência direta
 * do Android — fácil de testar unitariamente.
 */
interface CommandExecutorCallbacks {

    /** Contexto do aplicativo (para SharedPreferences, memory store, etc.). */
    val context: Context

    /** Nome do pacote do app. */
    val packageName: String

    // ========================================================================
    // TV
    // ========================================================================

    /** Executa um comando de TV (delegado para [NexaTvController]). */
    fun executeTvCommand(command: NexaCommand)

    // ========================================================================
    // Telefone / mídia / sistema
    // ========================================================================

    fun phoneVolume(command: NexaCommand.PhoneVolume)
    fun phoneMute()
    fun setFlashlight(turnOn: Boolean)
    fun setBrightness(command: NexaCommand.Brightness)
    fun respond(text: String, speakText: String? = null, record: Boolean = true, heard: String = "")
    fun batteryText(): String
    fun openSettingsScreen(screen: String?)
    fun setRingerMode(mode: String?)
    fun listApps()
    fun uninstallApp(name: String)
    fun requestContact(name: String, type: String, message: String?)
    fun mediaControl(action: String)
    fun globalAction(action: String)
    fun readNotifications()
    fun clearNotifications()
    fun openLatestNotification()
    fun darkMode(enabled: Boolean)
    fun openFiles()
    fun storageText(): String
    fun openMaps(query: String?)
    fun routeTo(destination: String)
    fun requestCurrentLocation()
    fun deviceInfoText(): String
    fun sensorsText(): String
    fun openAppByName(name: String)
    fun requestCallContact(name: String)
    fun setAlarm(hour: Int, minute: Int, label: String?)
    fun setTimer(seconds: Int, label: String?)
    fun webSearch(query: String)
    fun youtubeSearch(query: String)
    fun youtubeAction(command: NexaCommand.YoutubeAction)

    // ========================================================================
    // Rotinas
    // ========================================================================

    /** Lista de rotinas salvas (para busca por nome falado). */
    val routines: List<NexaRoutine>

    fun runRoutine(routine: NexaRoutine, depth: Int = 0, onDone: ((List<String>) -> Unit)? = null)
    fun scheduleRoutineByVoice(command: NexaCommand.ScheduleRoutine)

    // ========================================================================
    // Música
    // ========================================================================

    fun playMusic(query: String)
    fun listMusic()

    // ========================================================================
    // Memória
    // ========================================================================

    fun remember(command: NexaCommand.Remember)
    fun continueLast()
    fun forgetMemory(query: String?)
    fun learnCommand(phrase: String, actionPhrase: String)
    fun renderMemory()

    // ========================================================================
    // Voz / IA / automação / tela
    // ========================================================================

    fun voiceControl(action: String)
    fun openSite(address: String)
    fun closeApp()
    fun confirmPending(confirmed: Boolean)
    fun contextRef(action: String)
    fun askAi(prompt: String, explicit: Boolean, original: String?)
    fun appAutomation(task: NexaCommand.AppAutomation.Task, raw: String)
    fun screenControl(command: NexaCommand.ScreenControl)

    // ========================================================================
    // Perguntas gerais / ajuda / desconhecido
    // ========================================================================

    fun whatTimeText(): String
    fun whatDateText(): String
    fun whatDayText(): String
    fun helpText(): String
    fun registerUnknown(phrase: String)
    fun answerGeneralQuestion(command: NexaCommand.GeneralQuestion)

    // ========================================================================
    // IA
    // ========================================================================

    /** Verifica se deve chamar a IA para uma frase não entendida. */
    fun shouldCallAi(
        enabled: Boolean,
        hasKey: Boolean,
        parserUnderstood: Boolean,
        explicit: Boolean,
        phrase: String
    ): Boolean

    /** Verifica se a frase parece sensível (não enviar para IA). */
    fun looksSensitive(phrase: String): Boolean
}
