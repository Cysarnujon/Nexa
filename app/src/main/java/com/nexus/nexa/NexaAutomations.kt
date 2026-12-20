package com.nexus.nexa

import android.content.Context
import android.content.SharedPreferences
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/**
 * Automações "quando / se / faça" do Nexa, condições em texto simples,
 * variáveis para frases, sugestões proativas e modelos de casa inteligente.
 *
 * Como se encaixa no que já existe:
 * - Reaproveita os gatilhos de [NexaTrigger] ("fone", "wifi", "bluetooth",
 *   "app") e acrescenta eventos de bateria/carregador/tela. O casamento dos
 *   tipos antigos continua sendo [NexaMemoryCodec.triggerMatches].
 * - O alvo ([NexaAutomation.targetName]) é o nome de uma rotina
 *   ([NexaRoutine]) ou de uma ação personalizada ([NexaCustomAction]); quem
 *   executa é o executor/UI, este arquivo só decide *se* deve disparar.
 * - Persistência no mesmo SharedPreferences "nexa", chaves próprias, mesmo
 *   codec de campos URL-encoded separados por "|" das rotinas/memória.
 *
 * Regra de ouro: toda a lógica de decisão (codec, condições, variáveis,
 * sugestões, casamento de gatilho) é pura e testável sem Android. Só os
 * stores e a descoberta mDNS tocam o Android, e nenhum deles executa
 * comando por conta própria — sugestão é só sugestão, automação só vira
 * "deve disparar" para o executor confirmar/executar.
 */

// ======================================================================
// Modelo de automação: quando (gatilho) + se (condição) + faça (alvo)
// ======================================================================

/**
 * Uma automação. [id] vazio ao salvar = gerar um novo (o store devolve a
 * cópia salva, com id). [triggerType] é um dos tipos de
 * [NexaAutomationTriggers] (aceita variações em pt-BR, o store
 * canonicaliza). [triggerValue]: SSID, nome Bluetooth, app, ou o limite
 * em % para "bateria_baixa" (vazio = 20). [conditionText] é a condição em
 * texto simples de [NexaConditions] (vazio = sempre). [targetName] é o
 * nome da rotina ou da ação personalizada a executar.
 */
data class NexaAutomation(
    val id: String,
    val name: String,
    val triggerType: String,
    val triggerValue: String,
    val conditionText: String,
    val targetName: String,
    val enabled: Boolean = true
)

/**
 * Tipos de gatilho conhecidos, canonicalização de variações em pt-BR,
 * rótulos para a UI e o casamento puro evento x automação.
 *
 * Tipos antigos (já ouvidos pelo serviço de acessibilidade): "fone",
 * "wifi", "bluetooth", "app". Novos: "bateria_baixa" (valor = limite em
 * %, dispara quando a bateria está no limite ou abaixo), "bateria_cheia"
 * (100%), "carregador_conectado", "carregador_desconectado", "tela_ligada"
 * e "tela_desligada" (estes quatro sem valor).
 */
object NexaAutomationTriggers {

    const val FONE = "fone"
    const val WIFI = "wifi"
    const val BLUETOOTH = "bluetooth"
    const val APP = "app"
    const val BATERIA_BAIXA = "bateria_baixa"
    const val BATERIA_CHEIA = "bateria_cheia"
    const val CARREGADOR_CONECTADO = "carregador_conectado"
    const val CARREGADOR_DESCONECTADO = "carregador_desconectado"
    const val TELA_LIGADA = "tela_ligada"
    const val TELA_DESLIGADA = "tela_desligada"

    /** Limite usado quando "bateria_baixa" vem sem valor. */
    const val DEFAULT_LOW_BATTERY_PERCENT = 20

    val ALL: List<String> = listOf(
        FONE, WIFI, BLUETOOTH, APP,
        BATERIA_BAIXA, BATERIA_CHEIA,
        CARREGADOR_CONECTADO, CARREGADOR_DESCONECTADO,
        TELA_LIGADA, TELA_DESLIGADA
    )

    /** Rótulo curto para listas/seletores da UI. */
    fun label(type: String): String = when (canonical(type)) {
        FONE -> "Fone conectado"
        WIFI -> "Wi-Fi conectado"
        BLUETOOTH -> "Bluetooth conectado"
        APP -> "Aplicativo aberto"
        BATERIA_BAIXA -> "Bateria baixa"
        BATERIA_CHEIA -> "Bateria cheia"
        CARREGADOR_CONECTADO -> "Carregador conectado"
        CARREGADOR_DESCONECTADO -> "Carregador desconectado"
        TELA_LIGADA -> "Tela ligada"
        TELA_DESLIGADA -> "Tela desligada"
        else -> type.trim().ifEmpty { "Gatilho" }
    }

    /** O tipo precisa de valor (SSID, aparelho, app ou limite %)? */
    fun needsValue(type: String): Boolean =
        canonical(type) in setOf(WIFI, BLUETOOTH, APP, BATERIA_BAIXA)

    /** Dica do campo de valor para a UI (vazio = sem campo). */
    fun valueHint(type: String): String = when (canonical(type)) {
        WIFI -> "Nome da rede (SSID), ex.: Casa"
        BLUETOOTH -> "Nome do aparelho, ex.: Fone do carro"
        APP -> "Nome ou pacote do app, ex.: WhatsApp"
        BATERIA_BAIXA -> "Limite em %, ex.: 20"
        else -> ""
    }

    /**
     * Forma canônica do tipo: aceita "bateria baixa", "carregador plugado",
     * "tela acesa", "Wi-Fi", "fone de ouvido" etc. Tipo desconhecido volta
     * compactado (sem espaço/acento), para a validação poder recusar.
     * Atenção à ordem: "desconectado" contém "conectado" e "desligada"
     * contém "ligada", então os negativos são testados primeiro.
     */
    fun canonical(raw: String): String {
        val normalized = NexaMemoryCodec.normalize(raw)
        val tokens = normalized.split(" ").filter { it.isNotEmpty() }
        val compact = normalized.replace(" ", "")
        return when {
            compact in ALL -> compact
            "bateria" in tokens && tokens.any {
                it in setOf("baixa", "fraca", "acabando", "descendo")
            } -> BATERIA_BAIXA
            "bateria" in tokens && tokens.any {
                it in setOf("cheia", "completa", "carregada", "total")
            } -> BATERIA_CHEIA
            tokens.any { it.startsWith("carregador") || it == "plugado" || it == "desplugado" } &&
                tokens.any {
                    it in setOf("desconectado", "desplugado", "removido", "tirou", "saiu")
                } -> CARREGADOR_DESCONECTADO
            tokens.any { it.startsWith("carregador") || it == "plugado" } ->
                CARREGADOR_CONECTADO
            "tela" in tokens && tokens.any {
                it in setOf("desligada", "apagada", "escura", "fechada")
            } -> TELA_DESLIGADA
            "tela" in tokens && tokens.any {
                it in setOf("ligada", "acesa", "acendeu", "aberta")
            } -> TELA_LIGADA
            // Tipos antigos: mesma canonicalização da memória.
            else -> NexaMemoryCodec.canonicalTriggerType(raw)
        }
    }

    /** Erro descritivo do par tipo/valor, ou null se estiver válido. */
    fun validate(type: String, value: String): String? {
        val canonicalType = canonical(type)
        if (canonicalType !in ALL) {
            return "tipo de gatilho desconhecido: “${type.trim()}”. " +
                "Use um destes: ${ALL.joinToString(", ")}."
        }
        val cleanValue = value.trim()
        return when (canonicalType) {
            WIFI, BLUETOOTH, APP ->
                if (cleanValue.isEmpty()) {
                    "o gatilho “${label(canonicalType)}” precisa de um valor " +
                        "(${valueHint(canonicalType).lowercase()})."
                } else {
                    null
                }
            BATERIA_BAIXA -> {
                if (cleanValue.isEmpty()) {
                    null // vazio = limite padrão de 20%
                } else {
                    val percent = parsePercent(cleanValue)
                    if (percent == null || percent !in 1..100) {
                        "o limite da bateria baixa precisa ser um número de 1 a 100 " +
                            "(ex.: 20). Recebi: “$cleanValue”."
                    } else {
                        null
                    }
                }
            }
            else -> null
        }
    }

