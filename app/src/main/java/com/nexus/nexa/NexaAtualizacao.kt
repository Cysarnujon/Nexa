package com.nexus.nexa

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Padrao dos aplicativos (2026-12-23): atualizar por dentro do
 * proprio aplicativo, do mesmo jeito do Baixar/DroidStore/Crafting.
 * Olha a ultima release no GitHub (o CI gerar-apk.yml publica o APK
 * na release), baixa e abre o instalador do sistema.
 */
object NexaAtualizacao {

    private const val REPO = "Cysarnujon/Nexa"

    data class VersaoNova(
        val versao: String,
        val urlApk: String,
        val tamanho: Long,
        val notas: String
    )

    fun versaoAtual(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
            .versionName ?: "?"
    }.getOrDefault("?")

    fun codigoAtual(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)

    private fun comparar(a: String, b: String): Int {
        val pa = a.removePrefix("v").split(".")
            .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.removePrefix("v").split(".")
            .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = (pa.getOrNull(i) ?: 0) - (pb.getOrNull(i) ?: 0)
            if (d != 0) return d
        }
        return 0
    }

    /**
     * Null = ja esta na ultima (ou nao achou release com APK).
     * Lanca excecao em falha de rede para a tela mostrar o erro real.
     */
    fun verificar(context: Context): VersaoNova? {
        val conexao = URL("https://api.github.com/repos/$REPO/releases/latest")
            .openConnection() as HttpURLConnection
        conexao.connectTimeout = 15_000
        conexao.readTimeout = 15_000
        conexao.setRequestProperty("Accept", "application/vnd.github+json")
        conexao.setRequestProperty("User-Agent", "Nexa")
        if (conexao.responseCode == 404) return null
        if (conexao.responseCode != 200) {
            throw IllegalStateException("GitHub respondeu ${conexao.responseCode}")
        }
        val json = JSONObject(conexao.inputStream.bufferedReader().readText())
        val tag = json.optString("tag_name", "")
        if (tag.isBlank() || comparar(tag, versaoAtual(context)) <= 0) return null
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                return VersaoNova(
                    tag.removePrefix("v"),
                    asset.optString("browser_download_url"),
                    asset.optLong("size", 0),
                    json.optString("body", "")
                )
            }
        }
        return null
    }

    /** Baixa com progresso (0..100, -1 sem tamanho) e devolve o arquivo. */
    fun baixar(context: Context, nova: VersaoNova, progresso: (Int) -> Unit): File {
        val destino = File(context.cacheDir, "nexa-${nova.versao}.apk")
        val conexao = URL(nova.urlApk).openConnection() as HttpURLConnection
        conexao.connectTimeout = 20_000
        conexao.readTimeout = 60_000
        conexao.setRequestProperty("User-Agent", "Nexa")
        conexao.instanceFollowRedirects = true
        if (conexao.responseCode !in 200..299) {
            throw IllegalStateException("Download respondeu ${conexao.responseCode}")
        }
        val total = if (nova.tamanho > 0) nova.tamanho else conexao.contentLengthLong
        conexao.inputStream.use { entrada ->
            destino.outputStream().use { saida ->
                val buffer = ByteArray(64 * 1024)
                var lidos = 0L
                var ultimo = -1
                while (true) {
                    val n = entrada.read(buffer)
                    if (n < 0) break
                    saida.write(buffer, 0, n)
                    lidos += n
                    val pct = if (total > 0) (lidos * 100 / total).toInt() else -1
                    if (pct != ultimo) {
                        ultimo = pct
                        progresso(pct)
                    }
                }
            }
        }
        if (destino.length() == 0L) throw IllegalStateException("APK baixado vazio")
        return destino
    }

    /** Android 8+ pede permissao por aplicativo para instalar APK. */
    fun podeInstalar(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 ||
            context.packageManager.canRequestPackageInstalls()

    /** Abre a tela do sistema para liberar instalar pelo Nexa. */
    fun pedirPermissaoInstalar(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun instalar(context: Context, arquivo: File) {
        val uri = Uri.parse("content://${context.packageName}.arquivos/${arquivo.name}")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
        }
        context.startActivity(intent)
    }
}

/** Serve o APK baixado para o instalador do Android, sem biblioteca nova. */
class NexaProvedorArquivo : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val ctx = context ?: return null
        val nome = uri.lastPathSegment
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: return null
        val arquivo = File(ctx.cacheDir, nome)
        if (!arquivo.exists()) return null
        return ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        args: Array<out String>?
    ): Int = 0
}
