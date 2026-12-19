package com.nexus.nexa

import android.content.Context
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Autonomia por MAPEAMENTO de aplicativos (sem depender de IA).
 *
 * Desenho: cada tarefa conhecida vira um plano de passos por nome/função
 * do elemento (texto, descrição de acessibilidade ou id), nunca por
 * posição fixa na tela. O motor genérico mora no serviço de
 * acessibilidade ([NexaAccessibilityService.runAppPlan]): abrir o app,
 * esperar a tela, achar o elemento, tocar, digitar, rolar até achar e
 * voltar — cada passo com espera/timeout e verificação. Se um elemento
 * não aparece, a tarefa para e o Nexa fala o que não achou; nunca finge
 * que fez. O Gemini NÃO participa: ele continua sendo só a reserva para
 * frase que as regras não entendem (ver NexaAi).
 *
 * Onde o Android oferece caminho oficial mais confiável que tocar na
 * tela, o plano usa esse caminho e a acessibilidade só confirma/salva:
 * - Agenda: intent de inserir evento já preenchido + toque em Salvar.
 * - Keep: intent de compartilhar texto para o Keep + voltar (salva).
 * - Relógio: intents oficiais de alarme/timer/abrir alarmes.
 * - YouTube: deep link de busca + toque no primeiro resultado.
 * O resto (buscar, navegar, cronômetro, fixar nota...) é toque por
 * rótulo na tela do próprio app.
 *
 * Também mora aqui o "gravar caminho": o Fernando pede para gravar, faz
 * os toques num app e o Nexa guarda os rótulos tocados com um nome;
 * depois executa o caminho sozinho, sem IA. Só cliques são gravados
 * (texto digitado não), e só durante a gravação explícita.
 */

/** Passo de um plano de automação. [kind] é uma das constantes abaixo. */
data class NexaAutoStep(
    val kind: String,
    /** Rótulos alternativos (normalizados, pt/en); basta um casar. */
    val labels: List<String> = emptyList(),
    /** Sufixos de viewId alternativos (ex.: "fab", "search_button"). */
    val ids: List<String> = emptyList(),
    /** Texto a digitar (kind TYPE) ou pacote alvo (OPEN/WAIT_PACKAGE). */
    val text: String? = null,
    /** Descrição humana do passo, para progresso e falha honesta. */
    val description: String,
    val timeoutMs: Long = 6_000L,
    /** Passo que pode não existir nesta versão do app: pula sem falhar. */
    val optional: Boolean = false,
    /** Rolar a tela procurando o elemento antes de desistir. */
    val scroll: Boolean = false
) {
    companion object {
        const val OPEN_PACKAGE = "open_package"
        const val WAIT_PACKAGE = "wait_package"
        const val CLICK = "click"
        const val TYPE = "type"
        const val BACK = "back"
        const val WAIT_TEXT = "wait_text"
        const val FIRST_YOUTUBE_RESULT = "first_youtube_result"
        /** Esperar parado: [NexaAutoStep.text] = milissegundos. */
        const val WAIT_MS = "wait_ms"
        /**
         * Condição simples de caminho editado: se o elemento de
         * [NexaAutoStep.labels] aparecer (espera até o timeout), toca
         * nele; senão, volta. Nunca falha por não aparecer.
         */
        const val COND_CLICK_ELSE_BACK = "cond_click_else_back"
    }
}

/** Tarefa mapeada pedida por voz (parser -> executor). */
data class NexaAppTask(
    val app: String,
    val action: String,
    val text: String? = null,
    val hour: Int? = null,
    val minute: Int? = null,
    /** Deslocamento de dias para evento ("amanhã" = 1). */
    val dayOffset: Int = 0,
    val seconds: Int? = null,
    val items: List<String> = emptyList()
)

/** Plano pronto para o motor executar. */
data class NexaAppPlan(
    val title: String,
    val packageName: String,
    val appLabel: String,
    /**
     * Como o executor abre o app antes dos passos:
     * open_package | calendar_insert | keep_send | clock_alarm |
     * clock_timer | clock_show_alarms | youtube_search | none
     * ("none" = já está na tela certa, ex.: curtir o vídeo aberto).
     */
    val launch: String,
    val steps: List<NexaAutoStep>,
    val successText: String,
    /** false quando o caminho oficial dispensa acessibilidade. */
    val needsAccessibility: Boolean = true
)

