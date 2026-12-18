package com.nexus.nexa

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Calendar

/**
 * Automação e rotinas do Nexa.
 *
 * Uma rotina é uma lista ordenada de frases de comando (as mesmas que o
 * Fernando fala/digita), executadas em sequência pelo motor existente
 * ([MainActivity.executeCommand] via executor de passos). Assim, qualquer
 * comando que o Nexa já entende pode entrar numa rotina sem código novo,
 * e o editor pode oferecer as frases da biblioteca de comandos.
 *
 * Persistência simples em SharedPreferences ("nexa"), codificação própria
 * com URL-encoding por campo — lógica pura e testável sem Android/JSON.
 * Agendamento com AlarmManager + [NexaRoutineReceiver]; sobrevive a
 * reinício reagendando no BOOT_COMPLETED.
 */
data class NexaRoutine(
    val id: String,
    val name: String,
    val steps: List<String>,
    val builtin: Boolean = false
)

/** days: constantes [Calendar.SUNDAY]..[Calendar.SATURDAY]; vazio = todo dia. */
data class NexaSchedule(
    val id: String,
    val routineId: String,
    val hour: Int,
    val minute: Int,
    val days: Set<Int> = emptySet(),
    val enabled: Boolean = true
) {
    fun daysLabel(): String {
        if (days.isEmpty() || days.size == 7) return "todo dia"
        val names = mapOf(
            Calendar.SUNDAY to "dom", Calendar.MONDAY to "seg",
            Calendar.TUESDAY to "ter", Calendar.WEDNESDAY to "qua",
            Calendar.THURSDAY to "qui", Calendar.FRIDAY to "sex",
            Calendar.SATURDAY to "sáb"
        )
        val order = listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY,
            Calendar.SUNDAY
        )
        if (days == order.take(5).toSet()) return "seg a sex"
        if (days == setOf(Calendar.SATURDAY, Calendar.SUNDAY)) return "fim de semana"
        return order.filter { it in days }.joinToString(", ") { names.getValue(it) }
    }

    fun timeLabel(): String = "%02d:%02d".format(hour, minute)
}

object NexaRoutineStore {
    const val PREFS = "nexa"
    private const val KEY_ROUTINES = "rotinas_v1"
    private const val KEY_SCHEDULES = "agendamentos_v1"
    private const val KEY_SEEDED = "rotinas_semeadas_v1"

