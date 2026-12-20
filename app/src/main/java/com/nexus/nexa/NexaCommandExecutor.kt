package com.nexus.nexa

/**
 * Executor de comandos do Nexa.
 *
 * Recebe um [NexaCommand] (resultado do [CommandParser.parse]) e o executa
 * delegando para os [CommandExecutorCallbacks]. Não tem dependência direta
 * do Android — fácil de testar unitariamente.
 *
 * Uso na MainActivity:
 *     val executor = NexaCommandExecutor(callbacks)
 *     executor.execute(CommandParser.parse(raw))
 */
class NexaCommandExecutor(private val callbacks: CommandExecutorCallbacks) {

    /** Executa um [NexaCommand]. Retorna true se o comando foi reconhecido e executado. */
    fun execute(command: NexaCommand): Boolean {
        when (command) {
            // ---- TV ---------------------------------------------------------
            is NexaCommand.TvPower,
            is NexaCommand.TvVolumeUp,
            is NexaCommand.TvVolumeDown,
            is NexaCommand.TvMute,
            is NexaCommand.TvVolumeSet,
            is NexaCommand.TvChannelUp,
            is NexaCommand.TvChannelDown,
            is NexaCommand.TvOpenApp,
            is NexaCommand.TvHome,
            is NexaCommand.TvBack,
            is NexaCommand.TvPause,
            is NexaCommand.TvPlay -> {
                callbacks.executeTvCommand(command)
                return true
            }

            // ---- Telefone / mídia / sistema --------------------------------
            is NexaCommand.PhoneVolume -> {
                callbacks.phoneVolume(command)
                return true
            }
            is NexaCommand.PhoneMute -> {
                callbacks.phoneMute()
                return true
            }
            is NexaCommand.Flashlight -> {
                callbacks.setFlashlight(command.turnOn ?: true)
                return true
            }
            is NexaCommand.Brightness -> {
                callbacks.setBrightness(command)
                return true
            }
            is NexaCommand.BatteryInfo -> {
                callbacks.respond(callbacks.batteryText())
                return true
            }
            is NexaCommand.OpenSettings -> {
                callbacks.openSettingsScreen(command.screen)
                return true
            }
            is NexaCommand.RingerMode -> {
                callbacks.setRingerMode(command.mode)
                return true
            }
            is NexaCommand.ListApps -> {
                callbacks.listApps()
                return true
            }
            is NexaCommand.UninstallApp -> {
                callbacks.uninstallApp(command.name)
                return true
            }
            is NexaCommand.SendSms -> {
                callbacks.requestContact(command.name, "sms", command.message)
                return true
            }
            is NexaCommand.SearchContact -> {
                callbacks.requestContact(command.name, "search", null)
                return true
            }
            is NexaCommand.MediaControl -> {
                callbacks.mediaControl(command.action)
                return true
            }
            is NexaCommand.GlobalAction -> {
                callbacks.globalAction(command.action)
                return true
            }
            is NexaCommand.ReadNotifications -> {
                callbacks.readNotifications()
                return true
            }
            is NexaCommand.ClearNotifications -> {
                callbacks.clearNotifications()
                return true
            }
            is NexaCommand.OpenLatestNotification -> {
                callbacks.openLatestNotification()
                return true
            }
            is NexaCommand.DarkMode -> {
                callbacks.darkMode(command.enabled ?: false)
                return true
            }
            is NexaCommand.OpenFiles -> {
                callbacks.openFiles()
                return true
            }
            is NexaCommand.StorageInfo -> {
                callbacks.respond(callbacks.storageText())
                return true
            }
            is NexaCommand.OpenMaps -> {
                callbacks.openMaps(command.query ?: "")
                return true
            }
            is NexaCommand.RouteTo -> {
                callbacks.routeTo(command.destination)
                return true
            }
            is NexaCommand.CurrentLocation -> {
                callbacks.requestCurrentLocation()
                return true
            }
            is NexaCommand.DeviceInfo -> {
                callbacks.respond(callbacks.deviceInfoText())
                return true
            }
            is NexaCommand.SensorsInfo -> {
                callbacks.respond(callbacks.sensorsText())
                return true
            }
            is NexaCommand.OpenApp -> {
                callbacks.openAppByName(command.name)
                return true
            }
            is NexaCommand.CallContact -> {
                callbacks.requestCallContact(command.name)
                return true
            }
            is NexaCommand.SetAlarm -> {
                callbacks.setAlarm(command.hour, command.minute, command.label)
                return true
            }
            is NexaCommand.SetTimer -> {
                callbacks.setTimer(command.seconds, command.label)
                return true
            }
            is NexaCommand.WebSearch -> {
                callbacks.webSearch(command.query)
                return true
            }
            is NexaCommand.YoutubeSearch -> {
                callbacks.youtubeSearch(command.query)
                return true
            }
            is NexaCommand.YoutubeAction -> {
                callbacks.youtubeAction(command)
                return true
            }

            // ---- Rotinas ---------------------------------------------------
            is NexaCommand.RunRoutine -> {
                val routine = callbacks.routines.find { it.spokenName.equals(command.name, ignoreCase = true) }
                if (routine != null) {
                    callbacks.runRoutine(routine)
                } else {
                    callbacks.respond(
                        "Não achei a rotina “${command.name}”. Crie ou confira " +
                            "na aba Rotinas."
                    )
                }
                return true
            }
            is NexaCommand.ScheduleRoutine -> {
                callbacks.scheduleRoutineByVoice(command)
                return true
            }

            // ---- Música ----------------------------------------------------
            is NexaCommand.PlayMusic -> {
                callbacks.playMusic(command.query ?: "")
                return true
            }
            is NexaCommand.ListMusic -> {
                callbacks.listMusic()
                return true
            }

            // ---- Memória ---------------------------------------------------
            is NexaCommand.Remember -> {
                callbacks.remember(command)
                return true
            }
            is NexaCommand.RecallMemory -> {
                callbacks.respond(NexaMemoryStore.summaryText(callbacks.context))
                return true
            }
            is NexaCommand.YesterdayConversation -> {
                callbacks.respond(NexaMemoryStore.yesterdayText(callbacks.context))
                return true
            }
            is NexaCommand.ContinueLast -> {
                callbacks.continueLast()
                return true
            }
            is NexaCommand.ForgetMemory -> {
                callbacks.forgetMemory(command.query)
                return true
            }
            is NexaCommand.MemoryToggle -> {
                NexaMemoryStore.setEnabled(callbacks.context, command.enabled)
                callbacks.respond(
                    if (command.enabled)
                        "Memória ligada. Vou guardar o que você pedir e o contexto da conversa, " +
                            "só neste aparelho."
                    else
                        "Memória desligada. Não vou guardar nada novo; o que já existe continua " +
                            "na aba Memória até você apagar."
                )
                callbacks.renderMemory()
                return true
            }
            is NexaCommand.LearnCommand -> {
                callbacks.learnCommand(command.phrase, command.actionPhrase)
                return true
            }

            // ---- Voz / IA / automação / tela ------------------------------
            is NexaCommand.VoiceControl -> {
                callbacks.voiceControl(command.action)
                return true
            }
            is NexaCommand.OpenSite -> {
                callbacks.openSite(command.address)
                return true
            }
            is NexaCommand.WhatsAppMessage -> {
                callbacks.requestContact(command.name, "whatsapp", command.message)
                return true
            }
            is NexaCommand.CloseApp -> {
                callbacks.closeApp()
                return true
            }
            is NexaCommand.ConfirmPending -> {
                callbacks.confirmPending(command.confirmed)
                return true
            }
            is NexaCommand.ContextRef -> {
                callbacks.contextRef(command.action)
                return true
            }
            is NexaCommand.Calculator -> {
                callbacks.respond(NexaQuestions.calculatorAnswer(command))
                return true
            }
            is NexaCommand.UnitConversion -> {
                callbacks.respond(NexaQuestions.conversionAnswer(command))
                return true
            }
            is NexaCommand.GeneralQuestion -> {
                callbacks.answerGeneralQuestion(command)
                return true
            }
            is NexaCommand.AskAi -> {
                callbacks.askAi(command.prompt, explicit = true, original = null)
                return true
            }
            is NexaCommand.AppAutomation -> {
                callbacks.appAutomation(command.task, "")
                return true
            }
            is NexaCommand.ScreenControl -> {
                callbacks.screenControl(command)
                return true
            }

            // ---- Informações simples --------------------------------------
            is NexaCommand.WhatTime -> {
                callbacks.respond(callbacks.whatTimeText())
                return true
            }
            is NexaCommand.WhatDate -> {
                callbacks.respond(callbacks.whatDateText())
                return true
            }
            is NexaCommand.WhatDay -> {
                callbacks.respond(callbacks.whatDayText())
                return true
            }
            is NexaCommand.Help -> {
                callbacks.respond(
                    callbacks.helpText(),
                    speakText = "Eu controlo a TV e o celular: lanterna, volume, brilho, bateria, " +
                        "aplicativos, contatos, alarme, timer, mídia, mapas e pesquisas. " +
                        "A lista completa está na biblioteca de comandos, no menu lateral."
                )
                return true
            }

            // ---- Desconhecido ---------------------------------------------
            is NexaCommand.Unknown -> {
                val phrase = command.original.ifBlank { "" }
                // Rotina própria pelo nome falado ("cheguei em casa").
                val routine = callbacks.routines.find {
                    it.spokenName.equals(phrase, ignoreCase = true)
                }
                if (routine != null) {
                    callbacks.runRoutine(routine)
                    return true
                }
                // Reserva de IA: só aqui, no que a regra não entendeu.
                if (callbacks.shouldCallAi(
                        enabled = NexaAiStore.isEnabled(callbacks.context),
                        hasKey = NexaAiStore.hasKey(
                            callbacks.context,
                            NexaAiStore.activeProvider(callbacks.context)
                        ),
                        parserUnderstood = false,
                        explicit = false,
                        phrase = phrase
                    ) && !callbacks.looksSensitive(phrase)
                ) {
                    callbacks.askAi(phrase, explicit = false, original = null)
                    return true
                }
                callbacks.registerUnknown(phrase)
                callbacks.respond(
                    "Ainda não sei fazer isso. Tente algo como “liga a TV”, " +
                        "“abre o WhatsApp”, “alarme para as 7” ou diga “ajuda” " +
                        "para ver o que eu sei. Guardei a frase na lista de não entendidas."
                )
                return true
            }
        }
    }
}