/** Caminho gravado pelo Fernando tocando num app. */
data class NexaRecordedPath(
    val name: String,
    val packageName: String,
    val steps: List<NexaAutoStep>,
    val createdAt: Long = 0L
)

object NexaAppMaps {

    // Aplicativos-alvo do Fernando.
    const val APP_CALENDAR = "calendar"
    const val APP_CLOCK = "clock"
    const val APP_KEEP = "keep"
    const val APP_YOUTUBE = "youtube"

    const val PKG_CALENDAR = "com.google.android.calendar"
    const val PKG_CLOCK = "com.google.android.deskclock"
    const val PKG_KEEP = "com.google.android.keep"
    const val PKG_YOUTUBE = NexaYoutube.PACKAGE

    // Ações por app.
    const val CREATE_EVENT = "create_event"
    const val OPEN_TODAY = "open_today"
    const val OPEN_WEEK = "open_week"
    const val SEARCH_EVENT = "search_event"
    const val CREATE_ALARM = "create_alarm"
    const val CREATE_TIMER = "create_timer"
    const val OPEN_ALARMS = "open_alarms"
    const val STOPWATCH_START = "stopwatch_start"
    const val STOPWATCH_PAUSE = "stopwatch_pause"
    const val STOPWATCH_RESET = "stopwatch_reset"
    const val CREATE_NOTE = "create_note"
    const val CREATE_LIST = "create_list"
    const val SEARCH_NOTE = "search_note"
    const val PIN_NOTE = "pin_note"
    const val YOUTUBE_SEARCH_PLAY = "youtube_search_play"
    const val CANCEL = "cancel"
    const val RECORD_START = "record_start"
    const val RECORD_STOP = "record_stop"
    const val RECORD_RUN = "record_run"
    const val RECORD_LIST = "record_list"
    const val RECORD_DELETE = "record_delete"

    fun packageOf(app: String): String = when (app) {
        APP_CALENDAR -> PKG_CALENDAR
        APP_CLOCK -> PKG_CLOCK
        APP_KEEP -> PKG_KEEP
        APP_YOUTUBE -> PKG_YOUTUBE
        else -> app
    }

    fun labelOf(app: String): String = when (app) {
        APP_CALENDAR -> "Google Agenda"
        APP_CLOCK -> "Relógio"
        APP_KEEP -> "Google Keep"
        APP_YOUTUBE -> "YouTube"
        else -> app
    }

    // ---------------------------------------------------------- construtores

    private fun open(app: String) = NexaAutoStep(
        kind = NexaAutoStep.OPEN_PACKAGE,
        text = packageOf(app),
        description = "abrir o ${labelOf(app)}",
        timeoutMs = 8_000L
    )

    private fun waitPackage(app: String) = NexaAutoStep(
        kind = NexaAutoStep.WAIT_PACKAGE,
        text = packageOf(app),
        description = "esperar o ${labelOf(app)} abrir",
        timeoutMs = 8_000L
    )

    private fun click(
        description: String,
        labels: List<String>,
        ids: List<String> = emptyList(),
        optional: Boolean = false,
        scroll: Boolean = false,
        timeoutMs: Long = 6_000L
    ) = NexaAutoStep(
        kind = NexaAutoStep.CLICK,
        labels = labels,
        ids = ids,
        description = description,
        timeoutMs = timeoutMs,
        optional = optional,
        scroll = scroll
    )

    private fun type(
        description: String,
        text: String,
        labels: List<String>,
        ids: List<String> = emptyList()
    ) = NexaAutoStep(
        kind = NexaAutoStep.TYPE,
        labels = labels,
        ids = ids,
        text = text,
        description = description
    )

    private fun back(description: String = "voltar para salvar") = NexaAutoStep(
        kind = NexaAutoStep.BACK,
        description = description,
        timeoutMs = 3_000L
    )