    /** Limite efetivo de "bateria_baixa" (valor inválido/vazio = padrão). */
    fun lowBatteryThreshold(value: String): Int =
        parsePercent(value)?.takeIf { it in 1..100 } ?: DEFAULT_LOW_BATTERY_PERCENT

    private fun parsePercent(value: String): Int? =
        value.filter { it.isDigit() }.toIntOrNull()

    /**
     * O evento casa com o gatilho da automação? (Não olha condição nem o
     * liga/desliga — isso é [NexaAutomations.shouldFire].)
     *
     * Tipos antigos delegam para [NexaMemoryCodec.triggerMatches] (mesma
     * regra de SSID/app com contenção normalizada). Para bateria, o
     * percentual vem de [batteryPercent] ou, se nulo, dos dígitos de
     * [eventValue]; sem percentual conhecido, "bateria_baixa" não casa
     * (não chuta) e "bateria_cheia" confia no evento. Carregador e tela
     * casam só pelo tipo do evento — quem ouve o Android é o executor
     * (ACTION_POWER_CONNECTED, ACTION_SCREEN_ON etc.).
     */
    fun matches(
        automation: NexaAutomation,
        eventType: String,
        eventValue: String,
        batteryPercent: Int? = null
    ): Boolean {
        val type = canonical(automation.triggerType)
        if (type !in ALL || canonical(eventType) != type) return false
        return when (type) {
            FONE, WIFI, BLUETOOTH, APP -> NexaMemoryCodec.triggerMatches(
                NexaTrigger(
                    id = 0L,
                    type = type,
                    value = automation.triggerValue,
                    routineName = automation.targetName,
                    enabled = true
                ),
                eventType,
                eventValue
            )
            BATERIA_BAIXA -> {
                val percent = batteryPercent ?: parsePercent(eventValue)
                percent != null && percent <= lowBatteryThreshold(automation.triggerValue)
            }
            BATERIA_CHEIA -> {
                val percent = batteryPercent ?: parsePercent(eventValue)
                percent == null || percent >= 100
            }
            else -> true // carregador conectado/desconectado, tela ligada/desligada
        }
    }
}

/**
 * Codec puro das automações: um registro por linha, campos separados por
 * "|" e escapados com URLEncoder (mesmo esquema de rotinas/memória).
 * Linha corrompida é ignorada na leitura, não derruba o resto.
 * Formato: id|nome|tipo|valor|condição|alvo|ligada(1/0)
 */
object NexaAutomationCodec {

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun encode(automations: List<NexaAutomation>): String =
        automations.joinToString("\n") { automation ->
            listOf(
                enc(automation.id),
                enc(automation.name),
                enc(automation.triggerType),
                enc(automation.triggerValue),
                enc(automation.conditionText),
                enc(automation.targetName),
                if (automation.enabled) "1" else "0"
            ).joinToString("|")
        }

    fun decode(raw: String): List<NexaAutomation> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 7) return@mapNotNull null
            NexaAutomation(
                id = dec(parts[0]),
                name = dec(parts[1]),
                triggerType = dec(parts[2]),
                triggerValue = dec(parts[3]),
                conditionText = dec(parts[4]),
                targetName = dec(parts[5]),
                enabled = parts[6] == "1"
            )
        }
}

/**
 * Decisão pura de disparo + validação e descrição para a UI.
 * É aqui que "quando + se" vira um sim/não para o executor.
 */
object NexaAutomations {

    /**
     * Erro descritivo da automação inteira (nome, alvo, gatilho, condição),
     * ou null se pode salvar/disparar. A UI mostra esse texto como está.
     */
    fun validate(automation: NexaAutomation): String? {
        if (automation.name.trim().isEmpty()) return "a automação precisa de um nome."
        if (automation.targetName.trim().isEmpty()) {
            return "a automação precisa de uma rotina ou ação para executar."
        }
        NexaAutomationTriggers.validate(automation.triggerType, automation.triggerValue)
            ?.let { return it }
        return NexaConditions.validate(automation.conditionText)
    }

    /**
     * Deve disparar agora? Ligada + evento casa com o gatilho + condição
     * verdadeira no [context]. Condição inválida ou dado desconhecido no
     * contexto (bateria/Wi-Fi/carregador nulos) = não dispara.
     *
     * Quem chama é o executor ao ouvir um evento; ele ainda deve aplicar
     * o anti-rajada dele (ex.: no máximo 1x/min por automação, como já faz
     * com gatilhos) e resolver [NexaAutomation.targetName] para rotina ou
     * ação personalizada antes de executar.
     */
    fun shouldFire(
        automation: NexaAutomation,
        eventType: String,
        eventValue: String,
        context: NexaAutomationContext
    ): Boolean {
        if (!automation.enabled) return false
        if (!NexaAutomationTriggers.matches(
                automation, eventType, eventValue, context.batteryPercent
            )
        ) {
            return false
        }
        return NexaConditions.evaluate(automation.conditionText, context)
    }

    /** As automações da lista que devem disparar para este evento. */
    fun firing(
        automations: List<NexaAutomation>,
        eventType: String,
        eventValue: String,
        context: NexaAutomationContext
    ): List<NexaAutomation> =
        automations.filter { shouldFire(it, eventType, eventValue, context) }

    /** Frase legível para a UI/fala: "Quando …, se …, executar “…”." */
    fun describe(automation: NexaAutomation): String {
        val type = NexaAutomationTriggers.canonical(automation.triggerType)
        val whenPart = when (type) {
            NexaAutomationTriggers.WIFI ->
                "conectar no Wi-Fi ${automation.triggerValue.trim()}"
            NexaAutomationTriggers.BLUETOOTH ->
                "conectar o Bluetooth ${automation.triggerValue.trim()}"
            NexaAutomationTriggers.APP ->
                "abrir o aplicativo ${automation.triggerValue.trim()}"
            NexaAutomationTriggers.FONE -> "conectar um fone"
            NexaAutomationTriggers.BATERIA_BAIXA ->
                "a bateria chegar a " +
                    "${NexaAutomationTriggers.lowBatteryThreshold(automation.triggerValue)}% ou menos"
            NexaAutomationTriggers.BATERIA_CHEIA -> "a bateria encher (100%)"
            NexaAutomationTriggers.CARREGADOR_CONECTADO -> "conectar o carregador"
            NexaAutomationTriggers.CARREGADOR_DESCONECTADO -> "desconectar o carregador"
            NexaAutomationTriggers.TELA_LIGADA -> "ligar a tela"
            NexaAutomationTriggers.TELA_DESLIGADA -> "desligar a tela"
            else -> "acontecer “${automation.triggerType.trim()}”"
        }
        val condition = automation.conditionText.trim()
        val conditionPart = if (condition.isEmpty()) "" else ", se $condition"
        val statePart = if (automation.enabled) "" else " (desligada)"
        return "Quando $whenPart$conditionPart, executar " +
            "“${automation.targetName.trim()}”.$statePart"
    }
}

/**
 * CRUD das automações no SharedPreferences "nexa" (chave própria).
 * Operações sincronizadas e com apply(), como o resto do app.
 */
object NexaAutomationStore {

    private const val PREFS = "nexa"
    private const val KEY_AUTOMATIONS = "automacoes_v1"
    private const val MAX_AUTOMATIONS = 100

    private val lock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(p: SharedPreferences): MutableList<NexaAutomation> {
        val raw = try {
            p.getString(KEY_AUTOMATIONS, "") ?: ""
        } catch (_: ClassCastException) {
            ""
        }
        return NexaAutomationCodec.decode(raw).toMutableList()
    }

    private fun saveAll(p: SharedPreferences, automations: List<NexaAutomation>) {
        p.edit()
            .putString(KEY_AUTOMATIONS, NexaAutomationCodec.encode(automations))
            .apply()
    }

    fun newId(): String =
        "automacao-${System.currentTimeMillis().toString(36)}-" +
            (0..9999).random().toString(36)

    /** Todas as automações, ordenadas por nome (sem acento/caixa). */
    fun all(context: Context): List<NexaAutomation> = synchronized(lock) {
        load(prefs(context)).sortedWith(
            compareBy<NexaAutomation> { NexaMemoryCodec.normalize(it.name) }
                .thenBy { it.id }
        )
    }

    fun get(context: Context, id: String): NexaAutomation? =
        all(context).firstOrNull { it.id == id }