    /** Modos embutidos; editáveis na aba Rotinas como qualquer rotina. */
    fun defaultRoutines(): List<NexaRoutine> = listOf(
        NexaRoutine(
            id = "modo-cinema",
            name = "Modo cinema",
            steps = listOf(
                "liga a TV",
                "abre a Netflix na TV",
                "volume 20",
                "brilho em 20",
                "ativa o não perturbe"
            ),
            builtin = true
        ),
        NexaRoutine(
            id = "modo-trabalho",
            name = "Modo trabalho",
            steps = listOf(
                "modo vibração",
                "brilho em 70",
                "abre o WhatsApp"
            ),
            builtin = true
        ),
        NexaRoutine(
            id = "modo-dormir",
            name = "Modo dormir",
            steps = listOf(
                "desliga a TV",
                "desliga a lanterna",
                "modo silencioso",
                "ativa o não perturbe",
                "alarme para as 7"
            ),
            builtin = true
        ),
        NexaRoutine(
            id = "desligar-equipamentos",
            name = "Desligar equipamentos",
            steps = listOf(
                "desliga a TV",
                "desliga a lanterna",
                "pausa a música"
            ),
            builtin = true
        )
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadRoutines(context: Context): MutableList<NexaRoutine> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_SEEDED, false)) {
            val defaults = defaultRoutines()
            saveRoutines(context, defaults)
            p.edit().putBoolean(KEY_SEEDED, true).apply()
            return defaults.toMutableList()
        }
        return decodeRoutines(p.getString(KEY_ROUTINES, "") ?: "").toMutableList()
    }

    fun saveRoutines(context: Context, routines: List<NexaRoutine>) {
        prefs(context).edit()
            .putString(KEY_ROUTINES, encodeRoutines(routines))
            .putBoolean(KEY_SEEDED, true)
            .apply()
    }

    fun loadSchedules(context: Context): MutableList<NexaSchedule> =
        decodeSchedules(prefs(context).getString(KEY_SCHEDULES, "") ?: "").toMutableList()

    fun saveSchedules(context: Context, schedules: List<NexaSchedule>) {
        prefs(context).edit().putString(KEY_SCHEDULES, encodeSchedules(schedules)).apply()
    }

    /** Acha rotina pelo nome falado (sem acento/caixa, com ou sem "modo"). */
    fun findBySpokenName(routines: List<NexaRoutine>, spoken: String): NexaRoutine? {
        val wanted = CommandParser.normalize(spoken)
        if (wanted.isBlank()) return null
        val variants = setOf(
            wanted,
            wanted.removePrefix("modo ").removePrefix("rotina "),
            "modo $wanted",
            "rotina $wanted"
        )
        return routines.firstOrNull { CommandParser.normalize(it.name) in variants }
            ?: routines.firstOrNull {
                CommandParser.normalize(it.name).removePrefix("modo ") in variants
            }
    }

    fun newId(prefix: String): String =
        "$prefix-${System.currentTimeMillis().toString(36)}-" +
            (0..9999).random().toString(36)

    // ---- codificação pura (testável) --------------------------------------
    // Rotina: id|builtin|nome|passo1|passo2... (campos URL-encoded)
    // Agendamento: id|rotinaId|hora|minuto|dias(csv)|ligado

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun encodeRoutines(routines: List<NexaRoutine>): String =
        routines.joinToString("\n") { routine ->
            (listOf(routine.id, if (routine.builtin) "1" else "0", routine.name) +
                routine.steps).joinToString("|") { enc(it) }
        }

    fun decodeRoutines(raw: String): List<NexaRoutine> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|").map { dec(it) }
            if (parts.size < 3) return@mapNotNull null
            NexaRoutine(
                id = parts[0],
                builtin = parts[1] == "1",
                name = parts[2],
                steps = parts.drop(3).filter { it.isNotBlank() }
            )
        }

    fun encodeSchedules(schedules: List<NexaSchedule>): String =
        schedules.joinToString("\n") { s ->
            listOf(
                enc(s.id), enc(s.routineId), s.hour.toString(), s.minute.toString(),
                s.days.sorted().joinToString(","), if (s.enabled) "1" else "0"
            ).joinToString("|")
        }

    fun decodeSchedules(raw: String): List<NexaSchedule> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size < 6) return@mapNotNull null
            val hour = parts[2].toIntOrNull() ?: return@mapNotNull null
            val minute = parts[3].toIntOrNull() ?: return@mapNotNull null
            if (hour !in 0..23 || minute !in 0..59) return@mapNotNull null
            NexaSchedule(
                id = dec(parts[0]),
                routineId = dec(parts[1]),
                hour = hour,
                minute = minute,
                days = parts[4].split(",").mapNotNull { it.toIntOrNull() }
                    .filter { it in Calendar.SUNDAY..Calendar.SATURDAY }.toSet(),
                enabled = parts[5] == "1"
            )
        }
}

/** Matemática pura do agendamento: próxima execução a partir de agora. */
object NexaScheduleMath {

    /**
     * Próximo instante (millis) em que [hour]:[minute] ocorre num dos
     * [days] (vazio = todo dia), estritamente depois de [nowMillis].
     */
    fun nextTriggerMillis(
        nowMillis: Long,
        hour: Int,
        minute: Int,
        days: Set<Int>
    ): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // No máximo 8 dias à frente sempre encontra um dia válido.
        repeat(9) {
            val dayOk = days.isEmpty() || cal.get(Calendar.DAY_OF_WEEK) in days
            if (dayOk && cal.timeInMillis > nowMillis) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }
}

/**
 * Agenda os disparos no AlarmManager. Exato quando o Android permite
 * (SCHEDULE_EXACT_ALARM concedida); senão, janela inexata de reserva —
 * a rotina roda perto do horário em vez de não rodar.
 */