    private val SEARCH_LABELS = listOf("pesquisar", "buscar", "search")
    private val SEARCH_IDS = listOf("search", "search_button", "action_search", "search_box")
    private val MENU_LABELS = listOf("mais opcoes", "more options", "menu", "abrir gaveta de navegacao", "navigation drawer")
    private val SAVE_LABELS = listOf("salvar", "save", "concluir", "done", "ok")
    private val SAVE_IDS = listOf("save", "action_save", "done", "save_button")

    /** Monta o plano da tarefa; null = tarefa desconhecida. */
    fun plan(task: NexaAppTask): NexaAppPlan? = when (task.app) {
        APP_CALENDAR -> calendarPlan(task)
        APP_CLOCK -> clockPlan(task)
        APP_KEEP -> keepPlan(task)
        APP_YOUTUBE -> youtubePlan(task)
        else -> null
    }

    // ------------------------------------------------------------- Agenda

    private fun calendarPlan(task: NexaAppTask): NexaAppPlan? = when (task.action) {
        CREATE_EVENT -> {
            val title = task.text?.takeIf { it.isNotBlank() } ?: "Novo evento"
            NexaAppPlan(
                title = "Criar evento na Agenda",
                packageName = PKG_CALENDAR,
                appLabel = labelOf(APP_CALENDAR),
                // Intent oficial já preenche título/data/hora; a
                // acessibilidade só toca em Salvar e confirma.
                launch = "calendar_insert",
                steps = listOf(
                    waitPackage(APP_CALENDAR),
                    click(
                        "tocar em Salvar na Agenda",
                        SAVE_LABELS, SAVE_IDS, timeoutMs = 8_000L
                    )
                ),
                successText = "Evento “$title” criado na Agenda."
            )
        }
        OPEN_TODAY -> NexaAppPlan(
            title = "Abrir hoje na Agenda",
            packageName = PKG_CALENDAR,
            appLabel = labelOf(APP_CALENDAR),
            launch = "open_package",
            steps = listOf(
                open(APP_CALENDAR),
                click(
                    "tocar em Hoje na Agenda",
                    listOf("hoje", "today"),
                    listOf("today", "go_to_today", "today_button"),
                    optional = true, timeoutMs = 3_000L
                )
            ),
            successText = "Agenda aberta em hoje."
        )
        OPEN_WEEK -> NexaAppPlan(
            title = "Abrir a semana na Agenda",
            packageName = PKG_CALENDAR,
            appLabel = labelOf(APP_CALENDAR),
            launch = "open_package",
            steps = listOf(
                open(APP_CALENDAR),
                click("abrir o menu da Agenda", MENU_LABELS, optional = true, timeoutMs = 3_000L),
                click(
                    "tocar em Semana na Agenda",
                    listOf("semana", "week", "visualizacao semanal"),
                    scroll = true
                )
            ),
            successText = "Agenda aberta na semana."
        )
        SEARCH_EVENT -> {
            val query = task.text.orEmpty()
            NexaAppPlan(
                title = "Buscar evento na Agenda",
                packageName = PKG_CALENDAR,
                appLabel = labelOf(APP_CALENDAR),
                launch = "open_package",
                steps = listOf(
                    open(APP_CALENDAR),
                    click("tocar em Pesquisar na Agenda", SEARCH_LABELS, SEARCH_IDS),
                    type(
                        "digitar “$query” na busca da Agenda", query,
                        listOf("pesquisar", "buscar", "search", "pesquisar eventos"),
                        SEARCH_IDS + listOf("search_src_text", "query")
                    ),
                    // Se o evento aparecer, abre; se não, a busca fica na
                    // tela para o Fernando ver (não é falha).
                    click(
                        "abrir o evento “$query”",
                        listOf(CommandParser.normalize(query)),
                        optional = true, scroll = true, timeoutMs = 4_000L
                    )
                ),
                successText = "Busquei “$query” na Agenda."
            )
        }
        else -> null
    }

    // ------------------------------------------------------------- Relógio