    /**
     * Salva (ou atualiza, se o id já existir). Id vazio ganha um novo.
     * O tipo é canonicalizado e os textos são aparados. Retorna a cópia
     * salva, ou null se [NexaAutomations.validate] recusar — a UI deve
     * validar antes para mostrar o motivo ao usuário.
     */
    fun save(context: Context, automation: NexaAutomation): NexaAutomation? =
        synchronized(lock) {
            val cleaned = automation.copy(
                name = automation.name.trim(),
                triggerType = NexaAutomationTriggers.canonical(automation.triggerType),
                triggerValue = automation.triggerValue.trim(),
                conditionText = automation.conditionText.trim(),
                targetName = automation.targetName.trim()
            )
            if (NexaAutomations.validate(cleaned) != null) return null
            val p = prefs(context)
            val automations = load(p)
            val saved = if (cleaned.id.isBlank()) cleaned.copy(id = newId()) else cleaned
            val index = automations.indexOfFirst { it.id == saved.id }
            if (index >= 0) {
                automations[index] = saved
            } else {
                if (automations.size >= MAX_AUTOMATIONS) return null
                automations.add(saved)
            }
            saveAll(p, automations)
            saved
        }

    /** Apaga pelo id. Retorna true se existia. */
    fun delete(context: Context, id: String): Boolean = synchronized(lock) {
        val p = prefs(context)
        val automations = load(p)
        val removed = automations.removeAll { it.id == id }
        if (removed) saveAll(p, automations)
        removed
    }

    /** Liga/desliga pelo id. Retorna true se existia. */
    fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        synchronized(lock) {
            val p = prefs(context)
            val automations = load(p)
            val index = automations.indexOfFirst { it.id == id }
            if (index < 0) return false
            automations[index] = automations[index].copy(enabled = enabled)
            saveAll(p, automations)
            true
        }

    /** Alterna o liga/desliga. Retorna o novo estado, ou null se não existe. */
    fun toggle(context: Context, id: String): Boolean? = synchronized(lock) {
        val p = prefs(context)
        val automations = load(p)
        val index = automations.indexOfFirst { it.id == id }
        if (index < 0) return null
        val newState = !automations[index].enabled
        automations[index] = automations[index].copy(enabled = newState)
        saveAll(p, automations)
        newState
    }

    /**
     * Atalho do executor: automações salvas que devem disparar para este
     * evento neste contexto. Não executa nada — só decide.
     */
    fun firing(
        context: Context,
        eventType: String,
        eventValue: String,
        automationContext: NexaAutomationContext
    ): List<NexaAutomation> =
        NexaAutomations.firing(all(context), eventType, eventValue, automationContext)
}

// ======================================================================
// Condições em texto simples ("se ...")
// ======================================================================

/**
 * Fotografia pura do aparelho no instante do evento, montada pelo
 * executor (bateria, relógio, SSID, carregador). Campo nulo = "não sei":
 * condição que depende dele avalia falso (não dispara no escuro).
 * [weekday] usa as constantes [Calendar.SUNDAY]..[Calendar.SATURDAY].
 */
data class NexaAutomationContext(
    val batteryPercent: Int? = null,
    val weekday: Int,
    val hour: Int,
    val minute: Int = 0,
    val wifiSsid: String? = null,
    val charging: Boolean? = null
) {
    /** Minutos desde a meia-noite, para comparar horários. */
    val minutesOfDay: Int get() = hour * 60 + minute

    companion object {
        /** Monta a partir de um [Calendar] (o executor passa o de agora). */
        fun fromCalendar(
            calendar: Calendar,
            batteryPercent: Int? = null,
            wifiSsid: String? = null,
            charging: Boolean? = null
        ): NexaAutomationContext = NexaAutomationContext(
            batteryPercent = batteryPercent,
            weekday = calendar.get(Calendar.DAY_OF_WEEK),
            hour = calendar.get(Calendar.HOUR_OF_DAY),
            minute = calendar.get(Calendar.MINUTE),
            wifiSsid = wifiSsid,
            charging = charging
        )
    }
}

/** Uma condição simples já interpretada. Todas de uma frase valem juntas (E). */
sealed class NexaCondition {
    abstract fun matches(context: NexaAutomationContext): Boolean

    /** Texto curto para a UI confirmar o que entendeu. */
    abstract fun describe(): String

    /** Bateria acima de [percent] (estrito) ou pelo menos [percent]. */
    data class BatteryAbove(val percent: Int, val inclusive: Boolean) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean {
            val battery = context.batteryPercent ?: return false
            return if (inclusive) battery >= percent else battery > percent
        }

        override fun describe(): String =
            if (inclusive) "bateria de $percent% para cima" else "bateria acima de $percent%"
    }

    /** Bateria abaixo de [percent] (estrito) ou no máximo [percent]. */
    data class BatteryBelow(val percent: Int, val inclusive: Boolean) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean {
            val battery = context.batteryPercent ?: return false
            return if (inclusive) battery <= percent else battery < percent
        }

        override fun describe(): String =
            if (inclusive) "bateria de $percent% para baixo" else "bateria abaixo de $percent%"
    }

    /** Segunda a sexta. */
    object Weekday : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.weekday in Calendar.MONDAY..Calendar.FRIDAY

        override fun describe(): String = "dia de semana"
    }

    /** Sábado ou domingo. */
    object Weekend : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.weekday == Calendar.SATURDAY || context.weekday == Calendar.SUNDAY

        override fun describe(): String = "fim de semana"
    }

    /** Um dia específico ([Calendar.SUNDAY]..[Calendar.SATURDAY]). */
    data class OnWeekday(val weekday: Int) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.weekday == weekday

        override fun describe(): String = NexaVariables.weekdayName(weekday)
    }

    /**
     * Entre [startMinutes] (inclusive) e [endMinutes] (exclusive), em
     * minutos desde a meia-noite. Se o fim é menor/igual ao início, a
     * faixa atravessa a meia-noite ("entre 22 e 6").
     */
    data class HourBetween(val startMinutes: Int, val endMinutes: Int) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean {
            val now = context.minutesOfDay
            return if (endMinutes > startMinutes) {
                now in startMinutes until endMinutes
            } else {
                now >= startMinutes || now < endMinutes
            }
        }

        override fun describe(): String =
            "entre ${formatMinutes(startMinutes)} e ${formatMinutes(endMinutes)}"
    }

    /** A partir de [minutes] (inclusive): "depois das 22" vale às 22:00. */
    data class After(val minutes: Int) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.minutesOfDay >= minutes

        override fun describe(): String = "depois das ${formatMinutes(minutes)}"
    }

    /** Antes de [minutes] (exclusive): "antes das 7" não vale às 7:00. */
    data class Before(val minutes: Int) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.minutesOfDay < minutes

        override fun describe(): String = "antes das ${formatMinutes(minutes)}"
    }

    /**
     * No Wi-Fi [ssid] (comparação normalizada com contenção, igual ao
     * gatilho: "Casa" casa com "Casa_5G"). SSID vazio = qualquer Wi-Fi.
     */
    data class Wifi(val ssid: String) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean {
            val current = context.wifiSsid?.trim()?.trim('"')
                ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
                ?: return false
            if (ssid.isBlank()) return true
            val wanted = NexaMemoryCodec.normalize(ssid)
            val actual = NexaMemoryCodec.normalize(current)
            if (wanted.isEmpty() || actual.isEmpty()) return false
            if (wanted == actual) return true
            if (minOf(wanted.length, actual.length) < 2) return false
            return actual.contains(wanted) || wanted.contains(actual)
        }

        override fun describe(): String =
            if (ssid.isBlank()) "em qualquer Wi-Fi" else "no Wi-Fi $ssid"
    }

    /** Sem Wi-Fi (SSID desconhecido/ausente conta como sem Wi-Fi). */
    object NoWifi : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.wifiSsid.isNullOrBlank() ||
                context.wifiSsid.trim().trim('"') == "<unknown ssid>"

        override fun describe(): String = "sem Wi-Fi"
    }

    /** Carregando ([charging] true) ou fora do carregador (false). */
    data class Charging(val charging: Boolean) : NexaCondition() {
        override fun matches(context: NexaAutomationContext): Boolean =
            context.charging != null && context.charging == charging

        override fun describe(): String =
            if (charging) "carregando" else "fora do carregador"
    }

    companion object {
        internal fun formatMinutes(minutes: Int): String =
            "%02d:%02d".format(minutes / 60, minutes % 60)
    }
}

