package com.nexus.nexa

import android.content.Context
import android.content.SharedPreferences
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

/**
 * Memória contextual local do Nexa: o que ele guarda sobre o usuário, o
 * histórico de conversa, comandos aprendidos ("quando eu falar X, faz Y") e
 * o modelo de gatilhos de automação (fone/Wi-Fi/Bluetooth/app -> rotina).
 *
 * Privacidade: tudo fica no aparelho, no mesmo SharedPreferences "nexa" do
 * resto do app. Nada aqui faz rede nem sai do celular. A memória pode ser
 * desligada ([NexaMemoryStore.setEnabled]); desligada, nada novo é gravado
 * via [NexaMemoryStore.add]/[NexaMemoryStore.recordConversation], mas o que
 * já existe continua legível e apagável.
 */

/** Um item guardado. [category]: pessoal, dispositivos, preferencias, tarefas ou conversa. */
data class NexaMemoryEntry(
    val id: Long,
    val category: String,
    val text: String,
    val createdAt: Long
)

/** Comando ensinado pelo usuário: ao ouvir [phrase], executar [actionPhrase]. */
data class NexaLearnedCommand(
    val phrase: String,
    val actionPhrase: String,
    val createdAt: Long
)

/**
 * Gatilho de automação: quando acontece um evento do [type]
 * ("fone", "wifi", "bluetooth" ou "app") com valor casando com [value]
 * (SSID, nome do aparelho Bluetooth, pacote/nome do app; para "fone" o
 * valor é ignorado), a rotina [routineName] deve rodar.
 */
data class NexaTrigger(
    val id: Long,
    val type: String,
    val value: String,
    val routineName: String,
    val enabled: Boolean
)

/**
 * Codec puro (sem Android) de serialização para as strings do
 * SharedPreferences: um registro por linha, campos separados por "|" e cada
 * campo de texto escapado com URLEncoder (mesmo esquema de NexaRoutines),
 * então quebras de linha, "|" e "%" no texto não quebram o formato.
 * Linhas corrompidas (número de campos errado, número inválido) são
 * ignoradas na leitura em vez de derrubar o resto.
 */
object NexaMemoryCodec {

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun encodeEntries(entries: List<NexaMemoryEntry>): String =
        entries.joinToString("\n") { entry ->
            listOf(
                entry.id.toString(),
                enc(entry.category),
                entry.createdAt.toString(),
                enc(entry.text)
            ).joinToString("|")
        }