    private fun clockPlan(task: NexaAppTask): NexaAppPlan? = when (task.action) {
        CREATE_ALARM -> {
            val time = "%02d:%02d".format(task.hour ?: 7, task.minute ?: 0)
            NexaAppPlan(
                title = "Criar alarme no Relógio",
                packageName = PKG_CLOCK,
                appLabel = labelOf(APP_CLOCK),
                launch = "clock_alarm",
                steps = emptyList(),
                successText = "Alarme marcado para as $time no Relógio.",
                needsAccessibility = false
            )
        }
        CREATE_TIMER -> NexaAppPlan(
            title = "Criar timer no Relógio",
            packageName = PKG_CLOCK,
            appLabel = labelOf(APP_CLOCK),
            launch = "clock_timer",
            steps = emptyList(),
            successText = "Timer iniciado no Relógio.",
            needsAccessibility = false
        )
        OPEN_ALARMS -> NexaAppPlan(
            title = "Abrir alarmes no Relógio",
            packageName = PKG_CLOCK,
            appLabel = labelOf(APP_CLOCK),
            launch = "clock_show_alarms",
            steps = listOf(
                waitPackage(APP_CLOCK),
                click(
                    "tocar na aba Alarmes",
                    listOf("alarme", "alarmes", "alarm", "alarms"),
                    optional = true, timeoutMs = 3_000L
                )
            ),
            successText = "Alarmes abertos no Relógio."
        )
        STOPWATCH_START, STOPWATCH_PAUSE, STOPWATCH_RESET -> {
            val (buttonLabels, buttonIds, verb) = when (task.action) {
                STOPWATCH_START -> Triple(
                    listOf("iniciar", "start", "comecar", "retomar", "resume"),
                    listOf("start", "fab", "start_stop_button"), "iniciado"
                )
                STOPWATCH_PAUSE -> Triple(
                    listOf("pausar", "pause", "parar", "stop"),
                    listOf("pause", "fab", "start_stop_button"), "pausado"
                )
                else -> Triple(
                    listOf("redefinir", "reset", "zerar", "reiniciar"),
                    listOf("reset", "reset_button"), "zerado"
                )
            }
            NexaAppPlan(
                title = "Cronômetro no Relógio",
                packageName = PKG_CLOCK,
                appLabel = labelOf(APP_CLOCK),
                launch = "open_package",
                steps = listOf(
                    open(APP_CLOCK),
                    click(
                        "tocar na aba Cronômetro",
                        listOf("cronometro", "stopwatch"),
                        scroll = true
                    ),
                    click("tocar no botão do cronômetro", buttonLabels, buttonIds)
                ),
                successText = "Cronômetro $verb no Relógio."
            )
        }
        else -> null
    }

    // ---------------------------------------------------------------- Keep