/** Resultado da leitura de uma condição: lista (E entre elas) ou erro. */
data class NexaConditionParse(
    val conditions: List<NexaCondition>,
    val error: String?
) {
    val isValid: Boolean get() = error == null
}

/**
 * Parser/avaliador puro das condições em texto simples.
 *
 * Formatos aceitos (sem acento/caixa, combináveis com "e", "," ou ";"):
 * - "bateria acima de 50" / "bateria abaixo de 20" (% opcional),
 *   "bateria pelo menos 80", "bateria no máximo 30"
 * - "dia de semana" / "dias úteis", "fim de semana", dia pelo nome
 *   ("segunda", "na sexta-feira", "sábado"...)
 * - "entre 8 e 18", "das 8 às 18", "entre 22 e 6" (atravessa a noite),
 *   "depois das 22", "a partir das 22:30", "antes das 7", "até as 7"
 * - "wifi Casa", "no wifi Casa", "conectado no wifi Casa", "wifi"
 *   (qualquer rede), "sem wifi"
 * - "carregando" / "no carregador", "fora do carregador" / "desplugado"
 * - vazio = sempre verdadeiro. Prefixo "se"/"somente se" é ignorado.
 *
 * Exemplo: "dia de semana e entre 8 e 18 e bateria acima de 50".
 *
 * Limites: só E (sem "ou" nem parênteses); o SSID não pode conter " e "
 * (seria lido como separador); horário sem minuto é hora cheia.
 */
object NexaConditions {

    /** Ajuda curta para mostrar embaixo do campo de condição. */
    val HELP_TEXT = """
        Condição opcional, em texto simples. Exemplos:
        • bateria acima de 50
        • bateria abaixo de 20
        • dia de semana / fim de semana
        • entre 8 e 18 / depois das 22 / antes das 7
        • wifi Casa
        Combine com "e": dia de semana e entre 8 e 18.
        Vazio = sempre que o gatilho acontecer.
    """.trimIndent()

    val EXAMPLES: List<String> = listOf(
        "",
        "dia de semana",
        "fim de semana",
        "entre 8 e 18",
        "depois das 22",
        "antes das 7",
        "bateria acima de 50",
        "bateria abaixo de 20",
        "wifi Casa",
        "dia de semana e entre 8 e 18"
    )

    private const val ERROR_SUFFIX =
        "Exemplos: “bateria acima de 50”, “dia de semana”, “entre 8 e 18”, " +
            "“depois das 22”, “wifi Casa”, combináveis com “e”."