    fun decodeEntries(raw: String): List<NexaMemoryEntry> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 4) return@mapNotNull null
            val id = parts[0].toLongOrNull() ?: return@mapNotNull null
            val createdAt = parts[2].toLongOrNull() ?: return@mapNotNull null
            NexaMemoryEntry(
                id = id,
                category = dec(parts[1]),
                text = dec(parts[3]),
                createdAt = createdAt
            )
        }

    fun encodeLearned(commands: List<NexaLearnedCommand>): String =
        commands.joinToString("\n") { command ->
            listOf(
                enc(command.phrase),
                enc(command.actionPhrase),
                command.createdAt.toString()
            ).joinToString("|")
        }

    fun decodeLearned(raw: String): List<NexaLearnedCommand> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 3) return@mapNotNull null
            val createdAt = parts[2].toLongOrNull() ?: return@mapNotNull null
            NexaLearnedCommand(
                phrase = dec(parts[0]),
                actionPhrase = dec(parts[1]),
                createdAt = createdAt
            )
        }

    fun encodeTriggers(triggers: List<NexaTrigger>): String =
        triggers.joinToString("\n") { trigger ->
            listOf(
                trigger.id.toString(),
                enc(trigger.type),
                enc(trigger.value),
                enc(trigger.routineName),
                if (trigger.enabled) "1" else "0"
            ).joinToString("|")
        }

    fun decodeTriggers(raw: String): List<NexaTrigger> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 5) return@mapNotNull null
            val id = parts[0].toLongOrNull() ?: return@mapNotNull null
            NexaTrigger(
                id = id,
                type = dec(parts[1]),
                value = dec(parts[2]),
                routineName = dec(parts[3]),
                enabled = parts[4] == "1"
            )
        }

    /**
     * Normaliza para comparação: minúsculas, sem acento, pontuação virando
     * espaço e espaços colapsados. "Preferências!" -> "preferencias",
     * "com.whatsapp" -> "com whatsapp", "Casa_5G" -> "casa 5g".
     */
    fun normalize(text: String): String {
        val semAcento = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return semAcento
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    /**
     * Forma canônica do tipo de gatilho: aceita variações como "Wi-Fi",
     * "fone de ouvido", "bluetooth_conectado" ou "app aberto" e devolve
     * "wifi"/"fone"/"bluetooth"/"app". Tipo desconhecido volta compactado.
     */
    internal fun canonicalTriggerType(raw: String): String {
        val normalized = normalize(raw)
        val tokens = normalized.split(" ").filter { it.isNotEmpty() }
        val compact = normalized.replace(" ", "")
        return when {
            compact.contains("wifi") -> "wifi"
            compact.contains("bluetooth") -> "bluetooth"
            tokens.any {
                it in setOf("fone", "headset", "headphone", "headphones", "auricular", "auriculares")
            } -> "fone"
            "app" in tokens || "aplicativo" in tokens -> "app"
            else -> compact
        }
    }

    /**
     * O evento casa com o gatilho? Gatilho desligado nunca casa. "fone"
     * casa com qualquer valor (conectou um fone, dispara). Os outros casam
     * se o valor normalizado for igual ou um contiver o outro — assim
     * "WhatsApp" casa com o pacote "com.whatsapp", e o SSID "Casa" casa
     * com "Casa_5G". Contenção com menos de 2 caracteres não vale (só
     * igualdade), para um valor tipo "a" não casar com tudo.
     */
    fun triggerMatches(trigger: NexaTrigger, eventType: String, eventValue: String): Boolean {
        if (!trigger.enabled) return false
        val type = canonicalTriggerType(trigger.type)
        if (type !in setOf("fone", "wifi", "bluetooth", "app")) return false
        if (canonicalTriggerType(eventType) != type) return false
        if (type == "fone") return true
        val wanted = normalize(trigger.value)
        val actual = normalize(eventValue)
        if (wanted.isEmpty() || actual.isEmpty()) return false
        if (wanted == actual) return true
        if (minOf(wanted.length, actual.length) < 2) return false
        return actual.contains(wanted) || wanted.contains(actual)
    }
}

/**
 * Acesso à memória no SharedPreferences "nexa". Todas as operações são
 * sincronizadas (a faixa, a tela principal e os serviços podem chamar de
 * threads diferentes) e usam apply(), como o resto do app.
 */
object NexaMemoryStore {

    private const val PREFS = "nexa"
    private const val KEY_ENABLED = "memoria_ativada_v1"
    private const val KEY_ENTRIES = "memoria_entradas_v1"
    private const val KEY_LEARNED = "comandos_aprendidos_v1"
    private const val KEY_TRIGGERS = "gatilhos_v1"
    private const val KEY_LAST_TASK = "memoria_ultima_tarefa_v1"
    private const val KEY_NEXT_ID = "memoria_proximo_id_v1"
    private const val KEY_CONTEXT_PREFIX = "memoria_contexto_v1_"

    /** Tetos para o prefs não crescer sem fim: conversa cai primeiro. */
    private const val MAX_ENTRIES = 500
    private const val MAX_CONVERSA = 200
    private const val MAX_LEARNED = 200
    private const val MAX_TRIGGERS = 100
    private const val MAX_TEXT = 2000

    private val CATEGORIES = setOf("pessoal", "dispositivos", "preferencias", "tarefas", "conversa")