object NexaRoutineScheduler {
    const val ACTION_RUN = "com.nexus.nexa.ACAO_ROTINA_AGENDADA"
    const val EXTRA_SCHEDULE_ID = "agendamento_id"
    const val EXTRA_ROUTINE_ID = "rotina_id"

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        return alarms.canScheduleExactAlarms()
    }

    fun scheduleAll(context: Context) {
        val schedules = NexaRoutineStore.loadSchedules(context)
        for (schedule in schedules) {
            if (schedule.enabled) scheduleOne(context, schedule) else cancel(context, schedule)
        }
    }

    fun scheduleOne(context: Context, schedule: NexaSchedule) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val trigger = NexaScheduleMath.nextTriggerMillis(
            System.currentTimeMillis(), schedule.hour, schedule.minute, schedule.days
        )
        val pending = pendingIntent(context, schedule)
        try {
            if (canScheduleExact(context)) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            } else {
                // Reserva: janela de 10 min a partir do horário.
                alarms.setWindow(
                    AlarmManager.RTC_WAKEUP, trigger, 10 * 60_000L, pending
                )
            }
        } catch (_: SecurityException) {
            try {
                alarms.setWindow(AlarmManager.RTC_WAKEUP, trigger, 10 * 60_000L, pending)
            } catch (_: Exception) {
                // Sem alarme possível: a rotina continua executável na mão.
            }
        } catch (_: Exception) {
            // Idem: nunca derrubar o app por causa de agendamento.
        }
    }

    fun cancel(context: Context, schedule: NexaSchedule) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            alarms.cancel(pendingIntent(context, schedule))
        } catch (_: Exception) {
        }
    }

    private fun pendingIntent(context: Context, schedule: NexaSchedule): PendingIntent {
        val intent = Intent(context, NexaRoutineReceiver::class.java).apply {
            action = ACTION_RUN
            putExtra(EXTRA_SCHEDULE_ID, schedule.id)
            putExtra(EXTRA_ROUTINE_ID, schedule.routineId)
        }
        // requestCode estável por agendamento: reagendar substitui o anterior.
        return PendingIntent.getBroadcast(
            context,
            schedule.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/**
 * Recebe o disparo do agendamento e o boot do aparelho.
 *
 * No disparo: reagenda a próxima ocorrência e acorda a faixa inferior já
 * executando a rotina, via notificação de tela cheia (caminho oficial de
 * alarme; abertura direta de tela por receptor é barrada no Android novo).
 * A notificação também fica visível/discreta se a tela cheia não puder
 * abrir — tocar nela executa a rotina.
 */
/** Boot/atualização: reagenda tudo. Exportado (o sistema é quem chama). */
class NexaRoutineBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                NexaRoutineScheduler.scheduleAll(context)
                // Palavra de ativação volta a escutar se estava ligada.
                NexaWakeWordStore.startIfEnabled(context)
            }
        }
    }
}

/** Disparo do AlarmManager. Não exportado: só o próprio Nexa agenda. */
class NexaRoutineReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            NexaRoutineScheduler.ACTION_RUN -> {
                val scheduleId = intent.getStringExtra(NexaRoutineScheduler.EXTRA_SCHEDULE_ID)
                val routineId = intent.getStringExtra(NexaRoutineScheduler.EXTRA_ROUTINE_ID)
                // Reagenda já a próxima ocorrência (dias/horário podem ter mudado).
                val schedules = NexaRoutineStore.loadSchedules(context)
                schedules.firstOrNull { it.id == scheduleId && it.enabled }?.let {
                    NexaRoutineScheduler.scheduleOne(context, it)
                }
                val routine = NexaRoutineStore.loadRoutines(context)
                    .firstOrNull { it.id == routineId }
                    ?: return
                wakeStripRunningRoutine(context, routine)
            }
        }
    }

    private fun wakeStripRunningRoutine(context: Context, routine: NexaRoutine) {
        val stripIntent = Intent(context, NexaStripActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(MainActivity.EXTRA_ROUTINE_ID, routine.id)
        }
        val pending = PendingIntent.getActivity(
            context,
            routine.id.hashCode(),
            stripIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null) {
            try {
                context.startActivity(stripIntent)
            } catch (_: Exception) {
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Rotinas do Nexa",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Rotinas agendadas executando" }
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Nexa: ${routine.name}")
            .setContentText("Executando a rotina agendada…")
            .setCategory(Notification.CATEGORY_ALARM)
            .setPriority(Notification.PRIORITY_HIGH)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(routine.id.hashCode(), notification)
        } catch (_: SecurityException) {
            // Sem permissão de notificação: tenta abrir a faixa direto.
            try {
                context.startActivity(stripIntent)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "nexa_rotinas"
    }
}