    /**
     * Lê [text]. Vazio = lista vazia válida (sempre). Qualquer pedaço não
     * reconhecido invalida a condição inteira, com erro descritivo — é
     * melhor não disparar do que disparar entendendo errado.
     */
    fun parse(text: String): NexaConditionParse {
        var clean = text.trim().trimEnd('.', '!', '?').trim()
        if (clean.isEmpty()) return NexaConditionParse(emptyList(), null)
        // Prefixos de fala: "se ...", "somente se ...", "apenas se ...".
        clean = Regex("(?i)^(somente|apenas|só|so)?\\s*se\\s+")
            .replace(clean, "").trim()
        if (clean.isEmpty()) return NexaConditionParse(emptyList(), null)

        // Protege o "e" de "entre 8 e 18" antes de separar por "e":
        // vira "entre 8 as 18", que o parser de horário também aceita.
        val protectedText = Regex(
            "(?i)\\bentre\\s+(\\d{1,2}(?::\\d{2}|h\\d{0,2})?)\\s+e\\s+" +
                "(\\d{1,2}(?::\\d{2}|h\\d{0,2})?)"
        ).replace(clean) { match ->
            "entre ${match.groupValues[1]} as ${match.groupValues[2]}"
        }

        val parts = protectedText
            .split(Regex("(?i)\\s+(?:e|&&)\\s+|[,;]"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return NexaConditionParse(emptyList(), null)

        val conditions = mutableListOf<NexaCondition>()
        for (part in parts) {
            val condition = parsePart(part)
                ?: return NexaConditionParse(
                    emptyList(),
                    "não entendi a condição “$part”. $ERROR_SUFFIX"
                )
            conditions.add(condition)
        }
        return NexaConditionParse(conditions, null)
    }

    /** Erro descritivo da condição, ou null se válida (vazia é válida). */
    fun validate(text: String): String? = parse(text).error

    /**
     * A condição vale neste contexto? Vazia = true; inválida = false
     * (não dispara); dado desconhecido no contexto = false.
     */
    fun evaluate(text: String, context: NexaAutomationContext): Boolean {
        val parsed = parse(text)
        if (!parsed.isValid) return false
        return evaluate(parsed.conditions, context)
    }

    /** Avalia condições já lidas (todas precisam valer). */
    fun evaluate(
        conditions: List<NexaCondition>,
        context: NexaAutomationContext
    ): Boolean = conditions.all { it.matches(context) }

    /** "Entendi: dia de semana e entre 08:00 e 18:00." para a UI. */
    fun describe(text: String): String {
        val parsed = parse(text)
        return when {
            parsed.error != null -> parsed.error
            parsed.conditions.isEmpty() -> "sempre que o gatilho acontecer"
            else -> parsed.conditions.joinToString(" e ") { it.describe() }
        }
    }

    // ---- leitura de um pedaço -------------------------------------------

    private val WEEKDAY_NAMES = mapOf(
        "domingo" to Calendar.SUNDAY,
        "segunda" to Calendar.MONDAY, "segunda feira" to Calendar.MONDAY,
        "terca" to Calendar.TUESDAY, "terca feira" to Calendar.TUESDAY,
        "quarta" to Calendar.WEDNESDAY, "quarta feira" to Calendar.WEDNESDAY,
        "quinta" to Calendar.THURSDAY, "quinta feira" to Calendar.THURSDAY,
        "sexta" to Calendar.FRIDAY, "sexta feira" to Calendar.FRIDAY,
        "sabado" to Calendar.SATURDAY
    )

    private fun parsePart(rawPart: String): NexaCondition? {
        val part = NexaMemoryCodec.normalize(rawPart)
        if (part.isEmpty()) return null

        // Wi-Fi primeiro: o SSID vem do texto original (preserva o nome).
        parseWifi(rawPart, part)?.let { return it }
        if (part in setOf("sem wifi", "fora do wifi", "desconectado do wifi")) {
            return NexaCondition.NoWifi
        }

        // Bateria.
        parseBattery(part)?.let { return it }
        if (part.startsWith("bateria")) return null // falou bateria, mas torto

        // Dia da semana / fim de semana / dia pelo nome.
        when (part) {
            "dia de semana", "dias de semana", "dia util", "dias uteis" ->
                return NexaCondition.Weekday
            "fim de semana", "final de semana", "fins de semana" ->
                return NexaCondition.Weekend
        }
        val dayName = part.removePrefix("na ").removePrefix("no ")
            .removePrefix("em ").trim()
        WEEKDAY_NAMES[dayName]?.let { return NexaCondition.OnWeekday(it) }

        // Carregador.
        when (part) {
            "carregando", "no carregador", "plugado", "conectado no carregador",
            "com carregador" -> return NexaCondition.Charging(true)
            "fora do carregador", "sem carregador", "desplugado",
            "nao carregando", "desconectado do carregador" ->
                return NexaCondition.Charging(false)
        }

        // Horários. A normalização troca ":" por espaço: "22:30" -> "22 30",
        // e "22h30" continua "22h30"; os padrões aceitam os dois.
        parseHourBetween(part)?.let { return it }
        parseAfterBefore(part)?.let { return it }

        return null
    }

    private fun parseWifi(rawPart: String, normalizedPart: String): NexaCondition? {
        if (!normalizedPart.contains("wifi")) return null
        // Extrai o SSID do original: tudo depois de "wifi" (com ou sem hífen).
        val match = Regex("(?i)wi-?fi\\b\\s*(.*)$").find(rawPart.trim())
            ?: return null
        val before = NexaMemoryCodec.normalize(rawPart.substring(0, match.range.first))
        val allowedBefore = setOf(
            "", "no", "na", "em", "conectado", "conectada", "conectado no",
            "conectada no", "conectado ao", "conectado a", "no wifi"
        )
        if (before !in allowedBefore) return null
        val ssid = match.groupValues[1].trim().trim('"', '\'', '.', '!', '?').trim()
        // "wifi conectado" sem nome = qualquer rede.
        val cleanSsid = if (NexaMemoryCodec.normalize(ssid) in
            setOf("conectado", "conectada", "ligado")
        ) {
            ""
        } else {
            ssid
        }
        return NexaCondition.Wifi(cleanSsid)
    }

    private fun parseBattery(part: String): NexaCondition? {
        // "bateria acima de 50", "bateria abaixo de 20 por cento",
        // "bateria pelo menos 80", "bateria no maximo 30", "bateria maior que 50".
        val match = Regex(
            "^bateria (acima de|maior que|mais de|abaixo de|menor que|menos de|" +
                "pelo menos|no minimo|no maximo|ate) (\\d{1,3})(?: por cento)?$"
        ).matchEntire(part) ?: return null
        val percent = match.groupValues[2].toIntOrNull() ?: return null
        if (percent !in 0..100) return null
        return when (match.groupValues[1]) {
            "acima de", "maior que", "mais de" ->
                NexaCondition.BatteryAbove(percent, inclusive = false)
            "pelo menos", "no minimo" ->
                NexaCondition.BatteryAbove(percent, inclusive = true)
            "abaixo de", "menor que", "menos de" ->
                NexaCondition.BatteryBelow(percent, inclusive = false)
            else -> NexaCondition.BatteryBelow(percent, inclusive = true) // no máximo/até
        }
    }

    /** "8", "8 30" (de 8:30), "8h", "8h30" -> minutos, ou null se inválido. */
    private fun timeToMinutes(hourText: String, minuteText: String?): Int? {
        val hour = hourText.toIntOrNull() ?: return null
        val minute = if (minuteText.isNullOrEmpty()) 0 else minuteText.toIntOrNull()
            ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    private fun parseHourBetween(part: String): NexaCondition? {
        // "entre 8 as 18", "entre 8 30 as 18", "das 8 as 18h30", "de 22 as 6".
        val match = Regex(
            "^(?:entre|das|de) (\\d{1,2})(?:h(\\d{2})?| (\\d{2}))?" +
                " (?:as|a|ate) (\\d{1,2})(?:h(\\d{2})?| (\\d{2}))?$"
        ).matchEntire(part) ?: return null
        val start = timeToMinutes(
            match.groupValues[1],
            match.groupValues[2].ifEmpty { match.groupValues[3] }
        ) ?: return null
        val end = timeToMinutes(
            match.groupValues[4],
            match.groupValues[5].ifEmpty { match.groupValues[6] }
        ) ?: return null
        if (start == end) return null // faixa vazia é erro de digitação
        return NexaCondition.HourBetween(start, end)
    }

    private fun parseAfterBefore(part: String): NexaCondition? {
        val after = Regex(
            "^(?:depois das|depois de|apos as|a partir das|a partir de) " +
                "(\\d{1,2})(?:h(\\d{2})?| (\\d{2}))?$"
        ).matchEntire(part)
        if (after != null) {
            val minutes = timeToMinutes(
                after.groupValues[1],
                after.groupValues[2].ifEmpty { after.groupValues[3] }
            ) ?: return null
            return NexaCondition.After(minutes)
        }
        val before = Regex(
            "^(?:antes das|antes de|ate as) (\\d{1,2})(?:h(\\d{2})?| (\\d{2}))?$"
        ).matchEntire(part)
        if (before != null) {
            val minutes = timeToMinutes(
                before.groupValues[1],
                before.groupValues[2].ifEmpty { before.groupValues[3] }
            ) ?: return null
            return NexaCondition.Before(minutes)
        }
        return null
    }
}

// ======================================================================
// Variáveis para frases e passos: {hora}, {data}, {bateria}, {resposta}...
// ======================================================================

/**
 * Expansão pura de variáveis em texto, para usar em "falar: ..." das ações
 * personalizadas, passos de rotina e respostas.
 *
 * Variáveis de [values]: {hora} "14:30", {hora_falada} "14 e 30",
 * {data} "18/12/2026", {data_extenso} "sexta-feira, 18 de dezembro de
 * 2026", {dia} "sexta-feira", {dia_numero} "18", {mes} "12",
 * {mes_nome} "dezembro", {ano} "2026", {bateria} "85%" (ou
 * "desconhecida"), {bateria_numero} "85", {resposta} (a última resposta
 * do Nexa, ou vazio), {wifi} (SSID ou "sem wifi"), {carregando}
 * "sim"/"não", {saudacao} "boa tarde", {periodo} "tarde".
 *
 * Nome sem acento/caixa e "_" ou espaço valem igual: {Hora}, {hora falada}
 * e {hora_falada} são a mesma. Variável desconhecida fica como está no
 * texto (para o erro de digitação aparecer, não sumir em silêncio).
 */
object NexaVariables {

    /** Nomes conhecidos (sem chaves), para ajuda/autocompletar da UI. */
    val KNOWN: List<String> = listOf(
        "hora", "hora_falada", "data", "data_extenso", "dia", "dia_numero",
        "mes", "mes_nome", "ano", "bateria", "bateria_numero", "resposta",
        "wifi", "carregando", "saudacao", "periodo"
    )

    val HELP_TEXT = """
        Variáveis entre chaves, trocadas na hora de falar/executar:
        • {hora} 14:30   • {data} 18/12/2026   • {dia} sexta-feira
        • {bateria} 85%   • {resposta} última resposta do Nexa
        • {wifi} nome da rede   • {saudacao} bom dia/boa tarde/boa noite
        Exemplo: falar: {saudacao}! São {hora} e a bateria está em {bateria}.
    """.trimIndent()

    private val MONTHS = listOf(
        "janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho",
        "agosto", "setembro", "outubro", "novembro", "dezembro"
    )

    /** Nome do dia em pt-BR a partir da constante [Calendar]. */
    fun weekdayName(weekday: Int): String = when (weekday) {
        Calendar.SUNDAY -> "domingo"
        Calendar.MONDAY -> "segunda-feira"
        Calendar.TUESDAY -> "terça-feira"
        Calendar.WEDNESDAY -> "quarta-feira"
        Calendar.THURSDAY -> "quinta-feira"
        Calendar.FRIDAY -> "sexta-feira"
        Calendar.SATURDAY -> "sábado"
        else -> ""
    }

    /** Chave comparável: sem acento/caixa, "_" e espaço equivalentes. */
    private fun canonicalKey(key: String): String =
        NexaMemoryCodec.normalize(key).replace(" ", "")

    /**
     * Troca cada {variável} pelo valor de [values] (chaves sem chaves).
     * Desconhecida permanece literal; valor pode conter chaves sem ser
     * reexpandido (uma passada só, sem recursão).
     */
    fun expand(text: String, values: Map<String, String>): String {
        if (!text.contains('{')) return text
        val lookup = values.entries.associate { (key, value) ->
            canonicalKey(key) to value
        }
        return Regex("\\{([^{}]+)\\}").replace(text) { match ->
            lookup[canonicalKey(match.groupValues[1])] ?: match.value
        }
    }

    /**
     * Monta os valores padrão a partir do relógio e do estado do aparelho.
     * Puro: quem chama passa o [Calendar] de agora, a bateria lida, a
     * última resposta etc. Formatação pt-BR fixa (sem depender do locale
     * do aparelho, para o teste e a fala serem sempre iguais).
     */
    fun values(
        calendar: Calendar,
        batteryPercent: Int? = null,
        response: String? = null,
        wifiSsid: String? = null,
        charging: Boolean? = null
    ): Map<String, String> {
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val minute = calendar.get(Calendar.MINUTE)
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val month = calendar.get(Calendar.MONTH) // 0-based
        val year = calendar.get(Calendar.YEAR)
        val weekday = weekdayName(calendar.get(Calendar.DAY_OF_WEEK))
        val battery = batteryPercent?.takeIf { it in 0..100 }
        val ssid = wifiSsid?.trim()?.trim('"')
            ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        val periodo = when (hour) {
            in 0..5 -> "madrugada"
            in 6..11 -> "manhã"
            in 12..17 -> "tarde"
            else -> "noite"
        }
        val saudacao = when (hour) {
            in 6..11 -> "bom dia"
            in 12..17 -> "boa tarde"
            else -> "boa noite"
        }
        return mapOf(
            "hora" to "%02d:%02d".format(hour, minute),
            "hora_falada" to if (minute == 0) {
                "$hour horas"
            } else {
                "$hour e %02d".format(minute)
            },
            "data" to "%02d/%02d/%04d".format(day, month + 1, year),
            "data_extenso" to "$weekday, $day de ${MONTHS[month]} de $year",
            "dia" to weekday,
            "dia_numero" to day.toString(),
            "mes" to "%02d".format(month + 1),
            "mes_nome" to MONTHS[month],
            "ano" to year.toString(),
            "bateria" to (battery?.let { "$it%" } ?: "desconhecida"),
            "bateria_numero" to (battery?.toString() ?: ""),
            "resposta" to response.orEmpty(),
            "wifi" to (ssid ?: "sem wifi"),
            "carregando" to when (charging) {
                true -> "sim"
                false -> "não"
                null -> "desconhecido"
            },
            "saudacao" to saudacao,
            "periodo" to periodo
        )
    }

    /** Atalho: monta os valores e já expande [text]. */
    fun expandNow(
        text: String,
        calendar: Calendar,
        batteryPercent: Int? = null,
        response: String? = null,
        wifiSsid: String? = null,
        charging: Boolean? = null
    ): String = expand(
        text,
        values(calendar, batteryPercent, response, wifiSsid, charging)
    )
}

// ======================================================================
// Sugestões proativas (nunca executam nada sozinhas)
// ======================================================================

/**
 * Uma sugestão para a UI mostrar e o usuário aceitar ou dispensar.
 * [suggestedHour]/[suggestedMinute] é o horário típico observado, para
 * pré-preencher um agendamento de rotina. Nada aqui executa: aceitar é
 * ato do usuário na UI (criar rotina/agendamento/automação).
 */
data class NexaSuggestion(
    val id: String,
    val command: String,
    val occurrences: Int,
    val distinctDays: Int,
    val suggestedHour: Int,
    val suggestedMinute: Int,
    val suggestedName: String,
    val description: String,
    val firstSeenAt: Long,
    val lastSeenAt: Long
)

/**
 * Análise pura do histórico: mesmo comando repetido em horário parecido
 * em dias diferentes vira sugestão de rotina agendada.
 *
 * Regra: agrupa por comando normalizado (sem acento/caixa); dentro do
 * grupo, procura a melhor faixa de ±[windowMinutes] em volta de uma
 * ocorrência; sugere se a faixa tem pelo menos [minOccurrences]
 * ocorrências em pelo menos [minOccurrences] dias distintos. O horário
 * sugerido é a média circular dos horários da faixa (23:50 e 00:10
 * mediam ~00:00, não meio-dia).
 */
object NexaSuggestions {

    const val DEFAULT_MIN_OCCURRENCES = 3
    const val DEFAULT_WINDOW_MINUTES = 60

    /**
     * Id estável da sugestão (comando normalizado + hora típica): serve
     * para a lista de dispensadas. Se o padrão mudar de hora, é outra
     * sugestão e pode voltar a aparecer.
     */
    fun suggestionId(command: String, typicalHour: Int): String =
        "sugestao-" + NexaMemoryCodec.normalize(command).replace(" ", "-") +
            "-${typicalHour}h"

    /**
     * Analisa pares (comando, timestamp em millis). [dismissedIds] são
     * removidas do resultado. Retorna no máximo uma sugestão por comando,
     * ordenadas por dias distintos e ocorrências (mais fortes primeiro).
     */
    fun analyze(
        history: List<Pair<String, Long>>,
        dismissedIds: Set<String> = emptySet(),
        minOccurrences: Int = DEFAULT_MIN_OCCURRENCES,
        windowMinutes: Int = DEFAULT_WINDOW_MINUTES,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<NexaSuggestion> {
        val min = minOccurrences.coerceAtLeast(2)
        val window = windowMinutes.coerceIn(5, 12 * 60)
        val usable = history.filter { (command, at) ->
            at > 0 && NexaMemoryCodec.normalize(command).length >= 3
        }
        val suggestions = mutableListOf<NexaSuggestion>()

        for ((_, entries) in usable.groupBy { NexaMemoryCodec.normalize(it.first) }) {
            if (entries.size < min) continue
            val points = entries.map { (command, at) ->
                val cal = Calendar.getInstance(timeZone).apply { timeInMillis = at }
                Point(
                    command = command.trim(),
                    at = at,
                    dayKey = cal.get(Calendar.YEAR) * 1000 +
                        cal.get(Calendar.DAY_OF_YEAR),
                    minutesOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 +
                        cal.get(Calendar.MINUTE)
                )
            }.sortedBy { it.at }

            // Melhor faixa: mais dias distintos; desempate por ocorrências.
            var best: List<Point>? = null
            for (anchor in points) {
                val cluster = points.filter {
                    circularDistance(it.minutesOfDay, anchor.minutesOfDay) <= window
                }
                val days = cluster.map { it.dayKey }.toSet().size
                val bestDays = best?.map { it.dayKey }?.toSet()?.size ?: -1
                if (days > bestDays ||
                    (days == bestDays && cluster.size > (best?.size ?: 0))
                ) {
                    best = cluster
                }
            }
            val cluster = best ?: continue
            val distinctDays = cluster.map { it.dayKey }.toSet().size
            if (cluster.size < min || distinctDays < min) continue

            val typical = circularMeanMinutes(cluster.map { it.minutesOfDay })
            val hour = typical / 60
            val minute = typical % 60
            // Comando como o usuário fala: a forma mais recente do grupo.
            val command = cluster.maxByOrNull { it.at }?.command ?: continue
            val id = suggestionId(command, hour)
            if (id in dismissedIds) continue
            val timeLabel = "%02d:%02d".format(hour, minute)
            suggestions.add(
                NexaSuggestion(
                    id = id,
                    command = command,
                    occurrences = cluster.size,
                    distinctDays = distinctDays,
                    suggestedHour = hour,
                    suggestedMinute = minute,
                    suggestedName = "Rotina das $timeLabel",
                    description = "Você pediu “$command” ${cluster.size} vezes " +
                        "por volta das $timeLabel, em $distinctDays dias " +
                        "diferentes. Quer criar uma rotina agendada para " +
                        "esse horário?",
                    firstSeenAt = cluster.minOf { it.at },
                    lastSeenAt = cluster.maxOf { it.at }
                )
            )
        }
        return suggestions.sortedWith(
            compareByDescending<NexaSuggestion> { it.distinctDays }
                .thenByDescending { it.occurrences }
                .thenBy { it.command }
        )
    }

    private data class Point(
        val command: String,
        val at: Long,
        val dayKey: Int,
        val minutesOfDay: Int
    )

    /** Distância em minutos no relógio circular (23:50 x 00:10 = 20). */
    private fun circularDistance(a: Int, b: Int): Int {
        val diff = abs(a - b) % (24 * 60)
        return minOf(diff, 24 * 60 - diff)
    }

    /** Média circular de minutos do dia, arredondada para 5 minutos. */
    private fun circularMeanMinutes(minutes: List<Int>): Int {
        var sinSum = 0.0
        var cosSum = 0.0
        for (minute in minutes) {
            val angle = 2.0 * Math.PI * minute / (24.0 * 60.0)
            sinSum += Math.sin(angle)
            cosSum += Math.cos(angle)
        }
        var mean = Math.atan2(sinSum, cosSum) * (24.0 * 60.0) / (2.0 * Math.PI)
        if (mean < 0) mean += 24.0 * 60.0
        val rounded = (Math.round(mean / 5.0) * 5).toInt()
        return rounded % (24 * 60)
    }

    /**
     * Extrai pares (comando, timestamp) das entradas de conversa da
     * memória ("Você disse: X. Eu respondi: Y"), para alimentar o
     * [analyze] sem precisar de um histórico novo. Melhor esforço: se o
     * comando contiver ". Eu respondi:", o corte pode sair errado.
     */
    fun pairsFromMemory(entries: List<NexaMemoryEntry>): List<Pair<String, Long>> =
        entries
            .filter { it.category == "conversa" }
            .mapNotNull { entry ->
                val text = entry.text.trim()
                val prefix = "Você disse: "
                if (!text.startsWith(prefix)) return@mapNotNull null
                val rest = text.removePrefix(prefix)
                val cut = rest.indexOf(". Eu respondi:")
                val command = (if (cut >= 0) rest.substring(0, cut) else rest)
                    .trim().trimEnd('.')
                if (command.isEmpty()) null else command to entry.createdAt
            }
}

/**
 * Interruptor e dispensadas das sugestões, no prefs "nexa".
 * Padrão: ligado (é só sugestão local, nada executa nem sai do aparelho);
 * desligado, [pending] devolve vazio e a UI nem mostra a seção.
 */
object NexaSuggestionStore {

    private const val PREFS = "nexa"
    private const val KEY_ENABLED = "sugestoes_ativadas_v1"
    private const val KEY_DISMISSED = "sugestoes_dispensadas_v1"
    private const val MAX_DISMISSED = 200

    private val lock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = synchronized(lock) {
        try {
            prefs(context).getBoolean(KEY_ENABLED, true)
        } catch (_: ClassCastException) {
            true
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }

    /** Codec puro da lista de dispensadas: um id URL-encoded por linha. */
    fun encodeDismissed(ids: Collection<String>): String =
        ids.joinToString("\n") { URLEncoder.encode(it, "UTF-8") }

    fun decodeDismissed(raw: String): Set<String> =
        raw.lines().filter { it.isNotBlank() }.map { line ->
            try {
                URLDecoder.decode(line, "UTF-8")
            } catch (_: Exception) {
                line
            }
        }.toSet()

    fun dismissedIds(context: Context): Set<String> = synchronized(lock) {
        val raw = try {
            prefs(context).getString(KEY_DISMISSED, "") ?: ""
        } catch (_: ClassCastException) {
            ""
        }
        decodeDismissed(raw)
    }

    /** Dispensa uma sugestão (não volta, salvo limpar as dispensadas). */
    fun dismiss(context: Context, suggestionId: String) {
        val clean = suggestionId.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val ids = (dismissedIds(context) + clean)
                .toList().takeLast(MAX_DISMISSED)
            prefs(context).edit()
                .putString(KEY_DISMISSED, encodeDismissed(ids))
                .apply()
        }
    }

    fun clearDismissed(context: Context) {
        synchronized(lock) {
            prefs(context).edit().remove(KEY_DISMISSED).apply()
        }
    }

    /**
     * Sugestões pendentes para mostrar: vazio se o interruptor estiver
     * desligado; senão, a análise do histórico sem as dispensadas.
     */
    fun pending(
        context: Context,
        history: List<Pair<String, Long>>
    ): List<NexaSuggestion> {
        if (!isEnabled(context)) return emptyList()
        return NexaSuggestions.analyze(history, dismissedIds(context))
    }
}

// ======================================================================
// Casa inteligente: modelos HTTP prontos + descoberta mDNS leve
// ======================================================================

/**
 * Modelo pronto de aparelho HTTP da rede local. [steps] são linhas de
 * bloco de ação personalizada ([NexaActionBlocks]) com os marcadores
 * {ip} e {nome} para trocar pelo aparelho real via
 * [NexaSmartHome.instantiate]. [notes] avisa o que conferir no aparelho.
 */
data class NexaSmartHomeTemplate(
    val id: String,
    val name: String,
    val description: String,
    val deviceKind: String,
    val steps: List<String>,
    val notes: String
)

object NexaSmartHome {

    /**
     * Modelos genéricos e de firmwares comuns. Os caminhos variam por
     * marca/firmware — o modelo é ponto de partida editável, não garantia.
     * Depois de instanciar, vira uma ação personalizada comum (nome =
     * frase de voz), que pode ser alvo de rotina/automação.
     */
    fun templates(): List<NexaSmartHomeTemplate> = listOf(
        NexaSmartHomeTemplate(
            id = "lampada-http-ligar",
            name = "Ligar lâmpada HTTP (genérico)",
            description = "Chama http://{ip}/on e confirma falando.",
            deviceKind = "lâmpada",
            steps = listOf(
                "chamar endereço: http://{ip}/on",
                "falar: {nome} ligada."
            ),
            notes = "Genérico: confira no manual/app do aparelho se o " +
                "caminho é /on mesmo; ajuste a linha se for outro."
        ),
        NexaSmartHomeTemplate(
            id = "lampada-http-desligar",
            name = "Desligar lâmpada HTTP (genérico)",
            description = "Chama http://{ip}/off e confirma falando.",
            deviceKind = "lâmpada",
            steps = listOf(
                "chamar endereço: http://{ip}/off",
                "falar: {nome} desligada."
            ),
            notes = "Genérico: confira o caminho de desligar no aparelho."
        ),
        NexaSmartHomeTemplate(
            id = "tomada-http-ligar",
            name = "Ligar tomada HTTP (genérico)",
            description = "Chama http://{ip}/on e confirma falando.",
            deviceKind = "tomada",
            steps = listOf(
                "chamar endereço: http://{ip}/on",
                "falar: {nome} ligada."
            ),
            notes = "Genérico: tomadas Wi-Fi de marca costumam exigir o " +
                "app/nuvem delas; isto serve para as com HTTP local aberto."
        ),
        NexaSmartHomeTemplate(
            id = "tomada-http-desligar",
            name = "Desligar tomada HTTP (genérico)",
            description = "Chama http://{ip}/off e confirma falando.",
            deviceKind = "tomada",
            steps = listOf(
                "chamar endereço: http://{ip}/off",
                "falar: {nome} desligada."
            ),
            notes = "Genérico: confira o caminho de desligar no aparelho."
        ),
        NexaSmartHomeTemplate(
            id = "tasmota-alternar",
            name = "Tasmota: alternar (lâmpada/tomada)",
            description = "Comando Power TOGGLE do firmware Tasmota.",
            deviceKind = "tomada/lâmpada Tasmota",
            steps = listOf(
                "chamar endereço: http://{ip}/cm?cmnd=Power%20TOGGLE",
                "falar: Alternei {nome}."
            ),
            notes = "Troque TOGGLE por ON/OFF para ligar/desligar fixo. " +
                "Se o Tasmota tiver senha web, o endereço precisa dela."
        ),
        NexaSmartHomeTemplate(
            id = "shelly-alternar",
            name = "Shelly: alternar relé",
            description = "Chama /relay/0?turn=toggle num Shelly (gen. 1).",
            deviceKind = "tomada/relé Shelly",
            steps = listOf(
                "chamar endereço: http://{ip}/relay/0?turn=toggle",
                "falar: Alternei {nome}."
            ),
            notes = "Gen. 1 usa /relay/0; modelos novos (Plus/Pro) usam " +
                "outra API (RPC). turn=on/off liga/desliga fixo."
        ),
        NexaSmartHomeTemplate(
            id = "wled-alternar",
            name = "WLED: alternar fita de LED",
            description = "Chama /win&T=1 num controlador WLED.",
            deviceKind = "fita de LED WLED",
            steps = listOf(
                "chamar endereço: http://{ip}/win&T=1",
                "falar: Alternei {nome}."
            ),
            notes = "T=1 alterna; T=0 desliga e T=2... ajusta brilho " +
                "conforme a API HTTP do WLED."
        ),
        NexaSmartHomeTemplate(
            id = "http-status",
            name = "Consultar status HTTP (genérico)",
            description = "GET em http://{ip}/status e fala a resposta.",
            deviceKind = "genérico",
            steps = listOf(
                "chamar endereço: http://{ip}/status"
            ),
            notes = "A resposta do aparelho é falada curta (limpa e " +
                "cortada pelo bloco). Ajuste o caminho ao aparelho."
        ),
        NexaSmartHomeTemplate(
            id = "http-post-generico",
            name = "POST HTTP (genérico)",
            description = "POST JSON simples para http://{ip}/ligar.",
            deviceKind = "genérico",
            steps = listOf(
                "post: http://{ip}/ligar | {\"on\":true}",
                "falar: Comando enviado para {nome}."
            ),
            notes = "Edite caminho e corpo conforme o aparelho. Sem " +
                "cabeçalhos personalizados nem autenticação (limite do " +
                "bloco POST atual)."
        )
    )

    fun templateById(id: String): NexaSmartHomeTemplate? =
        templates().firstOrNull { it.id == id }

    /**
     * Troca {ip} e {nome} do modelo e devolve os passos prontos.
     * [ip] aceita "192.168.0.50" ou "192.168.0.50:8080". Retorna null se
     * o IP estiver vazio/com espaço ou se algum passo instanciado não
     * passar na validação dos blocos ([NexaActionBlocks.validate]).
     */
    fun instantiateSteps(
        template: NexaSmartHomeTemplate,
        ip: String,
        deviceName: String = "aparelho"
    ): List<String>? {
        val cleanIp = ip.trim().removePrefix("http://").removePrefix("https://")
            .trimEnd('/')
        if (cleanIp.isEmpty() || cleanIp.any { it.isWhitespace() }) return null
        val cleanName = deviceName.trim().ifEmpty { "aparelho" }
        val steps = template.steps.map { step ->
            step.replace("{ip}", cleanIp).replace("{nome}", cleanName)
        }
        return if (NexaActionBlocks.validate(steps).isEmpty()) steps else null
    }

    /**
     * Instancia direto como ação personalizada pronta para salvar com
     * [NexaCustomActionStore]. [actionName] é a frase de voz que dispara
     * (ex.: "liga a lâmpada da sala"). Null nos mesmos casos de
     * [instantiateSteps] ou nome vazio.
     */
    fun instantiateAction(
        template: NexaSmartHomeTemplate,
        ip: String,
        actionName: String,
        deviceName: String = "aparelho"
    ): NexaCustomAction? {
        val cleanActionName = actionName.trim()
        if (cleanActionName.isEmpty()) return null
        val steps = instantiateSteps(template, ip, deviceName) ?: return null
        return NexaCustomAction(
            id = NexaCustomActionStore.newId(),
            name = cleanActionName,
            steps = steps,
            builtin = false
        )
    }
}

/** Um aparelho achado na rede local via mDNS/Bonjour. */
data class NexaDiscoveredDevice(
    val name: String,
    val serviceType: String,
    val host: String?,
    val port: Int,
    val addresses: List<String>
) {
    /** "Nome (192.168.0.50:80)" para lista da UI. */
    fun label(): String {
        val address = addresses.firstOrNull() ?: host
        return if (address.isNullOrBlank()) {
            "$name ($serviceType)"
        } else {
            "$name ($address:$port)"
        }
    }
}

/**
 * Descoberta leve de aparelhos na rede local com [NsdManager] (mDNS).
 *
 * Uso: [discover] devolve uma sessão; o resultado chega uma vez só, na
 * thread principal, ao fim do timeout (ou antes, se [Session.cancel] for
 * chamado — aí entrega o que já achou). Nunca bloqueia a UI: descoberta e
 * resolução rodam nas threads do sistema, com resolução serializada (o
 * Android antigo recusa resolver dois serviços ao mesmo tempo).
 *
 * Limites honestos:
 * - Só acha quem anuncia mDNS na mesma rede: aparelho em outra VLAN,
 *   isolamento de clientes do roteador (AP isolation), VPN ligada ou
 *   aparelho que só fala com a nuvem não aparece.
 * - Precisa das permissões no manifesto: INTERNET e, para o multicast
 *   não ser filtrado em alguns aparelhos, ACCESS_WIFI_STATE +
 *   CHANGE_WIFI_MULTICAST_STATE (o lock é tentado e ignorado se faltar).
 * - HTTP puro (http://192.168...) pode ser barrado pelo Android 9+ sem
 *   usesCleartextTraffic/networkSecurityConfig no manifesto — isso é
 *   decisão de integração, este arquivo não muda o manifesto.
 * - Nome/IP achado não garante controle: o caminho HTTP de cada aparelho
 *   continua sendo o dos modelos de [NexaSmartHome] ou do manual dele.
 */
object NexaMdnsDiscovery {

    /** Tipos comuns: web genérico, HomeKit e Chromecast/Google Cast. */
    val SERVICE_TYPES: List<String> = listOf(
        "_http._tcp",
        "_hap._tcp",
        "_googlecast._tcp"
    )

    const val DEFAULT_TIMEOUT_MS = 5_000L
    private const val MIN_TIMEOUT_MS = 1_000L
    private const val MAX_TIMEOUT_MS = 30_000L

    /** Sessão de descoberta em andamento; [cancel] entrega o parcial. */
    class Session internal constructor(private val onCancel: () -> Unit) {
        @Volatile
        private var cancelled = false

        fun cancel() {
            if (cancelled) return
            cancelled = true
            onCancel()
        }
    }

    /**
     * Procura [serviceTypes] por até [timeoutMs] e chama [onResult] uma
     * única vez, na thread principal, com o que achou (pode ser vazio).
     * [onError] (opcional) recebe falhas de partida do serviço; mesmo com
     * erro, [onResult] é chamado com a lista parcial/vazia.
     */
    fun discover(
        context: Context,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        serviceTypes: List<String> = SERVICE_TYPES,
        onError: ((String) -> Unit)? = null,
        onResult: (List<NexaDiscoveredDevice>) -> Unit
    ): Session {
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val nsd = try {
            appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        } catch (_: Exception) {
            null
        }
        if (nsd == null || serviceTypes.isEmpty()) {
            handler.post {
                onError?.invoke("descoberta de rede indisponível neste aparelho.")
                onResult(emptyList())
            }
            return Session {}
        }

        val lock = Any()
        val found = LinkedHashMap<String, NexaDiscoveredDevice>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        val resolveQueue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        var finished = false

        // Lock multicast: sem ele, alguns aparelhos filtram as respostas
        // mDNS. Se a permissão faltar, segue sem (pode achar menos).
        val multicastLock = try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifi?.createMulticastLock("nexa-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            null
        }

        fun finish() {
            val result: List<NexaDiscoveredDevice>
            synchronized(lock) {
                if (finished) return
                finished = true
                result = found.values.sortedBy {
                    NexaMemoryCodec.normalize(it.name)
                }
            }
            for (listener in listeners) {
                try {
                    nsd.stopServiceDiscovery(listener)
                } catch (_: Exception) {
                    // Já parado/nunca partiu: nada a fazer.
                }
            }
            try {
                if (multicastLock?.isHeld == true) multicastLock.release()
            } catch (_: Exception) {
            }
            handler.post { onResult(result) }
        }

        fun resolveNext() {
            val next: NsdServiceInfo
            synchronized(lock) {
                if (finished || resolving) return
                next = resolveQueue.removeFirstOrNull() ?: return
                resolving = true
            }
            try {
                @Suppress("DEPRECATION") // resolveService: caminho do minSdk 24
                nsd.resolveService(next, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(
                        serviceInfo: NsdServiceInfo?,
                        errorCode: Int
                    ) {
                        synchronized(lock) { resolving = false }
                        resolveNext()
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION") // host: idem, pré-API 34
                        val host = serviceInfo.host
                        val device = NexaDiscoveredDevice(
                            name = serviceInfo.serviceName.orEmpty()
                                .ifBlank { "Aparelho sem nome" },
                            serviceType = serviceInfo.serviceType.orEmpty(),
                            host = host?.hostName,
                            port = serviceInfo.port,
                            addresses = listOfNotNull(host?.hostAddress)
                        )
                        synchronized(lock) {
                            resolving = false
                            found["${device.serviceType}|${device.name}"] = device
                        }
                        resolveNext()
                    }
                })
            } catch (_: Exception) {
                synchronized(lock) { resolving = false }
                resolveNext()
            }
        }

        for (serviceType in serviceTypes.distinct()) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        if (!finished) resolveQueue.addLast(serviceInfo)
                    }
                    resolveNext()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int
                ) {
                    handler.post {
                        onError?.invoke(
                            "não consegui procurar $serviceType (erro $errorCode)."
                        )
                    }
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int
                ) = Unit
            }
            listeners.add(listener)
            try {
                nsd.discoverServices(
                    serviceType,
                    NsdManager.PROTOCOL_DNS_SD,
                    listener
                )
            } catch (e: Exception) {
                handler.post {
                    onError?.invoke(
                        "não consegui procurar $serviceType " +
                            "(${e.message ?: "erro desconhecido"})."
                    )
                }
            }
        }

        handler.postDelayed(
            { finish() },
            timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        )
        return Session { handler.post { finish() } }
    }
}