    private val CATEGORY_LABELS = mapOf(
        "pessoal" to "Pessoal",
        "preferencias" to "Preferências",
        "dispositivos" to "Dispositivos",
        "tarefas" to "Tarefas",
        "conversa" to "Conversas"
    )

    private val lock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Leituras defensivas: se algum valor foi gravado com outro tipo, volta o padrão.
    private fun readString(p: SharedPreferences, key: String): String = try {
        p.getString(key, "") ?: ""
    } catch (_: ClassCastException) {
        ""
    }

    private fun readBoolean(p: SharedPreferences, key: String, default: Boolean): Boolean = try {
        p.getBoolean(key, default)
    } catch (_: ClassCastException) {
        default
    }

    private fun readLong(p: SharedPreferences, key: String): Long = try {
        p.getLong(key, 0L)
    } catch (_: ClassCastException) {
        0L
    }

    private fun loadEntries(p: SharedPreferences): MutableList<NexaMemoryEntry> =
        NexaMemoryCodec.decodeEntries(readString(p, KEY_ENTRIES)).toMutableList()

    private fun saveEntries(p: SharedPreferences, entries: List<NexaMemoryEntry>) {
        p.edit().putString(KEY_ENTRIES, NexaMemoryCodec.encodeEntries(entries)).apply()
    }

    private fun loadLearned(p: SharedPreferences): MutableList<NexaLearnedCommand> =
        NexaMemoryCodec.decodeLearned(readString(p, KEY_LEARNED)).toMutableList()

    private fun loadTriggers(p: SharedPreferences): MutableList<NexaTrigger> =
        NexaMemoryCodec.decodeTriggers(readString(p, KEY_TRIGGERS)).toMutableList()

    /** Id novo e único (entradas e gatilhos compartilham o contador). */
    private fun nextId(p: SharedPreferences, existingMax: Long): Long {
        val id = maxOf(readLong(p, KEY_NEXT_ID), existingMax + 1, 1L)
        p.edit().putLong(KEY_NEXT_ID, id + 1).apply()
        return id
    }

    private fun canonicalCategory(category: String): String {
        val normalized = NexaMemoryCodec.normalize(category)
        return if (normalized in CATEGORIES) normalized else "pessoal"
    }

    private fun truncate(text: String, max: Int): String {
        if (text.length <= max) return text
        val cut = text.take(max - 1)
        val lastSpace = cut.lastIndexOf(' ')
        val base = if (lastSpace > max / 2) cut.take(lastSpace) else cut
        return base.trimEnd() + "…"
    }

