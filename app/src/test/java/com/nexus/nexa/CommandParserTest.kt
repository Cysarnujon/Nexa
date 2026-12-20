package com.nexus.nexa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CommandParserTest {

    private fun parse(raw: String) = CommandParser.parse(raw)

    private fun assertUnknown(raw: String) {
        val result = parse(raw)
        assertTrue("esperava Unknown para '$raw', veio $result", result is NexaCommand.Unknown)
        assertEquals(raw, (result as NexaCommand.Unknown).original)
    }

    // ------------------------------------------------------------- normalize

    @Test
    fun normalizeRemoveAcentosPontuacaoECaixa() {
        assertEquals("voce pode ligar a tv", CommandParser.normalize("  Você pode LIGAR a TV?! "))
        assertEquals("7 30", CommandParser.normalize("7:30"))
        assertEquals("prime video", CommandParser.normalize("prime-video"))
        assertEquals("configuracoes", CommandParser.normalize("Configurações"))
        assertEquals("", CommandParser.normalize("   ...  "))
    }

    // ---------------------------------------------------------------- prefixos

    @Test
    fun prefixosOpcionais() {
        val esperado = NexaCommand.TvPower(true)
        assertEquals(esperado, parse("Nexa, liga a TV!"))
        assertEquals(esperado, parse("por favor, liga a tv"))
        assertEquals(esperado, parse("liga a tv, por favor"))
        assertEquals(esperado, parse("você pode ligar a tv?"))
        assertEquals(esperado, parse("quero que você ligue a tv"))
        assertEquals(NexaCommand.OpenApp("whatsapp"), parse("nexa por favor abre o whatsapp"))
        assertEquals(NexaCommand.CallContact("mae"), parse("você pode ligar pra mãe?"))
        assertEquals(NexaCommand.WebSearch("receita de bolo"), parse("quero que você pesquise receita de bolo"))
    }

    // ---------------------------------------------------------------- TV power

    @Test
    fun tvPower() {
        assertEquals(NexaCommand.TvPower(true), parse("liga a tv"))
        assertEquals(NexaCommand.TvPower(true), parse("LIGA A TELEVISÃO"))
        assertEquals(NexaCommand.TvPower(true), parse("liga pra tv"))
        assertEquals(NexaCommand.TvPower(true), parse("acende a tv"))
        assertEquals(NexaCommand.TvPower(false), parse("desliga a tv"))
        assertEquals(NexaCommand.TvPower(false), parse("desliga a televisão"))
        assertEquals(NexaCommand.TvPower(false), parse("você pode desligar a tv"))
        assertEquals(NexaCommand.TvPower(null), parse("liga ou desliga a tv"))
        assertEquals(NexaCommand.TvPower(null), parse("alterna a tv"))
    }

    @Test
    fun ligaDesligaSozinhosSaoAmbiguos() {
        assertUnknown("liga")
        assertUnknown("desliga")
        assertUnknown("liga a luz")
        assertUnknown("desliga o ventilador")
        assertUnknown("abre a tv")
    }

    // ---------------------------------------------------------------- volume

    @Test
    fun volumeSobeEDesce() {
        assertEquals(NexaCommand.TvVolumeUp(1), parse("aumenta o volume"))
        assertEquals(NexaCommand.TvVolumeUp(1), parse("aumenta o volume da tv"))
        assertEquals(NexaCommand.TvVolumeUp(1), parse("volume pra cima"))
        assertEquals(NexaCommand.TvVolumeUp(1), parse("sobe o volume"))
        assertEquals(NexaCommand.TvVolumeUp(5), parse("aumenta o volume em 5"))
        assertEquals(NexaCommand.TvVolumeUp(5), parse("aumenta o volume em cinco"))
        assertEquals(NexaCommand.TvVolumeDown(1), parse("abaixa o volume"))
        assertEquals(NexaCommand.TvVolumeDown(1), parse("diminui o volume da tv"))
        assertEquals(NexaCommand.TvVolumeDown(1), parse("volume pra baixo"))
        assertEquals(NexaCommand.TvVolumeDown(3), parse("abaixa o volume em três"))
        assertEquals(NexaCommand.TvVolumeUp(1), parse("quero que você aumente o volume"))
    }

    @Test
    fun volumeDefinirEMudo() {
        assertEquals(NexaCommand.TvVolumeSet(30), parse("volume 30"))
        assertEquals(NexaCommand.TvVolumeSet(20), parse("põe o volume em 20"))
        assertEquals(NexaCommand.TvVolumeSet(20), parse("coloca o volume da tv no 20"))
        assertEquals(NexaCommand.TvVolumeSet(25), parse("volume vinte e cinco"))
        assertEquals(NexaCommand.TvVolumeSet(30), parse("aumenta o volume pra 30"))
        assertEquals(NexaCommand.TvVolumeSet(100), parse("volume no máximo"))
        assertEquals(NexaCommand.TvVolumeSet(0), parse("volume zero"))
        assertUnknown("volume 150")
        assertUnknown("volume")
        assertEquals(NexaCommand.TvMute, parse("mudo"))
        assertEquals(NexaCommand.TvMute, parse("coloca a tv no mudo"))
        assertEquals(NexaCommand.TvMute, parse("silencia a tv"))
        assertEquals(NexaCommand.TvMute, parse("tira do mudo"))
    }

    // ----------------------------------------------------------------- canal

    @Test
    fun canal() {
        assertEquals(NexaCommand.TvChannelUp(1), parse("canal pra cima"))
        assertEquals(NexaCommand.TvChannelUp(1), parse("próximo canal"))
        assertEquals(NexaCommand.TvChannelUp(1), parse("sobe o canal"))
        assertEquals(NexaCommand.TvChannelUp(3), parse("sobe 3 canais"))
        assertEquals(NexaCommand.TvChannelDown(1), parse("canal pra baixo"))
        assertEquals(NexaCommand.TvChannelDown(1), parse("canal anterior"))
        assertEquals(NexaCommand.TvChannelDown(1), parse("volta o canal"))
        assertUnknown("canal 5")
        assertUnknown("põe no canal 5")
        assertUnknown("troca de canal")
    }

    // ------------------------------------------------------------- app na TV

    @Test
    fun appNaTv() {
        assertEquals(NexaCommand.TvOpenApp("netflix"), parse("abre a netflix na tv"))
        assertEquals(NexaCommand.TvOpenApp("netflix"), parse("põe netflix na tv"))
        assertEquals(NexaCommand.TvOpenApp("netflix"), parse("netflix na tv"))
        assertEquals(NexaCommand.TvOpenApp("youtube"), parse("abre o youtube na tv"))
        assertEquals(NexaCommand.TvOpenApp("youtube"), parse("coloca o youtube na televisão"))
        assertEquals(NexaCommand.TvOpenApp("prime"), parse("abre o prime video na tv"))
        assertEquals(NexaCommand.TvOpenApp("prime"), parse("põe amazon na tv"))
        assertEquals(NexaCommand.TvOpenApp("prime"), parse("prime na tv"))
        assertUnknown("abre o spotify na tv")
    }

    @Test
    fun homeVoltarPausaPlay() {
        assertEquals(NexaCommand.TvHome, parse("home da tv"))
        assertEquals(NexaCommand.TvHome, parse("vai pra tela inicial da tv"))
        assertEquals(NexaCommand.TvBack, parse("volta na tv"))
        assertEquals(NexaCommand.TvPause, parse("pausa a tv"))
        assertEquals(NexaCommand.TvPause, parse("pausa"))
        assertEquals(NexaCommand.TvPlay, parse("continua"))
        assertEquals(NexaCommand.TvPlay, parse("dá play"))
        assertEquals(NexaCommand.TvPlay, parse("retoma"))
        assertEquals(NexaCommand.TvPlay, parse("continua a tv"))
        // Sem "tv", volta/home são do celular (acessibilidade).
        assertEquals(NexaCommand.GlobalAction("back"), parse("volta"))
        assertEquals(NexaCommand.GlobalAction("home"), parse("home"))
    }

    // ------------------------------------------------------------- abrir app

    @Test
    fun abrirAppNoCelular() {
        assertEquals(NexaCommand.OpenApp("whatsapp"), parse("abre o whatsapp"))
        assertEquals(NexaCommand.OpenApp("camera"), parse("abrir câmera"))
        assertEquals(NexaCommand.OpenApp("configuracoes"), parse("abre as configurações"))
        assertEquals(NexaYoutube.OPEN, (parse("abre o youtube") as NexaCommand.YoutubeAction).action)
        assertEquals(NexaCommand.OpenApp("instagram"), parse("abre o instagram"))
        assertEquals(NexaCommand.OpenApp("netflix"), parse("abre a netflix"))
        assertEquals(NexaCommand.OpenApp("google maps"), parse("abre o google maps"))
        assertEquals(NexaCommand.OpenApp("whatsapp"), parse("você pode abrir o whatsapp"))
        assertUnknown("abre")
        assertUnknown("abre o")
    }

    // ----------------------------------------------------------------- ligar

    @Test
    fun ligarParaContato() {
        assertEquals(NexaCommand.CallContact("mae"), parse("liga pra mãe"))
        assertEquals(NexaCommand.CallContact("joao"), parse("liga para o João"))
        assertEquals(NexaCommand.CallContact("maria silva"), parse("telefonar para Maria Silva"))
        assertEquals(NexaCommand.CallContact("pai"), parse("liga pro meu pai"))
        assertEquals(NexaCommand.CallContact("mae"), parse("quero que você ligue pra minha mãe"))
        // "liga a tv"/"liga pra tv" são TV, nunca contato.
        assertEquals(NexaCommand.TvPower(true), parse("liga a tv"))
        assertEquals(NexaCommand.TvPower(true), parse("liga pra tv"))
    }

    // ---------------------------------------------------------------- alarme

    @Test
    fun alarme() {
        assertEquals(NexaCommand.SetAlarm(7, 0, null), parse("alarme pras 7"))
        assertEquals(NexaCommand.SetAlarm(6, 30, null), parse("me acorda às 6 e meia"))
        assertEquals(NexaCommand.SetAlarm(7, 30, null), parse("despertador para 7:30"))
        assertEquals(NexaCommand.SetAlarm(19, 0, null), parse("alarme às 19 horas"))
        assertEquals(NexaCommand.SetAlarm(5, 0, null), parse("me acorda amanhã às 5"))
        assertEquals(NexaCommand.SetAlarm(7, 0, null), parse("alarme pras sete"))
        assertEquals(NexaCommand.SetAlarm(7, 30, null), parse("alarme pras sete e meia"))
        assertEquals(NexaCommand.SetAlarm(6, 15, null), parse("me acorda às seis e quinze"))
        assertEquals(NexaCommand.SetAlarm(19, 0, null), parse("alarme pras 7 da noite"))
        assertEquals(NexaCommand.SetAlarm(12, 0, null), parse("alarme ao meio-dia"))
        assertEquals(NexaCommand.SetAlarm(0, 0, null), parse("alarme à meia-noite"))
        assertEquals(NexaCommand.SetAlarm(7, 30, null), parse("cria um alarme pras 7h30"))
        assertEquals(NexaCommand.SetAlarm(7, 0, "academia"), parse("alarme pras 7 para academia"))
        assertEquals(NexaCommand.SetAlarm(7, 0, "academia"), parse("alarme de academia pras 7"))
    }

    @Test
    fun alarmeInvalido() {
        assertUnknown("alarme pras 25")
        assertUnknown("alarme pras 7 e 75")
        assertUnknown("alarme")
        assertUnknown("me acorda")
        // "abre o alarme" é abrir app, não criar alarme.
        assertEquals(NexaCommand.OpenApp("alarme"), parse("abre o alarme"))
    }

    // ----------------------------------------------------------------- timer

    @Test
    fun timer() {
        assertEquals(NexaCommand.SetTimer(600, null), parse("timer de 10 minutos"))
        assertEquals(NexaCommand.SetTimer(3600, null), parse("temporizador de 1 hora"))
        assertEquals(NexaCommand.SetTimer(300, null), parse("me avisa em 5 minutos"))
        assertEquals(NexaCommand.SetTimer(30, null), parse("contagem de 30 segundos"))
        assertEquals(NexaCommand.SetTimer(600, null), parse("timer de dez minutos"))
        assertEquals(NexaCommand.SetTimer(3600, null), parse("timer de uma hora"))
        assertEquals(NexaCommand.SetTimer(1800, null), parse("timer de meia hora"))
        assertEquals(NexaCommand.SetTimer(5400, null), parse("timer de 1 hora e meia"))
        assertEquals(NexaCommand.SetTimer(5400, null), parse("temporizador de 1 hora e 30 minutos"))
        assertEquals(NexaCommand.SetTimer(90, null), parse("timer de um minuto e meio"))
        assertEquals(NexaCommand.SetTimer(600, "tirar o bolo"), parse("me avisa em 10 minutos para tirar o bolo"))
        // "me acorda em X" é timer, não alarme.
        assertEquals(NexaCommand.SetTimer(600, null), parse("me acorda em 10 minutos"))
    }

    @Test
    fun timerInvalido() {
        assertUnknown("timer de 10")
        assertUnknown("timer")
        assertUnknown("timer de 0 minutos")
    }

    // ----------------------------------------------------------------- busca

    @Test
    fun buscaWebEYoutube() {
        assertEquals(NexaCommand.WebSearch("receita de bolo"), parse("pesquisa receita de bolo"))
        assertEquals(NexaCommand.WebSearch("gatos"), parse("procura por gatos"))
        assertEquals(NexaCommand.WebSearch("clima amanha"), parse("busca no google por clima amanhã"))
        assertEquals(NexaCommand.WebSearch("receita de bolo"), parse("pesquisa por receita de bolo"))
        assertEquals(NexaCommand.YoutubeSearch("lofi"), parse("procura no youtube por lofi"))
        assertEquals(NexaCommand.YoutubeSearch("receita"), parse("pesquisa no youtube receita"))
        assertEquals(NexaCommand.YoutubeSearch("gatos engracados"), parse("procura gatos engraçados no youtube"))
        assertUnknown("pesquisa")
        assertUnknown("pesquisa no youtube")
    }

    // ---------------------------------------------------------- hora/data/dia

    @Test
    fun horaDataDiaAjuda() {
        assertEquals(NexaCommand.WhatTime, parse("que horas são?"))
        assertEquals(NexaCommand.WhatTime, parse("nexa, que horas são"))
        assertEquals(NexaCommand.WhatDate, parse("que dia é hoje"))
        assertEquals(NexaCommand.WhatDate, parse("qual a data de hoje"))
        assertEquals(NexaCommand.WhatDay, parse("que dia da semana é hoje"))
        assertEquals(NexaCommand.Help, parse("ajuda"))
        assertEquals(NexaCommand.Help, parse("o que você sabe fazer"))
        assertEquals(NexaCommand.Help, parse("quais comandos"))
        assertEquals(NexaCommand.Help, parse("quais são os comandos"))
    }

    // --------------------------------------------------------------- unknown

    @Test
    fun desconhecidos() {
        assertUnknown("")
        assertUnknown("   ")
        assertUnknown("blablabla qualquer coisa")
        assertUnknown("conta uma piada")
        assertUnknown("qual o sentido da vida")
    }

    // ------------------------------------------------- celular / Android v2

    @Test
    fun alarmeCriarVariacoes() {
        assertEquals(NexaCommand.SetAlarm(7, 0, null), parse("criar alarme para as sete"))
        assertEquals(NexaCommand.SetAlarm(6, 30, null), parse("cria um alarme pras seis e meia"))
        assertEquals(NexaCommand.SetAlarm(21, 15, null), parse("coloca um despertador para 21:15"))
    }

    @Test
    fun celularBasico() {
        assertEquals(NexaCommand.Flashlight(true), parse("liga a lanterna"))
        assertEquals(NexaCommand.Flashlight(false), parse("desliga a lanterna"))
        assertEquals(NexaCommand.BatteryInfo, parse("quanto tem de bateria"))
        assertEquals(NexaCommand.BatteryInfo, parse("qual o nível da bateria"))
        assertEquals(NexaCommand.BatteryInfo, parse("está carregando"))
        assertEquals(NexaCommand.Brightness(20, null), parse("aumenta o brilho"))
        assertEquals(NexaCommand.Brightness(-20, null), parse("diminui o brilho"))
        assertEquals(NexaCommand.Brightness(null, 80), parse("brilho em 80"))
        assertEquals(NexaCommand.PhoneVolume("media", 1, null), parse("aumenta o volume do celular"))
        assertEquals(NexaCommand.PhoneVolume("media", -2, null), parse("diminui o volume da mídia em dois"))
        assertEquals(NexaCommand.PhoneVolume("ring", null, 50), parse("volume do toque em 50"))
        assertEquals(NexaCommand.PhoneMute, parse("silencia o celular"))
        // Sem qualificador, volume continua TV (compatibilidade v1).
        assertEquals(NexaCommand.TvVolumeUp(1), parse("aumenta o volume"))
    }

    @Test
    fun modosETelas() {
        assertEquals(NexaCommand.RingerMode("vibrate"), parse("ativa o modo vibração"))
        assertEquals(NexaCommand.RingerMode("silent"), parse("modo silencioso"))
        assertEquals(NexaCommand.RingerMode("dnd"), parse("ativa o não perturbe"))
        assertEquals(NexaCommand.RingerMode("dnd_off"), parse("desliga o não perturbe"))
        assertEquals(NexaCommand.OpenSettings("wifi"), parse("abre o Wi-Fi"))
        assertEquals(NexaCommand.OpenSettings("bluetooth"), parse("abre o bluetooth"))
        assertEquals(NexaCommand.OpenSettings("airplane"), parse("ativa o modo avião"))
        assertEquals(NexaCommand.OpenSettings("permissions"), parse("abre as permissões"))
        assertEquals(NexaCommand.OpenSettings("security"), parse("abre as configurações de segurança"))
        assertEquals(NexaCommand.OpenSettings("system_update"), parse("verifica atualizações"))
        assertEquals(NexaCommand.DarkMode(true), parse("ativa o modo escuro"))
        assertEquals(NexaCommand.GlobalAction("notifications"), parse("mostra as notificações"))
        assertEquals(NexaCommand.GlobalAction("quick_settings"), parse("abre as configurações rápidas"))
    }

    @Test
    fun appsContatosSmsMidia() {
        assertEquals(NexaCommand.ListApps, parse("quais aplicativos instalados"))
        assertEquals(NexaCommand.UninstallApp("instagram"), parse("desinstala o aplicativo Instagram"))
        assertEquals(NexaCommand.SendSms("maria", "chego ja"), parse("manda sms pra Maria dizendo chego já"))
        assertEquals(NexaCommand.SendSms("joao", null), parse("envia uma mensagem para João"))
        assertEquals(NexaCommand.SearchContact("maria"), parse("pesquisa contato Maria"))
        // "toca música" agora toca os arquivos do aparelho (player interno).
        assertEquals(NexaCommand.PlayMusic(null), parse("toca música"))
        assertEquals(NexaCommand.MediaControl("pause"), parse("pausa a música"))
        assertEquals(NexaCommand.MediaControl("next"), parse("próxima música"))
        assertEquals(NexaCommand.MediaControl("previous"), parse("música anterior"))
        // Pausa sozinha continua TV.
        assertEquals(NexaCommand.TvPause, parse("pausa"))
    }

    @Test
    fun arquivosMapasSistema() {
        assertEquals(NexaCommand.OpenFiles, parse("abre o gerenciador de arquivos"))
        assertEquals(NexaCommand.StorageInfo, parse("quanto espaço livre tem"))
        assertEquals(NexaCommand.OpenMaps(null), parse("abre os mapas"))
        assertEquals(NexaCommand.RouteTo("o centro"), parse("rota para o centro"))
        assertEquals(NexaCommand.RouteTo("a praia"), parse("como chego até a praia"))
        assertEquals(NexaCommand.CurrentLocation, parse("onde estou"))
        assertEquals(NexaCommand.DeviceInfo, parse("informações do aparelho"))
        assertEquals(NexaCommand.SensorsInfo, parse("quais sensores tem"))
        assertEquals(NexaCommand.OpenApp("play store"), parse("abre a Play Store"))
        assertEquals(NexaCommand.OpenApp("navegador"), parse("abre o navegador"))
    }

    // --------------------------------- acessibilidade / notificações (v3)

    @Test
    fun acoesGlobaisDoCelular() {
        assertEquals(NexaCommand.GlobalAction("back"), parse("volta"))
        assertEquals(NexaCommand.GlobalAction("back"), parse("voltar"))
        assertEquals(NexaCommand.GlobalAction("home"), parse("tela inicial"))
        assertEquals(NexaCommand.GlobalAction("home"), parse("vai pra tela inicial"))
        assertEquals(NexaCommand.GlobalAction("recents"), parse("aplicativos recentes"))
        assertEquals(NexaCommand.GlobalAction("recents"), parse("abre os recentes"))
        assertEquals(NexaCommand.GlobalAction("notifications"), parse("abre as notificações"))
        assertEquals(NexaCommand.GlobalAction("quick_settings"), parse("configurações rápidas"))
        assertEquals(NexaCommand.GlobalAction("screenshot"), parse("captura a tela"))
        assertEquals(NexaCommand.GlobalAction("screenshot"), parse("tira print"))
        assertEquals(NexaCommand.GlobalAction("screenshot"), parse("tira um print da tela"))
        assertEquals(NexaCommand.GlobalAction("lock"), parse("bloqueia a tela"))
        assertEquals(NexaCommand.GlobalAction("split_screen"), parse("divide a tela"))
    }

    @Test
    fun notificacoesLerLimparAbrir() {
        assertEquals(NexaCommand.ReadNotifications, parse("lê as notificações"))
        assertEquals(NexaCommand.ReadNotifications, parse("ler notificações"))
        assertEquals(NexaCommand.ReadNotifications, parse("tem alguma notificação"))
        assertEquals(NexaCommand.ClearNotifications, parse("limpa as notificações"))
        assertEquals(NexaCommand.ClearNotifications, parse("descarta as notificações"))
        assertEquals(NexaCommand.OpenLatestNotification, parse("abre a última notificação"))
        assertEquals(NexaCommand.OpenLatestNotification, parse("abre a notificação"))
    }

    @Test
    fun regressoesTvMidiaComAcessibilidade() {
        // TV continua TV.
        assertEquals(NexaCommand.TvBack, parse("volta na TV"))
        assertEquals(NexaCommand.TvHome, parse("tela inicial da TV"))
        assertEquals(NexaCommand.TvHome, parse("home da tv"))
        assertEquals(NexaCommand.TvChannelDown(1), parse("volta o canal"))
        // Pausa/volume sozinhos continuam TV.
        assertEquals(NexaCommand.TvPause, parse("pausa"))
        assertEquals(NexaCommand.TvVolumeUp(1), parse("aumenta o volume"))
        // Mídia do celular continua mídia.
        assertEquals(NexaCommand.MediaControl("previous"), parse("volta a música"))
        assertEquals(NexaCommand.MediaControl("pause"), parse("pausa a música"))
        // Tela de configurações de notificações continua abrindo a tela.
        assertEquals(NexaCommand.OpenSettings("notifications"),
            parse("abre as configurações de notificações"))
    }

    // ------------------------------------------------------------- rotinas

    @Test
    fun modosEmbutidos() {
        assertEquals(NexaCommand.RunRoutine("modo cinema"), parse("modo cinema"))
        assertEquals(NexaCommand.RunRoutine("modo cinema"), parse("ativa o modo cinema"))
        assertEquals(NexaCommand.RunRoutine("modo trabalho"), parse("modo trabalho"))
        assertEquals(NexaCommand.RunRoutine("modo dormir"), parse("modo dormir"))
        assertEquals(NexaCommand.RunRoutine("modo dormir"), parse("hora de dormir"))
        assertEquals(
            NexaCommand.RunRoutine("desligar equipamentos"),
            parse("desligar equipamentos")
        )
        assertEquals(
            NexaCommand.RunRoutine("desligar equipamentos"),
            parse("desliga os equipamentos")
        )
        assertEquals(
            NexaCommand.RunRoutine("cheguei em casa"),
            parse("executa a rotina cheguei em casa")
        )
        // Regressões: modos de toque continuam modos de toque.
        assertEquals(NexaCommand.RingerMode("silent"), parse("modo silencioso"))
        assertEquals(NexaCommand.RingerMode("vibrate"), parse("modo vibração"))
        assertEquals(NexaCommand.RingerMode("dnd"), parse("modo não perturbe"))
    }

    @Test
    fun agendarRotinaPorVoz() {
        assertEquals(
            NexaCommand.ScheduleRoutine("modo dormir", 23, 0, emptyList()),
            parse("todo dia às 23h modo dormir")
        )
        assertEquals(
            NexaCommand.ScheduleRoutine("modo cinema", 20, 0, emptyList()),
            parse("agenda o modo cinema para as 20h")
        )
        assertEquals(
            NexaCommand.ScheduleRoutine("modo trabalho", 7, 30, listOf(2, 3, 4, 5, 6)),
            parse("de segunda a sexta às 7 e meia modo trabalho")
        )
        assertEquals(
            NexaCommand.ScheduleRoutine("modo dormir", 23, 0, listOf(1, 7)),
            parse("fim de semana às 11 da noite modo dormir")
        )
        // Alarme comum continua alarme.
        assertEquals(NexaCommand.SetAlarm(7, 0, null), parse("alarme para as 7"))
    }

    @Test
    fun proximaExecucaoAgendamento() {
        // Segunda-feira 2026-12-21 10:00 local.
        val monday10 = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 21, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        fun at(dayOffset: Int, hour: Int, minute: Int): Long =
            (monday10.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
            }.timeInMillis

        // Todo dia às 23h: hoje mesmo.
        assertEquals(
            at(0, 23, 0),
            NexaScheduleMath.nextTriggerMillis(monday10.timeInMillis, 23, 0, emptySet())
        )
        // Todo dia às 7h: já passou hoje, vai para amanhã.
        assertEquals(
            at(1, 7, 0),
            NexaScheduleMath.nextTriggerMillis(monday10.timeInMillis, 7, 0, emptySet())
        )
        // Só sábado às 9h: da segunda, +5 dias.
        assertEquals(
            at(5, 9, 0),
            NexaScheduleMath.nextTriggerMillis(
                monday10.timeInMillis, 9, 0, setOf(Calendar.SATURDAY)
            )
        )
        // Dias úteis às 7h: terça.
        assertEquals(
            at(1, 7, 0),
            NexaScheduleMath.nextTriggerMillis(
                monday10.timeInMillis, 7, 0, setOf(2, 3, 4, 5, 6)
            )
        )
        // Exatamente no horário: próxima ocorrência é amanhã (estrito).
        val at23 = at(0, 23, 0)
        assertEquals(
            at(1, 23, 0),
            NexaScheduleMath.nextTriggerMillis(at23, 23, 0, emptySet())
        )
    }

    @Test
    fun persistenciaRotinasEAgendamentos() {
        val routines = listOf(
            NexaRoutine("a", "Cheguei | em casa", listOf("liga a TV", "volume 20")),
            NexaRoutine("modo-cinema", "Modo cinema", listOf("liga a TV"), builtin = true)
        )
        assertEquals(
            routines,
            NexaRoutineStore.decodeRoutines(NexaRoutineStore.encodeRoutines(routines))
        )
        val schedules = listOf(
            NexaSchedule("s1", "a", 23, 30, setOf(2, 4, 6), enabled = true),
            NexaSchedule("s2", "modo-cinema", 20, 0, emptySet(), enabled = false)
        )
        assertEquals(
            schedules,
            NexaRoutineStore.decodeSchedules(NexaRoutineStore.encodeSchedules(schedules))
        )
        // Nome falado casa com ou sem "modo".
        assertEquals(
            "modo-cinema",
            NexaRoutineStore.findBySpokenName(routines, "cinema")?.id
        )
        assertEquals(
            "a",
            NexaRoutineStore.findBySpokenName(routines, "cheguei | em casa")?.id
        )
    }

    @Test
    fun passosDosModosSaoComandosValidos() {
        for (routine in NexaRoutineStore.defaultRoutines()) {
            assertTrue(routine.steps.isNotEmpty())
            for (step in routine.steps) {
                val parsed = parse(step)
                assertTrue(
                    "passo '$step' de '${routine.name}' virou $parsed",
                    parsed !is NexaCommand.Unknown
                )
            }
        }
    }

    @Test
    fun musicaDosArquivos() {
        assertEquals(NexaCommand.PlayMusic(null), parse("toca música"))
        assertEquals(NexaCommand.PlayMusic(null), parse("toca minhas músicas"))
        assertEquals(NexaCommand.PlayMusic("legiao urbana"), parse("toca Legião Urbana"))
        assertEquals(NexaCommand.ListMusic, parse("minhas músicas"))
        // Regressões: pausar continua mídia, pausa sozinho continua TV.
        assertEquals(NexaCommand.MediaControl("pause"), parse("pausa a música"))
        assertEquals(NexaCommand.TvPause, parse("pausa"))
    }

    @Test
    fun memoriaContextual() {
        val remember = parse("lembra que meu nome é Fernando")
        assertTrue(remember is NexaCommand.Remember)
        assertEquals("pessoal", (remember as NexaCommand.Remember).category)
        val tv = parse("lembra que a TV é Philips")
        assertEquals("dispositivos", (tv as NexaCommand.Remember).category)
        assertEquals(NexaCommand.RecallMemory, parse("o que você lembra de mim"))
        assertEquals(NexaCommand.YesterdayConversation, parse("o que conversamos ontem"))
        assertEquals(NexaCommand.ContinueLast, parse("continue de onde paramos"))
        assertEquals(NexaCommand.ForgetMemory("meu nome"), parse("esqueça meu nome"))
        assertEquals(NexaCommand.MemoryToggle(false), parse("desliga a memória"))
        assertEquals(NexaCommand.MemoryToggle(true), parse("liga a memória"))
    }

    @Test
    fun aprendizadoEVoz() {
        assertEquals(
            NexaCommand.LearnCommand("festa", "modo cinema"),
            parse("quando eu disser festa, faça modo cinema")
        )
        assertEquals(NexaCommand.VoiceControl("slower"), parse("fale mais devagar"))
        assertEquals(NexaCommand.VoiceControl("faster"), parse("fale mais rápido"))
        assertEquals(NexaCommand.VoiceControl("repeat"), parse("repita o que disse"))
        assertEquals(NexaCommand.VoiceControl("text_only"), parse("responda por texto"))
        assertEquals(NexaCommand.VoiceControl("voice_on"), parse("responda por voz"))
        assertEquals(NexaCommand.VoiceControl("change_voice"), parse("mude sua voz"))
    }

    @Test
    fun aplicativosSiteWhatsappFechar() {
        assertEquals(
            NexaCommand.OpenSite("exemplo.com"),
            parse("abre o site exemplo.com")
        )
        val whats = parse("manda mensagem no WhatsApp pra Maria dizendo chego já")
        assertTrue(whats is NexaCommand.WhatsAppMessage)
        assertEquals("maria", (whats as NexaCommand.WhatsAppMessage).name)
        assertEquals("chego ja", whats.message)
        assertEquals(NexaCommand.CloseApp, parse("fecha o aplicativo"))
        assertEquals(NexaCommand.ConfirmPending(true), parse("sim"))
        assertEquals(NexaCommand.ConfirmPending(false), parse("não"))
    }

    @Test
    fun referenciasDeContexto() {
        assertEquals(NexaCommand.ContextRef("more"), parse("aumenta mais"))
        assertEquals(NexaCommand.ContextRef("less"), parse("diminui mais"))
        assertEquals(NexaCommand.ContextRef("turn_on_it"), parse("liga ela de novo"))
        assertEquals(NexaCommand.ContextRef("again"), parse("de novo"))
        // Regressões de TV intactas.
        assertEquals(NexaCommand.TvVolumeUp(1), parse("aumenta o volume"))
        assertEquals(NexaCommand.TvBack, parse("volta na TV"))
    }

    @Test
    fun memoriaCodecEGatilhos() {
        val entries = listOf(
            NexaMemoryEntry(1L, "pessoal", "nome | com\nquebra", 100L),
            NexaMemoryEntry(2L, "tarefas", "projeto Nexa", 200L)
        )
        assertEquals(
            entries,
            NexaMemoryCodec.decodeEntries(NexaMemoryCodec.encodeEntries(entries))
        )
        val learned = listOf(NexaLearnedCommand("festa", "modo cinema", 300L))
        assertEquals(
            learned,
            NexaMemoryCodec.decodeLearned(NexaMemoryCodec.encodeLearned(learned))
        )
        val triggers = listOf(
            NexaTrigger(1L, "wifi", "Casa 5G", "modo cinema", true),
            NexaTrigger(2L, "fone", "", "modo trabalho", false)
        )
        assertEquals(
            triggers,
            NexaMemoryCodec.decodeTriggers(NexaMemoryCodec.encodeTriggers(triggers))
        )
        assertTrue(NexaMemoryCodec.triggerMatches(triggers[0], "wifi", "casa 5g"))
        assertTrue(!NexaMemoryCodec.triggerMatches(triggers[0], "wifi", "outra rede"))
        assertTrue(!NexaMemoryCodec.triggerMatches(triggers[1], "fone", "fone"))
    }
    @Test
    fun musicaVolumeAudivelEErro() {
        // Volume da mídia zerado sobe para ~40%; audível não mexe.
        assertEquals(6, NexaMusicPlayer.audibleVolumeTarget(0, 15))
        assertEquals(1, NexaMusicPlayer.audibleVolumeTarget(0, 1))
        assertEquals(null, NexaMusicPlayer.audibleVolumeTarget(3, 15))
        assertEquals(null, NexaMusicPlayer.audibleVolumeTarget(0, 0))
        // Erro do MediaPlayer vira texto com os códigos, nunca silêncio.
        val erro = NexaMusicPlayer.playbackErrorText(1, -1007)
        assertTrue(erro.contains("arquivo malformado"))
        assertTrue(erro.contains("1/-1007"))
        // Regressão: "pausa" sozinho continua sendo da TV.
        assertTrue(parse("pausa") !is NexaCommand.MediaControl)
    }

    @Test
    fun acoesPersonalizadasParseDeBlocos() {
        fun block(line: String) = NexaActionBlocks.parse(line).block
        assertEquals(
            NexaActionBlock.OpenApp("WhatsApp"), block("abrir app: WhatsApp")
        )
        assertEquals(
            NexaActionBlock.OpenLink("https://exemplo.com"),
            block("abrir site: exemplo.com")
        )
        assertEquals(
            NexaActionBlock.OpenLink("http://192.168.0.10/ligar"),
            block("abrir link: http://192.168.0.10/ligar")
        )
        assertEquals(
            NexaActionBlock.HttpCall("https://exemplo.com/status", null),
            block("chamar endereço: https://exemplo.com/status")
        )
        assertEquals(
            NexaActionBlock.HttpCall("https://exemplo.com/ligar", "{\"on\":true}"),
            block("post: https://exemplo.com/ligar | {\"on\":true}")
        )
        assertEquals(
            NexaActionBlock.HttpCall("https://exemplo.com/ligar", "ligar"),
            block("post https://exemplo.com/ligar | ligar")
        )
        assertEquals(NexaActionBlock.Wait(2.0), block("esperar: 2"))
        assertEquals(NexaActionBlock.Wait(2.5), block("esperar: 2,5 segundos"))
        assertEquals(
            NexaActionBlock.Speak("Hora de focar."), block("falar: Hora de focar.")
        )
        assertEquals(NexaActionBlock.Vibrate(300L), block("vibrar"))
        assertEquals(NexaActionBlock.Flashlight(true), block("lanterna: ligar"))
        assertEquals(NexaActionBlock.Flashlight(false), block("lanterna: desligar"))
        assertEquals(NexaActionBlock.MediaVolume(30), block("volume mídia: 30"))
        assertEquals(NexaActionBlock.Brightness(60), block("brilho: 60"))
        assertEquals(
            NexaActionBlock.Command("liga a TV"), block("comando: liga a TV")
        )
        assertEquals(
            NexaActionBlock.Routine("modo cinema"), block("rotina: modo cinema")
        )
        assertEquals(NexaActionBlock.Global("back"), block("voltar"))
        assertEquals(NexaActionBlock.Global("home"), block("início"))
        assertEquals(NexaActionBlock.Global("recents"), block("recentes"))
        assertEquals(
            NexaActionBlock.Global("notifications"), block("notificações")
        )
    }

    @Test
    fun acoesPersonalizadasRejeitaBlocoInvalido() {
        fun error(line: String) = NexaActionBlocks.parse(line).error
        assertTrue(error("bloco inventado: oi") != null)
        assertTrue(error("falar:") != null)
        assertTrue(error("abrir app:") != null)
        assertTrue(error("volume mídia: 150") != null)
        assertTrue(error("brilho: -5") != null)
        assertTrue(error("esperar: 9999") != null)
        assertTrue(error("esperar: logo") != null)
        assertTrue(error("lanterna: piscar") != null)
        // Esquemas perigosos não entram.
        assertTrue(error("abrir site: file:///etc/passwd") != null)
        assertTrue(error("abrir link: javascript:alert(1)") != null)
        assertTrue(error("chamar endereço: intent://x") != null)
        // validate junta erros com número da linha.
        val errors = NexaActionBlocks.validate(
            listOf("falar: oi", "volume mídia: 200", "vibrar")
        )
        assertEquals(1, errors.size)
        assertTrue(errors[0].startsWith("linha 2"))
        assertTrue(NexaActionBlocks.validate(emptyList()).isNotEmpty())
        assertTrue(
            NexaActionBlocks.validate(
                NexaCustomActionStore.defaultActions()[0].steps
            ).isEmpty()
        )
    }

    @Test
    fun acoesPersonalizadasSerializacaoEJson() {
        val actions = listOf(
            NexaCustomAction(
                "acao-1", "hora de focar",
                listOf("falar: Olá | \"mundo\"", "esperar: 2"), builtin = true
            ),
            NexaCustomAction(
                "acao-2", "preparar o celular", listOf("vibrar")
            )
        )
        assertEquals(
            actions,
            NexaCustomActionStore.decode(NexaCustomActionStore.encode(actions))
        )
        // Nome falado com/sem "ação", sem acento/caixa.
        assertEquals(
            actions[0],
            NexaCustomActionStore.findBySpokenName(actions, "HORA DE FOCAR")
        )
        assertEquals(
            actions[0],
            NexaCustomActionStore.findBySpokenName(actions, "ação hora de focar")
        )
        assertEquals(
            null,
            NexaCustomActionStore.findBySpokenName(actions, "outra coisa")
        )
        // Exportar -> importar volta igual (nome + passos).
        val json = NexaCustomActionStore.exportJson(actions[0])
        val imported = NexaCustomActionStore.importJson(json)
        assertEquals(actions[0].name to actions[0].steps, imported)
        // Importa também name/steps e passos como texto.
        assertEquals(
            "oi" to listOf("falar: olá", "vibrar"),
            NexaCustomActionStore.importJson(
                "{\"name\": \"oi\", \"steps\": \"falar: olá\\nvibrar\"}"
            )
        )
        assertEquals(null, NexaCustomActionStore.importJson("não é json"))
        assertEquals(null, NexaCustomActionStore.importJson("{\"nome\": \"x\"}"))
        // Resposta HTTP: limpa HTML e corta.
        assertEquals(
            "Luz ligada & pronta",
            NexaActionHttp.cleanResponseText(
                "<html><body><b>Luz</b> ligada &amp; pronta</body></html>"
            )
        )
        assertTrue(
            NexaActionHttp.cleanResponseText("a".repeat(500)).length <= 281
        )
    }

    // ------------------------------------------------- palavra de ativação

    @Test
    fun palavraChaveConfigDoDetectorLocal() {
        // Palavras do detector local (sherpa-onnx): tokens BPE do modelo
        // + rótulo. "Ei Nexa" (pt) é pego pela forma "hey Nexa".
        assertTrue(NexaWakeWordConfig.KEYWORD_LINES.contains("▁NE X A @NEXA"))
        assertTrue(NexaWakeWordConfig.KEYWORD_LINES.contains("▁NE K S A @NEKSA"))
        assertTrue(NexaWakeWordConfig.KEYWORD_LINES.size >= 8)
        // Arquivos do modelo em assets/kws/ (injetados pelo workflow).
        assertTrue(NexaWakeWordConfig.ENCODER.endsWith(".int8.onnx"))
        assertTrue(NexaWakeWordConfig.DECODER.endsWith(".int8.onnx"))
        assertTrue(NexaWakeWordConfig.JOINER.endsWith(".int8.onnx"))
        assertEquals("kws/tokens.txt", NexaWakeWordConfig.TOKENS)
        assertEquals("kws/keywords.txt", NexaWakeWordConfig.KEYWORDS_FILE)
        // Sensibilidade: menor threshold = mais sensível.
        assertTrue(
            NexaWakeWordConfig.thresholdFor(NexaWakeWordConfig.SENSITIVITY_HIGH) <
                NexaWakeWordConfig.thresholdFor(NexaWakeWordConfig.SENSITIVITY_NORMAL)
        )
        assertTrue(
            NexaWakeWordConfig.thresholdFor(NexaWakeWordConfig.SENSITIVITY_NORMAL) <
                NexaWakeWordConfig.thresholdFor(NexaWakeWordConfig.SENSITIVITY_LOW)
        )
        assertTrue(NexaWakeWordConfig.thresholdFor(1) == 0.10f)
        assertTrue(NexaWakeWordConfig.thresholdFor(2) == 0.04f)
        // Nível fora da faixa é preso nos extremos; padrão é o normal.
        assertEquals(0, NexaWakeWordConfig.normalizeSensitivity(-5))
        assertEquals(2, NexaWakeWordConfig.normalizeSensitivity(99))
        assertEquals(
            NexaWakeWordConfig.SENSITIVITY_NORMAL,
            NexaWakeWordConfig.DEFAULT_SENSITIVITY
        )
        assertEquals("Alta", NexaWakeWordConfig.sensitivityLabel(2))
    }

    @Test
    fun palavraChaveAbreFaixaEmCamadasSemToque() {
        fun grants(
            accessibility: Boolean = false,
            overlay: Boolean = false,
            fullScreen: Boolean = false,
            notifications: Boolean = true,
            battery: Boolean = false
        ) = NexaWakeOpenGrants(
            accessibilityRunning = accessibility,
            overlayGranted = overlay,
            fullScreenIntentAllowed = fullScreen,
            notificationsGranted = notifications,
            batteryUnrestricted = battery
        )
        // Caminho principal: acessibilidade primeiro, sobreposição
        // depois; notificação tocável só no fim, como último recurso.
        assertEquals(
            listOf(
                NexaWakeOpenAttempt.ACCESSIBILITY,
                NexaWakeOpenAttempt.OVERLAY_DIRECT,
                NexaWakeOpenAttempt.FULL_SCREEN_INTENT,
                NexaWakeOpenAttempt.TAP_NOTIFICATION
            ),
            NexaWakeOpenPolicy.plan(
                grants(accessibility = true, overlay = true, fullScreen = true)
            )
        )
        // Só sobreposição já é caminho principal (sem abertura direta
        // sem isenção no meio).
        assertEquals(
            listOf(
                NexaWakeOpenAttempt.OVERLAY_DIRECT,
                NexaWakeOpenAttempt.TAP_NOTIFICATION
            ),
            NexaWakeOpenPolicy.plan(grants(overlay = true))
        )
        assertTrue(grants(overlay = true).hasPrimaryOpenPath)
        assertTrue(grants(accessibility = true).hasPrimaryOpenPath)
        // Tela cheia sozinha NÃO é caminho principal: com a tela
        // desbloqueada ela degrada para aviso tocável.
        assertTrue(!grants(fullScreen = true).hasPrimaryOpenPath)
        assertEquals(
            listOf(
                NexaWakeOpenAttempt.FULL_SCREEN_INTENT,
                NexaWakeOpenAttempt.DIRECT_TRAMPOLINE,
                NexaWakeOpenAttempt.TAP_NOTIFICATION
            ),
            NexaWakeOpenPolicy.plan(grants(fullScreen = true))
        )
        // Sem concessão nenhuma e sem notificação: só tenta direto,
        // nunca inventa aviso que o Android recusaria.
        assertEquals(
            listOf(NexaWakeOpenAttempt.DIRECT_TRAMPOLINE),
            NexaWakeOpenPolicy.plan(grants(notifications = false))
        )
        // Bateria sem restrição não muda a ordem de abertura.
        assertEquals(
            NexaWakeOpenPolicy.plan(grants(accessibility = true)),
            NexaWakeOpenPolicy.plan(grants(accessibility = true, battery = true))
        )
    }

    // ------------------------------------------------- automações/condições

    @Test
    fun condicoesEVariaveis() {
        val ctx = NexaAutomationContext(
            batteryPercent = 80, weekday = Calendar.MONDAY,
            hour = 10, minute = 30, wifiSsid = "Casa", charging = true
        )
        assertTrue(NexaConditions.evaluate("dia de semana e entre 8 e 18", ctx))
        assertTrue(NexaConditions.evaluate("bateria acima de 50 e wifi Casa", ctx))
        assertTrue(!NexaConditions.evaluate("fim de semana", ctx))
        assertTrue(!NexaConditions.evaluate("bateria abaixo de 20", ctx))
        assertTrue(NexaConditions.validate("condicao inventada xyz") != null)
        assertEquals(null, NexaConditions.validate("depois das 22"))
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 18, 14, 30, 0)
        }
        assertEquals(
            "14:30 80% resposta anterior",
            NexaVariables.expandNow(
                "{hora} {bateria} {resposta}", cal, 80, "resposta anterior"
            )
        )
        val automation = NexaAutomation(
            id = "a1", name = "Cheguei", triggerType = "wifi",
            triggerValue = "Casa", conditionText = "dia de semana",
            targetName = "modo cinema", enabled = true
        )
        assertEquals(
            listOf(automation),
            NexaAutomationCodec.decode(NexaAutomationCodec.encode(listOf(automation)))
        )
        assertTrue(NexaAutomations.shouldFire(automation, "wifi", "Casa", ctx))
        assertTrue(!NexaAutomations.shouldFire(automation, "wifi", "Trabalho", ctx))
    }

    @Test
    fun sugestoesProativasNaoExecutam() {
        val day = 24L * 60 * 60 * 1000
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 14, 7, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val history = listOf(
            "liga a TV" to base,
            "liga a TV" to base + day,
            "liga a TV" to base + 2 * day,
            "abre o WhatsApp" to base
        )
        val suggestions = NexaSuggestions.analyze(history)
        assertEquals(1, suggestions.size)
        assertEquals("liga a TV", suggestions[0].command)
    }

    // ------------------------------------------------- perguntas/calculadora

    @Test
    fun perguntasGeraisECalculadora() {
        val calc = parse("quanto é 15% de 200")
        assertTrue(calc is NexaCommand.Calculator)
        assertEquals(30.0, (calc as NexaCommand.Calculator).result!!, 0.001)
        val conv = parse("converte 10 km para milhas")
        assertTrue(conv is NexaCommand.UnitConversion)
        val weather = parse("como está o clima")
        assertTrue(
            weather is NexaCommand.GeneralQuestion &&
                weather.kind == NexaQuestions.KIND_WEATHER
        )
        val currency = parse("quanto vale um dólar")
        assertTrue(
            currency is NexaCommand.GeneralQuestion &&
                currency.kind == NexaQuestions.KIND_CURRENCY
        )
        // Regressões: frase livre não quebra os comandos de sempre.
        assertTrue(parse("pausa") is NexaCommand.TvPause)
        assertTrue(parse("aumenta o volume") is NexaCommand.TvVolumeUp)
        assertTrue(
            parse("por gentileza aumenta um pouco o som da televisão")
                is NexaCommand.TvVolumeUp
        )
        assertTrue(parse("que horas são") is NexaCommand.WhatTime)
        assertUnknown("tempo")
    }

    // ------------------------------------------------- diálogo "Ensinar"

    @Test
    fun opcoesDeEnsinoNuncaVaziasEComBusca() {
        val options = NexaTeachOptions.build(
            routineNames = listOf("modo cinema", "modo cinema"),
            customActionNames = listOf("hora de focar")
        )
        // Lista nunca vazia: ações/rotinas dele + biblioteca executável.
        assertTrue(options.size > 50)
        assertEquals("hora de focar", options.first().phrase)
        assertTrue(options.any { it.phrase == "rotina modo cinema" })
        // Duplicata de rotina entra uma vez só.
        assertEquals(1, options.count { it.phrase == "rotina modo cinema" })
        // Comando conhecido da biblioteca está lá (ex.: lanterna do print).
        assertTrue(options.any { it.phrase == "liga a lanterna" })
        // Modelo com lacuna e planejado ficam fora.
        assertTrue(options.none { it.phrase.endsWith(" ") || it.phrase.isBlank() })
        assertTrue(options.none { it.label.contains("Gravar a tela") })
        // Busca sem acento acha e busca vazia devolve tudo.
        val found = NexaTeachOptions.filter(options, "lanterna")
        assertTrue(found.isNotEmpty() && found.all {
            CommandParser.normalize("${it.label} ${it.phrase}").contains("lanterna")
        })
        assertEquals(options.size, NexaTeachOptions.filter(options, "").size)
        assertTrue(NexaTeachOptions.filter(options, "xyzzy inexistente").isEmpty())
    }

    // ------------------------------------------------------------- YouTube

    @Test
    fun youtubeReproducaoEControle() {
        fun yt(phrase: String) = parse(phrase) as NexaCommand.YoutubeAction
        assertEquals(NexaYoutube.OPEN, yt("abre o youtube").action)
        assertEquals(NexaYoutube.PLAY, yt("reproduz o vídeo").action)
        assertEquals(NexaYoutube.PAUSE, yt("pausa o vídeo").action)
        assertEquals(NexaYoutube.PAUSE, yt("pausa no youtube").action)
        assertEquals(NexaYoutube.PLAY, yt("continua o vídeo").action)
        assertEquals(NexaYoutube.NEXT, yt("próximo vídeo").action)
        assertEquals(NexaYoutube.PREVIOUS, yt("vídeo anterior").action)
        assertEquals(NexaYoutube.RESTART, yt("reinicia o vídeo").action)
        assertEquals(NexaYoutube.RESTART, yt("reproduz o vídeo do início").action)
        assertEquals(10, yt("avança o vídeo 10 segundos").amount)
        assertEquals(30, yt("avança o vídeo 30 segundos").amount)
        assertEquals(10, yt("volta o vídeo 10 segundos").amount)
        assertEquals(30, yt("volta o vídeo 30 segundos").amount)
        assertEquals(NexaYoutube.FULLSCREEN_ON, yt("ativa a tela cheia do vídeo").action)
        assertEquals(NexaYoutube.FULLSCREEN_OFF, yt("sai da tela cheia do vídeo").action)
        assertEquals(NexaYoutube.VOLUME_UP, yt("aumenta o volume do youtube").action)
        assertEquals(NexaYoutube.VOLUME_DOWN, yt("diminui o volume do vídeo").action)
        assertEquals(NexaYoutube.MUTE, yt("silencia o vídeo").action)
        assertEquals(NexaYoutube.UNMUTE, yt("ativa o som do vídeo").action)
        assertEquals(NexaYoutube.SPEED_UP, yt("aumenta a velocidade do vídeo").action)
        assertEquals(NexaYoutube.SPEED_DOWN, yt("diminui a velocidade do vídeo").action)
        assertEquals(NexaYoutube.SPEED_NORMAL, yt("velocidade normal do vídeo").action)
    }

    @Test
    fun youtubeBuscaENavegacao() {
        // Caso real do Fernando.
        assertEquals(
            NexaCommand.YoutubeSearch("gusttavo lima"),
            parse("procura no youtube Gusttavo Lima")
        )
        assertEquals(
            NexaCommand.YoutubeSearch("gusttavo lima"),
            parse("buscar Gusttavo Lima no youtube")
        )
        val music = parse("buscar música Gusttavo Lima no youtube")
            as NexaCommand.YoutubeAction
        assertEquals("music", music.detail)
        val channel = parse("buscar canais de culinária no youtube")
            as NexaCommand.YoutubeAction
        assertEquals("channel", channel.detail)
        val tutorial = parse("pesquisar tutoriais de violão no youtube")
            as NexaCommand.YoutubeSearch
        assertEquals("tutorial violao", tutorial.query)
        val recent = parse("pesquisar vídeos recentes sobre futebol no youtube")
            as NexaCommand.YoutubeAction
        assertEquals("recent", recent.detail)
        assertEquals("futebol", recent.query)
        fun nav(phrase: String) =
            (parse(phrase) as NexaCommand.YoutubeAction).query
        assertEquals("shorts", nav("abre os shorts"))
        assertEquals("subscriptions", nav("abre as inscrições do youtube"))
        assertEquals("history", nav("abre o histórico do youtube"))
        assertEquals("library", nav("abre a biblioteca do youtube"))
        assertEquals("playlists", nav("abre as playlists do youtube"))
        assertEquals("liked", nav("abre os vídeos curtidos"))
        assertEquals("downloads", nav("abre os downloads do youtube"))
        assertEquals("home", nav("abre a página inicial do youtube"))
        assertEquals("my_channel", nav("abre meu canal no youtube"))
        assertTrue(NexaYoutube.navigationUrl("shorts")!!.endsWith("/shorts"))
        assertTrue(NexaYoutube.searchUrl("a b").contains("a+b"))
    }

    @Test
    fun youtubeMusicaEOutros() {
        fun yt(phrase: String) = parse(phrase) as NexaCommand.YoutubeAction
        assertEquals("gusttavo lima", yt("toca Gusttavo Lima no youtube").query)
        assertEquals("music", yt("toca o álbum acústico no youtube").detail)
        assertEquals(
            "musicas relaxantes",
            yt("toca músicas relaxantes no youtube").query
        )
        assertEquals(
            "musica para dormir",
            yt("toca música para dormir no youtube").query
        )
        assertEquals(
            "musica para estudar",
            yt("toca música para estudar no youtube").query
        )
        assertEquals(NexaYoutube.NEXT, yt("próxima música no youtube").action)
        assertEquals(NexaYoutube.REPEAT, yt("repetir música no youtube").action)
        assertEquals(
            NexaYoutube.SHUFFLE,
            yt("ativa a reprodução aleatória no youtube").action
        )
        assertEquals(NexaYoutube.SUBSCRIBE, yt("inscreve no canal").action)
        assertEquals(NexaYoutube.LIKE, yt("curte o vídeo").action)
        assertEquals(NexaYoutube.DISLIKE, yt("descurte o vídeo").action)
        assertEquals(
            NexaYoutube.SAVE_FAVORITE,
            yt("adiciona o vídeo aos favoritos").action
        )
        assertEquals(NexaYoutube.SHARE, yt("compartilha o vídeo").action)
        assertEquals(
            NexaYoutube.CAPTIONS_ON,
            yt("ativa as legendas do vídeo").action
        )
        assertEquals(
            NexaYoutube.CAPTIONS_OFF,
            yt("desativa as legendas do vídeo").action
        )
        assertEquals(
            NexaYoutube.DESCRIPTION,
            yt("mostra a descrição do vídeo").action
        )
        assertEquals(
            NexaYoutube.AMBIENT_MODE,
            yt("ativa o modo ambiente do vídeo").action
        )
        assertEquals(
            NexaYoutube.OPEN_FIRST_RESULT,
            yt("abre o primeiro resultado").action
        )
        // Biblioteca: categoria YouTube completa e frases reconhecidas.
        val youtube = NexaCommandLibrary.categories.first { it.title == "YouTube" }
        val commands = youtube.subcategories.flatMap { it.commands }
        assertTrue(commands.size >= 55)
        for (command in commands) {
            val phrase = command.phrase ?: continue
            if (command.template) continue
            assertTrue(
                "frase da biblioteca não reconhecida: $phrase",
                parse(phrase) !is NexaCommand.Unknown
            )
        }
    }

    @Test
    fun youtubeNaoRoubaTvNemMusicaLocal() {
        assertTrue(parse("pausa") is NexaCommand.TvPause)
        assertTrue(parse("continua") is NexaCommand.TvPlay)
        assertTrue(parse("aumenta o volume") is NexaCommand.TvVolumeUp)
        assertTrue(parse("diminui o volume") is NexaCommand.TvVolumeDown)
        assertEquals(NexaCommand.TvOpenApp("youtube"), parse("abre o youtube na tv"))
        assertTrue(parse("pausa o vídeo na tv") is NexaCommand.TvPause)
        assertTrue(parse("toca música") is NexaCommand.PlayMusic)
        assertTrue(parse("toca Gusttavo Lima") is NexaCommand.PlayMusic)
        assertTrue(parse("pausa a música") is NexaCommand.MediaControl)
        assertTrue(parse("próxima música") is NexaCommand.MediaControl)
    }

    // -------------------------------------- reserva de IA (Gemini ou NVIDIA)

    @Test
    fun iaExplicitaForcaMesmoComandoConhecido() {
        assertEquals(
            NexaCommand.AskAi("liga a lanterna"),
            parse("pergunta pra IA liga a lanterna")
        )
        assertEquals(
            NexaCommand.AskAi("qual a capital da franca"),
            parse("Nexa, pensa: qual a capital da França?")
        )
        assertEquals(
            NexaCommand.AskAi("o que e fotossintese"),
            parse("pergunta para a inteligência artificial o que é fotossíntese")
        )
        // Sem gatilho, comando conhecido continua local; gatilho sem
        // resto não vira pedido vazio.
        assertTrue(parse("liga a lanterna") is NexaCommand.Flashlight)
        assertUnknown("pergunta pra ia")
    }

    @Test
    fun decisaoDeQuandoChamarIa() {
        // Só no Unknown, só ligada e com chave; explícito força.
        assertTrue(NexaAiLogic.shouldCall(true, true, parserUnderstood = false, explicit = false))
        assertTrue(!NexaAiLogic.shouldCall(true, true, parserUnderstood = true, explicit = false))
        assertTrue(NexaAiLogic.shouldCall(true, true, parserUnderstood = true, explicit = true))
        assertTrue(!NexaAiLogic.shouldCall(false, true, parserUnderstood = false, explicit = true))
        assertTrue(!NexaAiLogic.shouldCall(true, false, parserUnderstood = false, explicit = true))
        // Segredo não sai do aparelho.
        assertTrue(NexaAiLogic.looksSensitive("minha senha do banco e 1234"))
        assertTrue(NexaAiLogic.looksSensitive("meu cpf 12345678901"))
        assertTrue(!NexaAiLogic.looksSensitive("liga a lanterna por favor"))
    }

    @Test
    fun parseDaRespostaJsonDaIa() {
        assertEquals(
            NexaAiResult.Command("liga a lanterna"),
            NexaAiLogic.parseModelJson(
                "{\"tipo\":\"comando\",\"comando\":\"liga a lanterna\"}"
            )
        )
        assertEquals(
            NexaAiResult.Answer("Paris é a capital da França."),
            NexaAiLogic.parseModelJson(
                "```json\n{\"tipo\":\"resposta\",\"resposta\":\"Paris é a capital da França.\"}\n```"
            )
        )
        // Comando destrutivo/de terceiros vindo da IA é barrado.
        assertEquals(
            NexaAiResult.Invalid,
            NexaAiLogic.parseModelJson(
                "{\"tipo\":\"comando\",\"comando\":\"desinstala o whatsapp\"}"
            )
        )
        assertEquals(NexaAiResult.Invalid, NexaAiLogic.parseModelJson("não sei"))
        assertEquals(NexaAiResult.Invalid, NexaAiLogic.parseModelJson(null))
        assertEquals("AIza…wxyz", NexaAiLogic.maskKey("AIza1234567890wxyz"))
    }

    @Test
    fun nvidiaMesmoContratoDaIaAtiva() {
        // Seletor de uma IA por vez: id guardado volta ao provedor certo.
        assertEquals(NexaAiProvider.GEMINI, NexaAiProvider.fromId("gemini"))
        assertEquals(NexaAiProvider.NVIDIA, NexaAiProvider.fromId("nvidia"))
        assertEquals(null, NexaAiProvider.fromId("outra"))
        // Corpo OpenAI-compatível: modelo padrão gratuito, system+user,
        // frase escapada, sem streaming.
        val body = NexaAiLogic.buildNvidiaRequestBody(
            "responda JSON", "pergunta \"oi\"\nlinha"
        )
        assertTrue(body.contains("\"model\":\"nvidia/nemotron-3.5-lightning-30b-a3b\""))
        assertTrue(body.contains("\"role\":\"system\""))
        assertTrue(body.contains("pergunta \\\"oi\\\"\\nlinha"))
        assertTrue(body.contains("\"stream\":false"))
        // Resposta choices[0].message.content cai no mesmo parser JSON.
        val inner = "{\"tipo\":\"comando\",\"comando\":\"liga a lanterna\"}"
        val response = "{\"choices\":[{\"message\":{\"content\":\"" +
            inner.replace("\"", "\\\"") + "\"}}]}"
        assertEquals(
            NexaAiResult.Command("liga a lanterna"),
            NexaAiLogic.parseModelJson(
                NexaAiLogic.extractOpenAiModelText(response)
            )
        )
    }

    // --------------------------------- autonomia por mapeamento de apps

    @Test
    fun agendaMapeada() {
        val create = parse("cria um evento dentista amanhã às 15 na agenda")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.APP_CALENDAR, create.task.app)
        assertEquals(NexaAppMaps.CREATE_EVENT, create.task.action)
        assertEquals("dentista", create.task.text)
        assertEquals(15, create.task.hour)
        assertEquals(1, create.task.dayOffset)
        val today = parse("abre hoje na google agenda")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.OPEN_TODAY, today.task.action)
        val week = parse("abre a semana na google agenda")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.OPEN_WEEK, week.task.action)
        val search = parse("busca evento dentista na agenda")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.SEARCH_EVENT, search.task.action)
        assertEquals("dentista", search.task.text)
        // Plano: intent preenche, acessibilidade toca em Salvar.
        val plan = NexaAppMaps.plan(create.task)!!
        assertEquals("calendar_insert", plan.launch)
        assertEquals(NexaAppMaps.PKG_CALENDAR, plan.packageName)
        assertTrue(plan.steps.any { it.labels.contains("salvar") })
    }

    @Test
    fun relogioMapeado() {
        val alarm = parse("cria alarme para as 7 no relógio")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.CREATE_ALARM, alarm.task.action)
        assertEquals(7, alarm.task.hour)
        val timer = parse("timer de 10 minutos no relógio")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.CREATE_TIMER, timer.task.action)
        assertEquals(600, timer.task.seconds)
        val alarms = parse("abre os alarmes no relógio")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.OPEN_ALARMS, alarms.task.action)
        fun stopwatch(phrase: String) =
            (parse(phrase) as NexaCommand.AppAutomation).task.action
        assertEquals(NexaAppMaps.STOPWATCH_START, stopwatch("inicia o cronômetro"))
        assertEquals(NexaAppMaps.STOPWATCH_PAUSE, stopwatch("pausa o cronômetro"))
        assertEquals(NexaAppMaps.STOPWATCH_RESET, stopwatch("zera o cronômetro"))
        // Alarme/timer genéricos continuam nos parsers antigos.
        assertTrue(parse("alarme para as 7") is NexaCommand.SetAlarm)
        assertTrue(parse("timer de 10 minutos") is NexaCommand.SetTimer)
        // Plano do cronômetro toca por rótulo, sem posição fixa.
        val plan = NexaAppMaps.plan(
            NexaAppTask(NexaAppMaps.APP_CLOCK, NexaAppMaps.STOPWATCH_START)
        )!!
        assertTrue(plan.steps.any { it.labels.contains("cronometro") })
        assertTrue(plan.steps.any { it.labels.contains("iniciar") })
    }

    @Test
    fun keepMapeado() {
        val note = parse("anota no keep comprar leite")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.CREATE_NOTE, note.task.action)
        assertEquals("comprar leite", note.task.text)
        val list = parse("cria uma lista de compras no keep com leite e ovos")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.CREATE_LIST, list.task.action)
        assertEquals(listOf("leite", "ovos"), list.task.items)
        val search = parse("busca nota compras no keep")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.SEARCH_NOTE, search.task.action)
        assertEquals("compras", search.task.text)
        val pin = parse("fixa a nota compras no keep")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.PIN_NOTE, pin.task.action)
        // "anota que" continua memória, não Keep.
        assertTrue(parse("anota que preciso comprar leite") is NexaCommand.Remember)
        val plan = NexaAppMaps.plan(pin.task)!!
        assertEquals(NexaAppMaps.PKG_KEEP, plan.packageName)
        assertTrue(plan.steps.any { it.labels.contains("fixar") })
        assertTrue(plan.steps.any { it.kind == NexaAutoStep.TYPE })
    }

    @Test
    fun youtubeBuscarETocarPrimeiro() {
        val cmd = parse("busca gusttavo lima no youtube e toca o primeiro resultado")
            as NexaCommand.AppAutomation
        assertEquals(NexaAppMaps.YOUTUBE_SEARCH_PLAY, cmd.task.action)
        assertEquals("gusttavo lima", cmd.task.text)
        val plan = NexaAppMaps.plan(cmd.task)!!
        assertEquals("youtube_search", plan.launch)
        assertTrue(
            plan.steps.any { it.kind == NexaAutoStep.FIRST_YOUTUBE_RESULT }
        )
        // Busca sozinha continua busca; pausa sozinha continua TV.
        assertTrue(parse("procura no youtube gusttavo lima") is NexaCommand.YoutubeSearch)
        assertTrue(parse("pausa") is NexaCommand.TvPause)
    }

    @Test
    fun gravarCaminhoECancelar() {
        fun action(phrase: String) =
            (parse(phrase) as NexaCommand.AppAutomation).task
        assertEquals(NexaAppMaps.RECORD_START, action("grava um caminho chamado teste").action)
        assertEquals("teste", action("grava um caminho chamado teste").text)
        assertEquals(NexaAppMaps.RECORD_STOP, action("para de gravar o caminho").action)
        assertEquals(NexaAppMaps.RECORD_RUN, action("executa o caminho teste").action)
        assertEquals(NexaAppMaps.RECORD_LIST, action("lista os caminhos gravados").action)
        assertEquals(NexaAppMaps.RECORD_DELETE, action("apaga o caminho teste").action)
        assertEquals(NexaAppMaps.CANCEL, action("cancela a automação").action)
        // "cancela" sozinho continua confirmação pendente.
        assertTrue(parse("cancela") is NexaCommand.ConfirmPending)
        // Codec dos caminhos gravados ida e volta.
        val path = NexaRecordedPath(
            name = "abrir compras",
            packageName = NexaAppMaps.PKG_KEEP,
            steps = listOf(
                NexaAutoStep(
                    kind = NexaAutoStep.CLICK,
                    labels = listOf("pesquisar"),
                    ids = listOf("search"),
                    description = "tocar em pesquisar"
                )
            ),
            createdAt = 123L
        )
        val decoded = NexaRecordedPathCodec.decode(
            NexaRecordedPathCodec.encode(listOf(path))
        )
        assertEquals(1, decoded.size)
        assertEquals("abrir compras", decoded[0].name)
        assertEquals(listOf("pesquisar"), decoded[0].steps[0].labels)
        assertEquals(listOf("search"), decoded[0].steps[0].ids)
        // Biblioteca de autonomia: frases executáveis reconhecidas.
        val category = NexaCommandLibrary.categories
            .first { it.title.startsWith("Autonomia") }
        for (command in category.subcategories.flatMap { it.commands }) {
            val phrase = command.phrase ?: continue
            if (command.template) continue
            assertTrue(
                "frase da biblioteca não reconhecida: $phrase",
                parse(phrase) !is NexaCommand.Unknown
            )
        }
    }

    @Test
    fun assistentePadraoRotaEComando() {
        // Rota da tela do sistema conforme o Android do aparelho.
        assertEquals(
            NexaAssistant.SettingsRoute.ROLE_REQUEST,
            NexaAssistant.settingsRoute(35, roleAvailable = true, roleHeld = false)
        )
        assertEquals(
            NexaAssistant.SettingsRoute.DEFAULT_APPS,
            NexaAssistant.settingsRoute(35, roleAvailable = true, roleHeld = true)
        )
        assertEquals(
            NexaAssistant.SettingsRoute.DEFAULT_APPS,
            NexaAssistant.settingsRoute(35, roleAvailable = false, roleHeld = false)
        )
        assertEquals(
            NexaAssistant.SettingsRoute.DEFAULT_APPS,
            NexaAssistant.settingsRoute(28, roleAvailable = false, roleHeld = false)
        )
        assertEquals(
            NexaAssistant.SettingsRoute.VOICE_INPUT,
            NexaAssistant.settingsRoute(23, roleAvailable = false, roleHeld = false)
        )
        // Assistente atual guardado pelo sistema ("pacote/classe").
        assertEquals(
            "com.google.android.googlequicksearchbox",
            NexaAssistant.assistantPackageFromSetting(
                "com.google.android.googlequicksearchbox/" +
                    "com.google.android.voiceinteraction.GsaVoiceInteractionService"
            )
        )
        assertEquals(
            "com.nexus.nexa",
            NexaAssistant.assistantPackageFromSetting(
                "com.nexus.nexa/.NexaVoiceInteractionService"
            )
        )
        assertEquals(null, NexaAssistant.assistantPackageFromSetting(null))
        assertEquals(null, NexaAssistant.assistantPackageFromSetting(""))
        assertEquals(null, NexaAssistant.assistantPackageFromSetting("sem-barra"))
        // Reconhecedor do sistema: nunca o do próprio Nexa (sem laço).
        assertEquals(
            1,
            NexaAssistant.chooseRecognitionIndex(
                listOf("com.nexus.nexa", "com.google.android.googlequicksearchbox"),
                "com.nexus.nexa"
            )
        )
        assertEquals(
            -1,
            NexaAssistant.chooseRecognitionIndex(
                listOf("com.nexus.nexa"), "com.nexus.nexa"
            )
        )
        // Comando de voz abre a tela de escolha; pergunta não abre.
        assertEquals(
            NexaCommand.OpenSettings("assistant"),
            parse("abre o assistente padrão")
        )
        assertEquals(
            NexaCommand.OpenSettings("assistant"),
            parse("vira assistente padrão")
        )
        assertTrue(parse("qual é o assistente padrão") is NexaCommand.Unknown)
        // Biblioteca: frases executáveis da categoria reconhecidas.
        val category = NexaCommandLibrary.categories
            .first { it.title == "Assistente padrão" }
        for (command in category.subcategories.flatMap { it.commands }) {
            val phrase = command.phrase ?: continue
            if (command.template) continue
            assertTrue(
                "frase da biblioteca não reconhecida: $phrase",
                parse(phrase) !is NexaCommand.Unknown
            )
        }
    }

    @Test
    fun controleDeTelaRolarEAutoRolagem() {
        fun action(raw: String) =
            (parse(raw) as NexaCommand.ScreenControl).action
        assertEquals(NexaScreenControl.SCROLL_DOWN, action("rola pra baixo"))
        assertEquals(NexaScreenControl.SCROLL_UP, action("rola pra cima"))
        assertEquals(NexaScreenControl.SCROLL_END, action("rola até o fim"))
        assertEquals(NexaScreenControl.SCROLL_TOP, action("rola até o topo"))
        assertEquals(NexaScreenControl.AUTO_SCROLL_START, action("auto rolagem"))
        assertEquals(NexaScreenControl.AUTO_SCROLL_START, action("rola sozinho"))
        assertEquals(NexaScreenControl.AUTO_SCROLL_STOP, action("para de rolar"))
        assertEquals(NexaScreenControl.AUTO_SCROLL_FASTER, action("rola mais rápido"))
        assertEquals(NexaScreenControl.AUTO_SCROLL_SLOWER, action("rola mais devagar"))
        // Sem falar da rolagem, velocidade continua sendo a voz.
        assertEquals(NexaCommand.VoiceControl("faster"), parse("mais rápido"))
        assertEquals(NexaCommand.VoiceControl("slower"), parse("mais devagar"))
        // Velocidade pura: níveis presos nas pontas.
        assertEquals(0, NexaScreenControl.clampSpeedLevel(-3))
        assertEquals(
            NexaScreenControl.AUTO_SCROLL_SPEEDS.lastIndex,
            NexaScreenControl.clampSpeedLevel(99)
        )
        // Correção YouTube: rolada simples e nível normal arrastam
        // 70% da tela (antes ACTION_SCROLL_FORWARD avançava 1 item).
        assertTrue(kotlin.math.abs(NexaScreenControl.SCROLL_FRACTION - 0.70f) < 0.001f)
        assertTrue(
            kotlin.math.abs(
                NexaScreenControl.AUTO_SCROLL_SPEEDS[
                    NexaScreenControl.AUTO_SCROLL_DEFAULT_LEVEL
                ].second - 0.70f
            ) < 0.001f
        )
        // Pausa entre roladas deixa o feed carregar (>= 1 s).
        assertTrue(
            NexaScreenControl.AUTO_SCROLL_SPEEDS.all { it.first >= 1_000L }
        )
        // Sem mudança, o gesto escala e respeita o teto.
        assertTrue(kotlin.math.abs(NexaScreenControl.escalatedFraction(0.70f) - 0.88f) < 0.001f)
        assertTrue(
            kotlin.math.abs(
                NexaScreenControl.escalatedFraction(0.85f) -
                    NexaScreenControl.SCROLL_FRACTION_MAX
            ) < 0.001f
        )
        // Duração de arrastar, não de toque curto.
        assertTrue(NexaScreenControl.swipeDurationMs(0.70f) in 400L..500L)
        // Nó rolável: feed alto vence fileira de chips baixa.
        val feed = NexaScreenControl.scrollableScore(1080, 2000, 1080, 2400)
        val chips = NexaScreenControl.scrollableScore(1080, 120, 1080, 2400)
        assertTrue(feed > 0)
        assertEquals(-1L, chips)
        // Geometria: 70% da tela, dedo sobe ao rolar pra baixo,
        // sem encostar nas bordas do sistema.
        val down = NexaScreenControl.swipeGeometry(
            0, 0, 1080, 2400, 1080, 2400, 0.70f, forward = true
        )
        assertTrue(kotlin.math.abs(down.startX - 540f) < 0.001f)
        assertTrue(down.startY > down.endY)
        assertTrue(down.startY - down.endY >= 2400 * 0.65f)
        assertTrue(down.endY >= 2400 * 0.04f)
        assertTrue(down.startY <= 2400 * 0.96f)
        val up = NexaScreenControl.swipeGeometry(
            0, 0, 1080, 2400, 1080, 2400, 0.70f, forward = false
        )
        assertTrue(up.startY < up.endY)
        // Limites do feed abaixo de vídeo fixo: gesto fica dentro.
        val inFeed = NexaScreenControl.swipeGeometry(
            0, 700, 1080, 2400, 1080, 2400, 0.70f, forward = true
        )
        assertTrue(inFeed.endY >= 700f)
        assertTrue(inFeed.startY <= 2400f)
        assertTrue(inFeed.startY - inFeed.endY >= 1700 * 0.80f)
    }

    @Test
    fun controleDeTelaTocarDigitarLer() {
        val tap = parse("toca em parar") as NexaCommand.ScreenControl
        assertEquals(NexaScreenControl.TAP_LABEL, tap.action)
        assertEquals("parar", tap.text)
        val item = parse("toca no item 3") as NexaCommand.ScreenControl
        assertEquals(NexaScreenControl.TAP_ITEM, item.action)
        assertEquals(3, item.number)
        val third = parse("escolhe o terceiro item") as NexaCommand.ScreenControl
        assertEquals(3, third.number)
        val typed = parse("digita Bom dia, Fernando!") as NexaCommand.ScreenControl
        assertEquals(NexaScreenControl.TYPE_TEXT, typed.action)
        assertEquals("Bom dia, Fernando!", typed.text)
        fun action(raw: String) =
            (parse(raw) as NexaCommand.ScreenControl).action
        assertEquals(NexaScreenControl.DELETE_TEXT, action("apaga o texto"))
        assertEquals(NexaScreenControl.SELECT_ALL, action("seleciona tudo"))
        assertEquals(NexaScreenControl.COPY, action("copia o texto selecionado"))
        assertEquals(NexaScreenControl.PASTE, action("cola o texto"))
        assertEquals(NexaScreenControl.READ_SCREEN, action("lê a tela"))
        assertEquals(NexaScreenControl.ROTATION_LOCK, action("trava a rotação"))
        assertEquals(NexaScreenControl.ROTATION_UNLOCK, action("destrava a rotação"))
        assertEquals(NexaScreenControl.ROTATE_SCREEN, action("gira a tela"))
        // Regressões: música, YouTube, memória e TV não são roubados.
        assertTrue(parse("toca música") is NexaCommand.PlayMusic)
        assertTrue(parse("abre o primeiro resultado") !is NexaCommand.ScreenControl)
        assertTrue(parse("apaga da memória meu nome") is NexaCommand.ForgetMemory)
        assertTrue(parse("pausa") is NexaCommand.TvPause)
        // Resumo da leitura: sem repetidos, com corte.
        assertEquals(
            "Parar. Redefinir. Volta",
            NexaScreenControl.summarizeVisibleText(
                listOf("Parar", "Parar", " Redefinir ", "Volta", "")
            )
        )
        assertEquals("", NexaScreenControl.summarizeVisibleText(emptyList()))
    }

    @Test
    fun controleDeSistemaEnergiaEConectividade() {
        fun action(raw: String) =
            (parse(raw) as NexaCommand.ScreenControl).action
        assertEquals(NexaScreenControl.POWER_OFF, action("desliga o celular"))
        assertEquals(NexaScreenControl.REBOOT, action("reinicia o celular"))
        assertEquals(NexaScreenControl.POWER_MENU, action("abre o menu de energia"))
        // Conectividade/economia/bloquear já existiam: abre a tela honesta.
        assertEquals(NexaCommand.OpenSettings("wifi"), parse("liga o wi-fi"))
        assertEquals(
            NexaCommand.OpenSettings("bluetooth"), parse("liga o bluetooth")
        )
        assertEquals(
            NexaCommand.OpenSettings("airplane"), parse("liga o modo avião")
        )
        assertEquals(
            NexaCommand.OpenSettings("mobile_data"),
            parse("liga os dados móveis")
        )
        assertEquals(
            NexaCommand.OpenSettings("battery_saver"),
            parse("ativa a economia de bateria")
        )
        assertEquals(
            NexaCommand.GlobalAction("lock"), parse("bloqueia a tela")
        )
        // Biblioteca: frases executáveis da categoria reconhecidas.
        val category = NexaCommandLibrary.categories
            .first { it.title == "Controle de tela" }
        for (command in category.subcategories.flatMap { it.commands }) {
            val phrase = command.phrase ?: continue
            if (command.template) continue
            assertTrue(
                "frase da biblioteca não reconhecida: $phrase",
                parse(phrase) !is NexaCommand.Unknown
            )
        }
    }

    @Test
    fun blocosDeTelaGenericosNasAcoes() {
        fun block(line: String) = NexaActionBlocks.parse(line).block
        assertEquals(
            NexaActionBlock.Tap("Salvar"), block("tocar: Salvar")
        )
        assertEquals(
            NexaActionBlock.TypeText("leite", null), block("digitar: leite")
        )
        assertEquals(
            NexaActionBlock.TypeText("leite", "busca"),
            block("digitar em busca: leite")
        )
        assertEquals(
            NexaActionBlock.ScrollUntil("Configurações"),
            block("rolar até achar: Configurações")
        )
        assertEquals(
            NexaActionBlock.Scroll(true), block("rolar: baixo")
        )
        assertEquals(
            NexaActionBlock.WaitAppear("Pronto", 15),
            block("esperar aparecer: Pronto | 15")
        )
        assertEquals(
            NexaActionBlock.ReadScreen(null, "texto"),
            block("ler tela: texto")
        )
        assertEquals(
            NexaActionBlock.ReadScreen("Total", "total"),
            block("ler valor: Total -> total")
        )
        assertEquals(
            NexaActionBlock.Assign("nome", "Fernando", false),
            block("guardar: nome = Fernando")
        )
        assertEquals(
            NexaActionBlock.Assign("total", "{preco} * 2", true),
            block("conta: total = {preco} * 2")
        )
        // Erros simples, sem aceitar bloco quebrado.
        assertTrue(NexaActionBlocks.parse("tocar:").error != null)
        assertTrue(NexaActionBlocks.parse("ler valor: Total").error != null)
        assertTrue(NexaActionBlocks.parse("conta: total = {preco} *").error != null)
        assertTrue(
            NexaActionBlocks.parse("esperar aparecer: X | 999").error != null
        )
    }

    @Test
    fun logicaContaECondicoes() {
        // Conta com variável lida da tela (texto com R$ e vírgula).
        assertTrue(
            NexaLogic.calculate(
                "{preco} * 2", mapOf("preco" to "Total: R$ 50,00")
            ) == 100.0
        )
        assertTrue(NexaLogic.extractNumber("R$ 1.234,56") == 1234.56)
        assertTrue(
            NexaLogic.calculate("(1 + 2) * 2 + 1", emptyMap()) == 7.0
        )
        assertEquals(null, NexaLogic.calculate("{x} / 0", mapOf("x" to "1")))
        assertEquals(null, NexaLogic.calculate("{faltando} + 1", emptyMap()))
        assertEquals("50", NexaLogic.formatNumber(50.0))
        assertEquals("12,5", NexaLogic.formatNumber(12.5))

        fun cond(raw: String, env: NexaLogicEnv): Boolean {
            val parsed = NexaLogic.parseCondition(raw)
            assertTrue("condição inválida: $raw (${parsed.error})",
                parsed.condition != null)
            return parsed.condition!!.evaluate(env)
        }
        val env = NexaLogicEnv(
            batteryPercent = 80, charging = true, hour = 10, minute = 30,
            wifiSsid = "Casa", variables = mapOf("total" to "R$ 75"),
            screenHas = { it == "Salvar" }
        )
        assertTrue(cond("tela tem Salvar", env))
        assertTrue(!cond("tela tem Cancelar", env))
        assertTrue(cond("tela não tem Cancelar", env))
        assertTrue(cond("bateria acima de 50", env))
        assertTrue(!cond("bateria abaixo de 50", env))
        assertTrue(cond("bateria carregando", env))
        assertTrue(cond("bateria > 50", env))
        assertTrue(cond("hora >= 10", env))
        assertTrue(cond("hora entre 8 e 18", env))
        assertTrue(!cond("hora depois das 18", env))
        assertTrue(cond("hora antes das 12", env))
        assertTrue(cond("wifi Casa", env))
        assertTrue(!cond("sem wifi", env))
        assertTrue(cond("{total} > 50", env))
        assertTrue(cond("total contém 75", env))
        assertTrue(cond("faltando vazio", env))
        assertTrue(NexaLogic.parseCondition("blá blá").condition == null)
    }

    @Test
    fun programaSeRepetirEValidacao() {
        val program = NexaActionProgram.parse(
            listOf(
                "abrir app: Keep",
                "se: tela tem Salvar",
                "tocar: Salvar",
                "senão",
                "voltar",
                "fim se",
                "repetir: 3",
                "rolar: baixo",
                "fim repetir",
                "repetir até aparecer: Fim",
                "rolar: baixo",
                "esperar: 1",
                "fim repetir"
            )
        )
        assertTrue(program.errors.toString(), program.errors.isEmpty())
        assertEquals(4, program.nodes.size)
        val ifNode = program.nodes[1] as NexaProgramNode.If
        assertEquals(1, ifNode.thenNodes.size)
        assertEquals(1, ifNode.elseNodes.size)
        val repeat = program.nodes[2] as NexaProgramNode.Repeat
        assertEquals(3, repeat.times)
        val until = program.nodes[3] as NexaProgramNode.Repeat
        assertEquals("Fim", until.untilLabel)
        assertEquals(2, until.body.size)

        // Estrutura quebrada é recusada com motivo, sem executar.
        assertTrue(
            NexaActionBlocks.validate(
                listOf("se: tela tem X", "tocar: X")
            ).isNotEmpty()
        )
        assertTrue(
            NexaActionBlocks.validate(listOf("senão")).isNotEmpty()
        )
        assertTrue(
            NexaActionBlocks.validate(
                listOf("repetir: 999", "vibrar", "fim repetir")
            ).isNotEmpty()
        )
        assertTrue(
            NexaActionBlocks.validate(
                listOf("se: condição maluca", "vibrar", "fim se")
            ).isNotEmpty()
        )
        // Exemplo montado completo (o do relatório) valida.
        assertTrue(
            NexaActionBlocks.validate(
                listOf(
                    "abrir app: Google Keep",
                    "esperar aparecer: Pesquisar | 10",
                    "tocar: Pesquisar",
                    "digitar em busca: compras",
                    "esperar: 2",
                    "ler valor: Total -> total",
                    "se: {total} > 50",
                    "falar: Passou de 50: {total}",
                    "senão",
                    "falar: Está em {total}",
                    "fim se"
                )
            ).isEmpty()
        )
        // Catálogo visual monta linhas válidas.
        for (visual in NexaVisualBlocks.CATALOG) {
            val value = when {
                visual.hint == null -> ""
                visual.title.contains("site") ||
                    visual.title.contains("endereço (GET)") ->
                    "https://exemplo.com"
                visual.title.contains("POST") ->
                    "https://exemplo.com | {}"
                visual.title.contains("Digitar em campo") -> "busca: leite"
                visual.title.contains("Se…") -> "tela tem Salvar"
                visual.defaultValue.isNotBlank() -> visual.defaultValue
                else -> "Salvar"
            }
            val lines = visual.build(value)
            val wrapped = if (lines.any {
                    CommandParser.normalize(it) in
                        listOf("fim se", "fim repetir")
                }
            ) {
                // Estrutura precisa de corpo para validar.
                lines.dropLast(1) + "vibrar" + lines.last()
            } else if (lines == listOf("senão")) {
                listOf("se: tela tem X", "vibrar", "senão", "vibrar", "fim se")
            } else {
                lines
            }
            assertTrue(
                "bloco visual inválido: ${visual.title} -> $wrapped " +
                    NexaActionBlocks.validate(wrapped),
                NexaActionBlocks.validate(wrapped).isEmpty()
            )
        }
    }

    @Test
    fun editarCaminhoGravado() {
        val click = NexaAutoStep(
            kind = NexaAutoStep.CLICK, labels = listOf("salvar"),
            description = "tocar em salvar", scroll = true
        )
        var steps = listOf(click)
        steps = NexaRecordedPathEditor.insert(
            steps, 0, NexaRecordedPathEditor.waitStep(2.0)
        )
        steps = NexaRecordedPathEditor.insert(
            steps, steps.size, NexaRecordedPathEditor.typeStep("leite")
        )
        steps = NexaRecordedPathEditor.insert(
            steps, steps.size,
            NexaRecordedPathEditor.conditionStep("Permitir")
        )
        assertEquals(4, steps.size)
        assertEquals(NexaAutoStep.WAIT_MS, steps[0].kind)
        assertEquals(NexaAutoStep.TYPE, steps[2].kind)
        assertEquals(NexaAutoStep.COND_CLICK_ELSE_BACK, steps[3].kind)
        // Trocar nome/texto, reordenar e apagar.
        steps = NexaRecordedPathEditor.replace(
            steps, 1, NexaRecordedPathEditor.withLabel(steps[1], "Concluir")
        )
        assertEquals(listOf("concluir"), steps[1].labels)
        steps = NexaRecordedPathEditor.replace(
            steps, 2, NexaRecordedPathEditor.withText(steps[2], "ovos")
        )
        assertEquals("ovos", steps[2].text)
        steps = NexaRecordedPathEditor.move(steps, 3, -1)
        assertEquals(NexaAutoStep.COND_CLICK_ELSE_BACK, steps[2].kind)
        steps = NexaRecordedPathEditor.delete(steps, 0)
        assertEquals(3, steps.size)
        assertTrue(
            NexaRecordedPathEditor.describe(steps[1])
                .contains("Se aparecer")
        )
        // Codec guarda os passos novos (com timeout/opcional/rolar).
        val path = NexaRecordedPath("teste", "com.exemplo", steps, 1L)
        val decoded = NexaRecordedPathCodec.decode(
            NexaRecordedPathCodec.encode(listOf(path))
        ).single()
        assertEquals(steps.map { it.kind }, decoded.steps.map { it.kind })
        assertEquals(steps[0].labels, decoded.steps[0].labels)
        assertEquals(steps[2].text, decoded.steps[2].text)
        // Formato antigo (5 campos) continua legível.
        val old = "teste\tcom.exemplo\t1\tclick|salvar||" +
            "|tocar em salvar"
        val oldDecoded = NexaRecordedPathCodec.decode(old).single()
        assertEquals("click", oldDecoded.steps.single().kind)
        assertTrue(oldDecoded.steps.single().scroll)
    }
}