    private fun keepPlan(task: NexaAppTask): NexaAppPlan? = when (task.action) {
        CREATE_NOTE -> {
            val text = task.text.orEmpty()
            NexaAppPlan(
                title = "Criar nota no Keep",
                packageName = PKG_KEEP,
                appLabel = labelOf(APP_KEEP),
                // Compartilhar texto para o Keep abre o editor já
                // preenchido; voltar salva a nota.
                launch = "keep_send",
                steps = listOf(waitPackage(APP_KEEP), back()),
                successText = "Nota criada no Keep: “$text”."
            )
        }
        CREATE_LIST -> {
            val items = task.items.ifEmpty {
                task.text.orEmpty().split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }
            }
            NexaAppPlan(
                title = "Criar lista no Keep",
                packageName = PKG_KEEP,
                appLabel = labelOf(APP_KEEP),
                launch = "keep_send",
                steps = listOf(
                    waitPackage(APP_KEEP),
                    // Transforma em caixas de seleção quando o menu
                    // oferece; se não oferecer, fica lista em linhas.
                    click("abrir o menu da nota", MENU_LABELS, optional = true, timeoutMs = 3_000L),
                    click(
                        "tocar em Caixas de seleção",
                        listOf("caixas de selecao", "show checkboxes", "mostrar caixas de selecao"),
                        optional = true, scroll = true, timeoutMs = 3_000L
                    ),
                    back()
                ),
                successText = "Lista criada no Keep com ${items.size} " +
                    if (items.size == 1) "item." else "itens."
            )
        }
        SEARCH_NOTE -> {
            val query = task.text.orEmpty()
            NexaAppPlan(
                title = "Buscar nota no Keep",
                packageName = PKG_KEEP,
                appLabel = labelOf(APP_KEEP),
                launch = "open_package",
                steps = listOf(
                    open(APP_KEEP),
                    click("tocar em Pesquisar no Keep", SEARCH_LABELS, SEARCH_IDS),
                    type(
                        "digitar “$query” na busca do Keep", query,
                        listOf("pesquisar notas", "pesquisar", "buscar", "search notes", "search"),
                        SEARCH_IDS + listOf("search_src_text", "query")
                    )
                ),
                successText = "Busquei “$query” no Keep."
            )
        }
        PIN_NOTE -> {
            val query = task.text.orEmpty()
            NexaAppPlan(
                title = "Fixar nota no Keep",
                packageName = PKG_KEEP,
                appLabel = labelOf(APP_KEEP),
                launch = "open_package",
                steps = listOf(
                    open(APP_KEEP),
                    click("tocar em Pesquisar no Keep", SEARCH_LABELS, SEARCH_IDS),
                    type(
                        "digitar “$query” na busca do Keep", query,
                        listOf("pesquisar notas", "pesquisar", "buscar", "search notes", "search"),
                        SEARCH_IDS + listOf("search_src_text", "query")
                    ),
                    click(
                        "abrir a nota “$query”",
                        listOf(CommandParser.normalize(query)),
                        scroll = true
                    ),
                    click(
                        "tocar em Fixar",
                        listOf("fixar", "pin", "fixar nota"),
                        listOf("pin", "menu_pin", "action_pin"),
                        optional = true, timeoutMs = 3_000L
                    ),
                    // Se o botão Fixar não estava na barra, tenta pelo menu.
                    click("abrir o menu da nota", MENU_LABELS, optional = true, timeoutMs = 2_500L),
                    click(
                        "tocar em Fixar no menu",
                        listOf("fixar", "pin", "fixar nota"),
                        listOf("pin", "menu_pin", "action_pin"),
                        optional = true, scroll = true, timeoutMs = 3_000L
                    ),
                    back("voltar da nota")
                ),
                successText = "Nota “$query” fixada no Keep."
            )
        }
        else -> null
    }

    // ------------------------------------------------------------- YouTube

    private fun youtubePlan(task: NexaAppTask): NexaAppPlan? = when (task.action) {
        YOUTUBE_SEARCH_PLAY -> {
            val query = task.text.orEmpty()
            NexaAppPlan(
                title = "Buscar e tocar no YouTube",
                packageName = PKG_YOUTUBE,
                appLabel = labelOf(APP_YOUTUBE),
                launch = "youtube_search",
                steps = listOf(
                    waitPackage(APP_YOUTUBE),
                    NexaAutoStep(
                        kind = NexaAutoStep.FIRST_YOUTUBE_RESULT,
                        description = "abrir o primeiro resultado de “$query”",
                        timeoutMs = 10_000L,
                        scroll = true
                    )
                ),
                successText = "Tocando o primeiro resultado de “$query” no YouTube."
            )
        }
        else -> null
    }

    /** Plano para repetir um caminho gravado pelo Fernando. */
    fun recordedPlan(path: NexaRecordedPath): NexaAppPlan = NexaAppPlan(
        title = "Caminho “${path.name}”",
        packageName = path.packageName,
        appLabel = path.packageName,
        launch = "open_package",
        steps = listOf(
            NexaAutoStep(
                kind = NexaAutoStep.OPEN_PACKAGE,
                text = path.packageName,
                description = "abrir o aplicativo do caminho",
                timeoutMs = 8_000L
            )
        ) + path.steps,
        successText = "Caminho “${path.name}” executado."
    )
}

/**
 * Serialização pura dos caminhos gravados (sem org.json, para os testes
 * de JVM rodarem sem o stub do Android). Campos escapados com
 * URLEncoder; separadores são caracteres que o escape nunca produz.
 */
object NexaRecordedPathCodec {

