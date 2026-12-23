package com.nexus.nexa

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Padrao dos aplicativos (2026-12-23): backup exportar/importar num
 * arquivo, do mesmo jeito nos aplicativos.
 *
 * Os dados do Nexa moram em SharedPreferences ("nexa" e "nexa_ia").
 * O backup e um JSON com essas preferencias.
 *
 * SEGREDOS FORA DO BACKUP, de proposito:
 * - chave de IA (Gemini/NVIDIA): fica criptografada com o KeyStore
 *   deste aparelho; nao viaja em texto puro nem cifrada (em outro
 *   aparelho nao abriria). Depois de importar, cola a chave de novo.
 * - certificado/chave privada do pareamento com a TV: depois de
 *   importar, pareia a TV de novo.
 * O resto entra: rotinas, agendamentos, acoes personalizadas,
 * memoria, comandos aprendidos, historico, palavra de ativacao,
 * provedor de IA ativo, tema/fonte do padrao etc.
 */
object NexaBackup {

    private val ARQUIVOS_PREFS = listOf("nexa", "nexa_ia")

    private val CHAVES_SECRETAS = setOf(
        "tv_cert_b64", "tv_key_b64", "tv_paired",
        "chave_iv", "chave_cifrada",
        "nvidia_chave_iv", "nvidia_chave_cifrada"
    )

    const val NOME_ARQUIVO = "nexa-backup.json"

    fun exportar(context: Context): String {
        val raiz = JSONObject()
        raiz.put("aplicativo", "Nexa")
        raiz.put("formato", 1)
        raiz.put("versao", NexaAtualizacao.versaoAtual(context))
        raiz.put("exportado_em", System.currentTimeMillis())
        val prefsJson = JSONObject()
        for (nome in ARQUIVOS_PREFS) {
            val prefs = context.getSharedPreferences(nome, Context.MODE_PRIVATE)
            val arquivo = JSONObject()
            for ((chave, valor) in prefs.all) {
                if (chave in CHAVES_SECRETAS) continue
                val item = JSONObject()
                when (valor) {
                    is String -> { item.put("t", "s"); item.put("v", valor) }
                    is Boolean -> { item.put("t", "b"); item.put("v", valor) }
                    is Int -> { item.put("t", "i"); item.put("v", valor) }
                    is Long -> { item.put("t", "l"); item.put("v", valor) }
                    is Float -> { item.put("t", "f"); item.put("v", valor.toDouble()) }
                    is Set<*> -> {
                        item.put("t", "set")
                        item.put("v", JSONArray(valor.map { it.toString() }))
                    }
                    else -> continue
                }
                arquivo.put(chave, item)
            }
            prefsJson.put(nome, arquivo)
        }
        raiz.put("preferencias", prefsJson)
        return raiz.toString(2)
    }

    data class ResultadoImportacao(val itens: Int)

    /**
     * Importa substituindo as preferencias atuais pelos valores do
     * backup (segredos atuais deste aparelho sao preservados: chave
     * de IA e pareamento da TV daqui nao sao apagados nem trocados).
     */
    fun importar(context: Context, texto: String): ResultadoImportacao {
        val raiz = JSONObject(texto)
        require(raiz.optString("aplicativo") == "Nexa") {
            "Este arquivo nao e um backup do Nexa."
        }
        val prefsJson = raiz.optJSONObject("preferencias")
            ?: throw IllegalArgumentException("Backup sem preferencias.")
        var itens = 0
        for (nome in ARQUIVOS_PREFS) {
            val arquivo = prefsJson.optJSONObject(nome) ?: continue
            val editor = context
                .getSharedPreferences(nome, Context.MODE_PRIVATE).edit()
            val chaves = arquivo.keys()
            while (chaves.hasNext()) {
                val chave = chaves.next()
                if (chave in CHAVES_SECRETAS) continue
                val item = arquivo.optJSONObject(chave) ?: continue
                when (item.optString("t")) {
                    "s" -> editor.putString(chave, item.optString("v"))
                    "b" -> editor.putBoolean(chave, item.optBoolean("v"))
                    "i" -> editor.putInt(chave, item.optInt("v"))
                    "l" -> editor.putLong(chave, item.optLong("v"))
                    "f" -> editor.putFloat(chave, item.optDouble("v").toFloat())
                    "set" -> {
                        val arr = item.optJSONArray("v") ?: JSONArray()
                        val conjunto = mutableSetOf<String>()
                        for (i in 0 until arr.length()) conjunto.add(arr.optString(i))
                        editor.putStringSet(chave, conjunto)
                    }
                    else -> continue
                }
                itens++
            }
            editor.apply()
        }
        return ResultadoImportacao(itens)
    }
}