    /** Aplica os tetos removendo os mais antigos (conversa antes do resto). */
    private fun trimEntries(entries: MutableList<NexaMemoryEntry>) {
        val oldestFirst = compareBy<NexaMemoryEntry>({ it.createdAt }, { it.id })
        while (entries.count { it.category == "conversa" } > MAX_CONVERSA) {
            val oldest = entries.filter { it.category == "conversa" }.minWithOrNull(oldestFirst)
                ?: break
            entries.remove(oldest)
        }
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.filter { it.category == "conversa" }.minWithOrNull(oldestFirst)
                ?: entries.minWithOrNull(oldestFirst)
                ?: break
            entries.remove(oldest)
        }
    }

    // ------------------------------------------------------------------
    // Liga/desliga
    // ------------------------------------------------------------------

    /** Memória ligada? Padrão: sim. Desligar não apaga o que já existe. */
    fun isEnabled(context: Context): Boolean = synchronized(lock) {
        readBoolean(prefs(context), KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }

    // ------------------------------------------------------------------
    // Entradas de memória
    // ------------------------------------------------------------------

    /**
     * Guarda [text] na [category] (aceita "Preferências", "TAREFAS" etc.;
     * categoria desconhecida cai em "pessoal" para não perder o item).
     * Retorna a entrada criada, ou null se a memória estiver desligada ou
     * o texto for vazio.
     */
    fun add(context: Context, category: String, text: String): NexaMemoryEntry? =
        addEntry(context, category, text, System.currentTimeMillis())

    private fun addEntry(
        context: Context,
        category: String,
        text: String,
        createdAt: Long
    ): NexaMemoryEntry? = synchronized(lock) {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val p = prefs(context)
        if (!readBoolean(p, KEY_ENABLED, true)) return null
        val entries = loadEntries(p)
        val entry = NexaMemoryEntry(
            id = nextId(p, entries.maxOfOrNull { it.id } ?: 0L),
            category = canonicalCategory(category),
            text = truncate(clean, MAX_TEXT),
            createdAt = createdAt
        )
        entries.add(entry)
        trimEntries(entries)
        saveEntries(p, entries)
        entry
    }

    /** Todas as entradas, mais recentes primeiro. */
    fun all(context: Context): List<NexaMemoryEntry> = synchronized(lock) {
        loadEntries(prefs(context))
            .sortedWith(compareByDescending<NexaMemoryEntry> { it.createdAt }.thenByDescending { it.id })
    }

    /** Entradas de uma categoria, mais recentes primeiro. */
    fun byCategory(context: Context, category: String): List<NexaMemoryEntry> {
        val wanted = NexaMemoryCodec.normalize(category)
        return all(context).filter { it.category == wanted }
    }

    /**
     * Apaga as entradas que casam com [query] (sem acento/caixa: o texto
     * contém a busca, ou contém todas as palavras dela). Funciona mesmo
     * com a memória desligada. Retorna quantas foram apagadas.
     */
    fun forget(context: Context, query: String): Int = synchronized(lock) {
        val wanted = NexaMemoryCodec.normalize(query)
        if (wanted.isEmpty()) return 0
        val wantedTokens = wanted.split(" ").filter { it.isNotEmpty() }
        val p = prefs(context)
        val entries = loadEntries(p)
        val before = entries.size
        entries.removeAll { entry ->
            val text = NexaMemoryCodec.normalize(entry.text)
            text.contains(wanted) ||
                wantedTokens.all { token -> token in text.split(" ") }
        }
        val removed = before - entries.size
        if (removed > 0) saveEntries(p, entries)
        removed
    }

    fun delete(context: Context, id: Long) {
        synchronized(lock) {
            val p = prefs(context)
            val entries = loadEntries(p)
            if (entries.removeAll { it.id == id }) saveEntries(p, entries)
        }
    }

    /**
     * Apaga toda a memória guardada: entradas (incl. conversa), última
     * tarefa e contexto. Não mexe no liga/desliga, nos comandos aprendidos
     * nem nos gatilhos (são configurações do usuário, têm remoção própria).
     */
    fun clearAll(context: Context) {
        synchronized(lock) {
            val p = prefs(context)
            val editor = p.edit()
                .remove(KEY_ENTRIES)
                .remove(KEY_LAST_TASK)
            p.all.keys
                .filter { it.startsWith(KEY_CONTEXT_PREFIX) }
                .forEach { editor.remove(it) }
            editor.apply()
        }
    }

    /**
     * Resumo falável em pt-BR, agrupado por categoria (até 5 itens por
     * categoria, conversa só como contagem + a mais recente). Honesto
     * quando não há nada guardado.
     */
    fun summaryText(context: Context): String {
        val entries = all(context)
        val enabled = isEnabled(context)
        if (entries.isEmpty()) {
            return if (enabled) {
                "Não tenho nada guardado na memória ainda."
            } else {
                "Não tenho nada guardado na memória, e ela está desligada no momento."
            }
        }
        val parts = mutableListOf<String>()
        parts += if (enabled) {
            "Isto é o que eu guardo na memória:"
        } else {
            "A memória está desligada no momento, mas ainda guardo isto:"
        }
        for (category in listOf("pessoal", "preferencias", "dispositivos", "tarefas")) {
            val items = entries.filter { it.category == category }
            if (items.isEmpty()) continue
            val shown = items.take(5).joinToString("; ") {
                truncate(it.text.trim().trimEnd('.', ';', ' '), 140)
            }
            val extra = if (items.size > 5) {
                " (e mais ${items.size - 5} ${if (items.size - 5 == 1) "item" else "itens"})"
            } else {
                ""
            }
            parts += "${CATEGORY_LABELS.getValue(category)}: $shown$extra."
        }
        // Categorias fora do padrão (só via dado corrompido) não somem do resumo.
        val others = entries.filter { it.category !in CATEGORIES }
        for ((category, items) in others.groupBy { it.category }) {
            val label = category.replaceFirstChar { it.uppercase(Locale.ROOT) }
            val shown = items.take(3).joinToString("; ") {
                truncate(it.text.trim().trimEnd('.', ';', ' '), 140)
            }
            parts += "$label: $shown."
        }
        val conversa = entries.filter { it.category == "conversa" }
        if (conversa.isNotEmpty()) {
            val count = if (conversa.size == 1) {
                "1 conversa guardada"
            } else {
                "${conversa.size} conversas guardadas"
            }
            val latest = truncate(conversa.first().text.trim().trimEnd('.', ' '), 160)
            parts += "Conversas: $count, a mais recente: $latest."
        }
        return truncate(parts.joinToString(" "), 1400)
    }

    // ------------------------------------------------------------------
    // Histórico de conversa
    // ------------------------------------------------------------------

    /**
     * Registra uma troca (o que o usuário falou e o que o Nexa respondeu)
     * na categoria "conversa". No-op se a memória estiver desligada ou se
     * os dois textos forem vazios. Guarda no máximo ~200 conversas.
     */
    fun recordConversation(
        context: Context,
        phrase: String,
        response: String,
        now: Long = System.currentTimeMillis()
    ) {
        val said = truncate(phrase.trim(), 500)
        val answered = truncate(response.trim(), 500)
        if (said.isEmpty() && answered.isEmpty()) return
        fun sentence(text: String): String =
            if (text.lastOrNull() in setOf('.', '!', '?')) text else "$text."
        val text = when {
            said.isNotEmpty() && answered.isNotEmpty() ->
                "Você disse: ${sentence(said)} Eu respondi: ${sentence(answered)}"
            said.isNotEmpty() -> "Você disse: ${sentence(said)}"
            else -> "Eu respondi: ${sentence(answered)}"
        }
        addEntry(context, "conversa", text, now)
    }

    /**
     * Conversas entre [dayStartMs] (inclusive) e [dayEndMs] (exclusive),
     * em ordem cronológica, para ler como uma conversa.
     */
    fun conversationOn(context: Context, dayStartMs: Long, dayEndMs: Long): List<NexaMemoryEntry> {
        if (dayEndMs <= dayStartMs) return emptyList()
        return synchronized(lock) {
            loadEntries(prefs(context))
                .filter { it.category == "conversa" && it.createdAt >= dayStartMs && it.createdAt < dayEndMs }
                .sortedWith(compareBy<NexaMemoryEntry>({ it.createdAt }, { it.id }))
        }
    }

    /** "O que conversamos ontem?" em texto falável, honesto quando vazio. */
    fun yesterdayText(context: Context, now: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayStart = cal.timeInMillis
        val entries = conversationOn(context, yesterdayStart, todayStart)
        if (entries.isEmpty()) {
            val base = "Não tenho nada guardado das nossas conversas de ontem."
            return if (isEnabled(context)) base else "$base A memória está desligada no momento."
        }
        val header = if (entries.size == 1) {
            "Ontem tivemos 1 conversa guardada."
        } else {
            "Ontem tivemos ${entries.size} conversas guardadas."
        }
        val builder = StringBuilder(header)
        var shown = 0
        for (entry in entries) {
            val piece = truncate(entry.text.trim(), 400)
            if (shown > 0 && builder.length + piece.length + 1 > 1500) break
            builder.append(' ').append(piece)
            shown++
        }
        val remaining = entries.size - shown
        if (remaining > 0) {
            builder.append(" E mais $remaining ")
                .append(if (remaining == 1) "conversa depois disso." else "conversas depois disso.")
        }
        return builder.toString()
    }

    // ------------------------------------------------------------------
    // Última tarefa e contexto de sessão
    // ------------------------------------------------------------------
    // Contexto é estado de sessão para comandos de continuação ("aumenta
    // mais", "e na TV?"), não memória de longo prazo: grava mesmo com a
    // memória desligada. clearAll apaga os dois.

    /** Guarda a última tarefa em andamento (texto vazio limpa). */
    fun setLastTask(context: Context, text: String) {
        synchronized(lock) {
            val editor = prefs(context).edit()
            val clean = text.trim()
            if (clean.isEmpty()) editor.remove(KEY_LAST_TASK)
            else editor.putString(KEY_LAST_TASK, truncate(clean, MAX_TEXT))
            editor.apply()
        }
    }

    fun lastTask(context: Context): String? = synchronized(lock) {
        readString(prefs(context), KEY_LAST_TASK).trim().ifEmpty { null }
    }

    /**
     * Valor de contexto por chave, ex.: setContext(ctx, "ultimo_assunto", "tv"),
     * setContext(ctx, "ultimo_ajuste", "volume_tv_up"). Valor vazio apaga a chave.
     */
    fun setContext(context: Context, key: String, value: String) {
        val cleanKey = key.trim().lowercase(Locale.ROOT)
        if (cleanKey.isEmpty()) return
        synchronized(lock) {
            val editor = prefs(context).edit()
            val clean = value.trim()
            if (clean.isEmpty()) editor.remove(KEY_CONTEXT_PREFIX + cleanKey)
            else editor.putString(KEY_CONTEXT_PREFIX + cleanKey, truncate(clean, MAX_TEXT))
            editor.apply()
        }
    }

    fun contextValue(context: Context, key: String): String? {
        val cleanKey = key.trim().lowercase(Locale.ROOT)
        if (cleanKey.isEmpty()) return null
        return synchronized(lock) {
            readString(prefs(context), KEY_CONTEXT_PREFIX + cleanKey).trim().ifEmpty { null }
        }
    }

    // ------------------------------------------------------------------
    // Comandos aprendidos
    // ------------------------------------------------------------------
    // Ensinar é um ato explícito do usuário: grava mesmo com a memória
    // desligada (o liga/desliga controla o registro automático).

    /**
     * Ensina: ao ouvir [phrase], executar [actionPhrase]. Ensinar a mesma
     * frase de novo (sem acento/caixa) substitui a ação anterior.
     */
    fun saveLearned(context: Context, phrase: String, actionPhrase: String) {
        val cleanPhrase = truncate(phrase.trim(), 200)
        val cleanAction = truncate(actionPhrase.trim(), 500)
        if (cleanPhrase.isEmpty() || cleanAction.isEmpty()) return
        synchronized(lock) {
            val p = prefs(context)
            val commands = loadLearned(p)
            val wanted = NexaMemoryCodec.normalize(cleanPhrase)
            commands.removeAll { NexaMemoryCodec.normalize(it.phrase) == wanted }
            commands.add(
                NexaLearnedCommand(cleanPhrase, cleanAction, System.currentTimeMillis())
            )
            val trimmed = commands
                .sortedByDescending { it.createdAt }
                .take(MAX_LEARNED)
                .sortedBy { it.createdAt }
            p.edit()
                .putString(KEY_LEARNED, NexaMemoryCodec.encodeLearned(trimmed))
                .apply()
        }
    }

    /** Comandos aprendidos, mais recentes primeiro. */
    fun learned(context: Context): List<NexaLearnedCommand> = synchronized(lock) {
        loadLearned(prefs(context)).sortedByDescending { it.createdAt }
    }

    /** Casa a frase ouvida com um comando aprendido (normalizado exato). */
    fun findLearned(context: Context, phrase: String): NexaLearnedCommand? {
        val wanted = NexaMemoryCodec.normalize(phrase)
        if (wanted.isEmpty()) return null
        return learned(context).firstOrNull { NexaMemoryCodec.normalize(it.phrase) == wanted }
    }

    fun deleteLearned(context: Context, phrase: String) {
        val wanted = NexaMemoryCodec.normalize(phrase)
        if (wanted.isEmpty()) return
        synchronized(lock) {
            val p = prefs(context)
            val commands = loadLearned(p)
            if (commands.removeAll { NexaMemoryCodec.normalize(it.phrase) == wanted }) {
                p.edit()
                    .putString(KEY_LEARNED, NexaMemoryCodec.encodeLearned(commands))
                    .apply()
            }
        }
    }

    // ------------------------------------------------------------------
    // Gatilhos de automação
    // ------------------------------------------------------------------

    /** Gatilhos salvos, ordenados por nome da rotina. */
    fun triggers(context: Context): List<NexaTrigger> = synchronized(lock) {
        loadTriggers(prefs(context)).sortedWith(
            compareBy<NexaTrigger> { NexaMemoryCodec.normalize(it.routineName) }
                .thenBy { it.type }
                .thenBy { it.id }
        )
    }

    /**
     * Salva (ou atualiza, se já existir gatilho com o mesmo id). Id 0 ganha
     * um id novo gerado — releia [triggers] para descobrir qual foi. O tipo
     * é canonicalizado ("Wi-Fi" -> "wifi"). Rotina vazia não salva.
     */
    fun saveTrigger(context: Context, trigger: NexaTrigger) {
        val routine = trigger.routineName.trim()
        if (routine.isEmpty()) return
        synchronized(lock) {
            val p = prefs(context)
            val triggers = loadTriggers(p)
            val id = if (trigger.id == 0L) {
                nextId(p, triggers.maxOfOrNull { it.id } ?: 0L)
            } else {
                trigger.id
            }
            val saved = trigger.copy(
                id = id,
                type = NexaMemoryCodec.canonicalTriggerType(trigger.type),
                value = truncate(trigger.value.trim(), 200),
                routineName = truncate(routine, 200)
            )
            val index = triggers.indexOfFirst { it.id == id }
            if (index >= 0) triggers[index] = saved else triggers.add(saved)
            val trimmed = if (triggers.size > MAX_TRIGGERS) {
                triggers.sortedByDescending { it.id }.take(MAX_TRIGGERS)
            } else {
                triggers
            }
            p.edit()
                .putString(KEY_TRIGGERS, NexaMemoryCodec.encodeTriggers(trimmed))
                .apply()
        }
    }

    fun deleteTrigger(context: Context, id: Long) {
        synchronized(lock) {
            val p = prefs(context)
            val triggers = loadTriggers(p)
            if (triggers.removeAll { it.id == id }) {
                p.edit()
                    .putString(KEY_TRIGGERS, NexaMemoryCodec.encodeTriggers(triggers))
                    .apply()
            }
        }
    }

    fun setTriggerEnabled(context: Context, id: Long, enabled: Boolean) {
        synchronized(lock) {
            val p = prefs(context)
            val triggers = loadTriggers(p)
            val index = triggers.indexOfFirst { it.id == id }
            if (index < 0) return
            triggers[index] = triggers[index].copy(enabled = enabled)
            p.edit()
                .putString(KEY_TRIGGERS, NexaMemoryCodec.encodeTriggers(triggers))
                .apply()
        }
    }
}