    private fun esc(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    private fun unesc(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: Exception) {
            value
        }

    fun encode(paths: List<NexaRecordedPath>): String =
        paths.joinToString("\n") { path ->
            val steps = path.steps.joinToString(";") { step ->
                // Campos extras (timeout/opcional/rolar) no fim: o
                // formato antigo de 5 campos continua legível.
                listOf(
                    esc(step.kind),
                    step.labels.joinToString(",") { esc(it) },
                    step.ids.joinToString(",") { esc(it) },
                    esc(step.text.orEmpty()),
                    esc(step.description),
                    step.timeoutMs.toString(),
                    if (step.optional) "1" else "0",
                    if (step.scroll) "1" else "0"
                ).joinToString("|")
            }
            listOf(
                esc(path.name), esc(path.packageName),
                path.createdAt.toString(), steps
            ).joinToString("\t")
        }

    fun decode(raw: String?): List<NexaRecordedPath> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size < 4) return@mapNotNull null
            val steps = parts[3].split(";").filter { it.isNotBlank() }
                .mapNotNull { chunk ->
                    val f = chunk.split("|")
                    if (f.size < 5) return@mapNotNull null
                    NexaAutoStep(
                        kind = unesc(f[0]),
                        labels = f[1].split(",").filter { it.isNotEmpty() }
                            .map { unesc(it) },
                        ids = f[2].split(",").filter { it.isNotEmpty() }
                            .map { unesc(it) },
                        text = unesc(f[3]).ifEmpty { null },
                        description = unesc(f[4]),
                        timeoutMs = f.getOrNull(5)?.toLongOrNull()
                            ?.takeIf { it > 0 } ?: 6_000L,
                        optional = f.getOrNull(6) == "1",
                        // Formato antigo não tinha o campo: rolava.
                        scroll = f.getOrNull(7)?.let { it == "1" } ?: true
                    )
                }
            NexaRecordedPath(
                name = unesc(parts[0]),
                packageName = unesc(parts[1]),
                steps = steps,
                createdAt = parts[2].toLongOrNull() ?: 0L
            )
        }
    }
}

/** Guarda os caminhos gravados só neste aparelho (prefs do Nexa). */
object NexaRecordedPathStore {

    private const val KEY = "caminhos_gravados_v1"

    fun load(context: Context): List<NexaRecordedPath> =
        NexaRecordedPathCodec.decode(
            context.getSharedPreferences(
                NexaAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE
            ).getString(KEY, null)
        )

    fun save(context: Context, paths: List<NexaRecordedPath>) {
        context.getSharedPreferences(
            NexaAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE
        ).edit().putString(KEY, NexaRecordedPathCodec.encode(paths)).apply()
    }

    fun find(context: Context, name: String): NexaRecordedPath? {
        val wanted = CommandParser.normalize(name)
        return load(context).firstOrNull {
            CommandParser.normalize(it.name) == wanted
        }
    }
}

/**
 * Edição de caminho gravado (puro, testável): o Fernando lista os
 * passos, troca o nome/texto de um passo, insere espera/digitação/
 * condição, apaga e reordena — sem gravar de novo e sem IA. Quem
 * mostra a tela é o MainActivity; aqui só transformações de lista.
 */
object NexaRecordedPathEditor {

    const val MAX_STEPS = 60

    /** Descrição curta e humana de um passo, para a lista de edição. */
    fun describe(step: NexaAutoStep): String = when (step.kind) {
        NexaAutoStep.CLICK ->
            "👆 Tocar em “${step.labels.firstOrNull()
                ?: step.ids.firstOrNull() ?: "?"}”"
        NexaAutoStep.TYPE ->
            "⌨️ Digitar “${step.text.orEmpty()}”" +
                (step.labels.firstOrNull()?.let { " no campo “$it”" } ?: "")
        NexaAutoStep.WAIT_MS -> {
            val seconds = (step.text?.toLongOrNull() ?: 0L) / 1000.0
            "⏱️ Esperar ${trimSeconds(seconds)}s"
        }
        NexaAutoStep.WAIT_TEXT ->
            "⏳ Esperar aparecer “${step.labels.firstOrNull().orEmpty()}”"
        NexaAutoStep.COND_CLICK_ELSE_BACK ->
            "🔀 Se aparecer “${step.labels.firstOrNull().orEmpty()}”, " +
                "toca; senão, volta"
        NexaAutoStep.BACK -> "↩️ Voltar"
        NexaAutoStep.OPEN_PACKAGE -> "📱 Abrir o aplicativo"
        else -> step.description
    }

    private fun trimSeconds(seconds: Double): String =
        if (seconds == Math.floor(seconds)) seconds.toLong().toString()
        else seconds.toString().replace('.', ',')

    /** Troca o nome procurado de um passo de toque/espera/condição. */
    fun withLabel(step: NexaAutoStep, label: String): NexaAutoStep {
        val clean = label.trim()
        if (clean.isBlank()) return step
        return step.copy(
            labels = listOf(CommandParser.normalize(clean)),
            description = when (step.kind) {
                NexaAutoStep.COND_CLICK_ELSE_BACK ->
                    "se aparecer “$clean”, tocar; senão, voltar"
                NexaAutoStep.WAIT_TEXT -> "esperar aparecer “$clean”"
                else -> "tocar em “$clean”"
            }
        )
    }

    /** Troca o texto digitado de um passo de digitação. */
    fun withText(step: NexaAutoStep, text: String): NexaAutoStep =
        step.copy(
            text = text,
            description = "digitar “$text”"
        )

    fun waitStep(seconds: Double): NexaAutoStep = NexaAutoStep(
        kind = NexaAutoStep.WAIT_MS,
        text = (seconds.coerceIn(0.0, 120.0) * 1000).toLong().toString(),
        description = "esperar ${trimSeconds(seconds)}s",
        timeoutMs = 1_000L,
        scroll = false
    )

    fun typeStep(text: String, fieldLabel: String? = null): NexaAutoStep =
        NexaAutoStep(
            kind = NexaAutoStep.TYPE,
            labels = fieldLabel?.trim()?.takeIf { it.isNotBlank() }
                ?.let { listOf(CommandParser.normalize(it)) } ?: emptyList(),
            text = text,
            description = "digitar “$text”",
            scroll = false
        )

    /** "Se aparecer X, toca; senão, volta" (espera até [waitSeconds]). */
    fun conditionStep(label: String, waitSeconds: Int = 4): NexaAutoStep =
        NexaAutoStep(
            kind = NexaAutoStep.COND_CLICK_ELSE_BACK,
            labels = listOf(CommandParser.normalize(label.trim())),
            description = "se aparecer “${label.trim()}”, tocar; senão, voltar",
            timeoutMs = waitSeconds.coerceIn(1, 30) * 1_000L,
            // Condição espera aparecer (pop-up/botão), sem rolar a
            // tela para longe do ponto onde o caminho estava.
            scroll = false
        )

    fun backStep(): NexaAutoStep = NexaAutoStep(
        kind = NexaAutoStep.BACK,
        description = "voltar",
        timeoutMs = 3_000L,
        scroll = false
    )

    /** Insere [step] na posição [index] (0..size), respeitando o teto. */
    fun insert(
        steps: List<NexaAutoStep>,
        index: Int,
        step: NexaAutoStep
    ): List<NexaAutoStep> {
        if (steps.size >= MAX_STEPS) return steps
        val at = index.coerceIn(0, steps.size)
        return steps.toMutableList().apply { add(at, step) }
    }

    fun replace(
        steps: List<NexaAutoStep>,
        index: Int,
        step: NexaAutoStep
    ): List<NexaAutoStep> {
        if (index !in steps.indices) return steps
        return steps.toMutableList().apply { this[index] = step }
    }

    fun delete(steps: List<NexaAutoStep>, index: Int): List<NexaAutoStep> {
        if (index !in steps.indices) return steps
        return steps.toMutableList().apply { removeAt(index) }
    }

    /** Move o passo [index] uma posição ([delta] -1 sobe, +1 desce). */
    fun move(
        steps: List<NexaAutoStep>,
        index: Int,
        delta: Int
    ): List<NexaAutoStep> {
        val target = index + delta
        if (index !in steps.indices || target !in steps.indices) return steps
        return steps.toMutableList().apply {
            val step = removeAt(index)
            add(target, step)
        }
    }
}
