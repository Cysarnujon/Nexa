package com.nexus.nexa

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Padrao dos aplicativos (2026-12-23) na tela de Configuracoes do
 * Nexa, na ordem-base combinada:
 * Atualizacoes, Personalizacao, (blocos que o Nexa ja tinha),
 * Backup e Sobre no fim. Nada que ja existia foi tirado.
 *
 * Codigo dividido em partes: esta tela mora neste arquivo, a
 * aparencia em NexaAparencia, a atualizacao em NexaAtualizacao e o
 * backup em NexaBackup.
 */

/** O que mudou nesta versao (mostrado no Sobre). */
internal val NEXA_O_QUE_MUDOU = listOf(
    "Padrao dos aplicativos: atualizar por dentro do proprio Nexa",
    "Personalizacao: fonte Bricolage Grotesque e temas preto e branco " +
        "(o visual atual continua como opcao e padrao)",
    "Backup: exportar e importar os dados num arquivo " +
        "(chave de IA e pareamento da TV nao vao no arquivo)",
    "Configuracoes na ordem-base: Atualizacoes, Personalizacao, " +
        "Backup e Sobre no fim, sem tirar os blocos que ja existiam",
    "Icones vetoriais desenhados no lugar de emojis na interface",
    "Assinatura fixa: esta versao instala por cima das proximas " +
        "(quem tinha a anterior precisa desinstalar uma vez)"
)

private fun MainActivity.cartaoPadrao(icone: Int, titulo: String): LinearLayout {
    val cartao = card()
    cartao.addView(cardTitle(icone, titulo))
    return cartao
}

private fun MainActivity.textoPadrao(texto: String): TextView =
    label(texto, 13f, MainActivity.COLOR_MUTED).apply {
        setPadding(0, 0, 0, dp(10))
    }

private fun MainActivity.linhaEscolha(
    rotulo: String,
    selecionado: Boolean,
    acao: () -> Unit
): View {
    val linha = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedBg(
            if (selecionado) MainActivity.COLOR_SURFACE_ALT
            else MainActivity.COLOR_BG, 12
        )
        setPadding(dp(14), dp(12), dp(14), dp(12))
        isClickable = true
        contentDescription = rotulo
        setOnClickListener { acao() }
    }
    linha.addView(
        label(if (selecionado) "●" else "○", 15f, MainActivity.COLOR_ACCENT)
    )
    linha.addView(
        label(rotulo, 15f, MainActivity.COLOR_TEXT, bold = selecionado).apply {
            setPadding(dp(10), 0, 0, 0)
        }
    )
    return linha
}

private fun LinearLayout.adicionarComMargem(view: View, margemTopoDp: Int, activity: MainActivity) {
    addView(
        view,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = activity.dp(margemTopoDp) }
    )
}

// ---- Atualizacoes --------------------------------------------------------

internal fun MainActivity.buildAtualizacoesCard(): LinearLayout {
    val cartao = cartaoPadrao(R.drawable.ic_atualizar, "Atualizações")
    cartao.addView(textoPadrao(
        "Versão instalada: ${NexaAtualizacao.versaoAtual(this)}. " +
            "Verifica se saiu versão nova, baixa e abre o instalador " +
            "do Android, sem sair do Nexa."
    ))
    val status = label("", 14f, MainActivity.COLOR_TEXT).apply {
        visibility = View.GONE
        setPadding(0, 0, 0, dp(10))
    }
    cartao.addView(status)
    var nova: NexaAtualizacao.VersaoNova? = null
    val botaoBaixar = actionButton("Baixar e instalar", accent = true).apply {
        visibility = View.GONE
    }
    val botaoVerificar = actionButton("Verificar atualização", accent = true)
    botaoVerificar.setOnClickListener {
        botaoVerificar.isEnabled = false
        status.visibility = View.VISIBLE
        status.text = "Verificando…"
        Thread {
            val resultado = runCatching { NexaAtualizacao.verificar(this) }
            runOnUiThread {
                botaoVerificar.isEnabled = true
                resultado.fold(
                    onSuccess = { encontrada ->
                        nova = encontrada
                        if (encontrada == null) {
                            status.text = "Você já está na última versão " +
                                "(${NexaAtualizacao.versaoAtual(this)})."
                            botaoBaixar.visibility = View.GONE
                        } else {
                            val mb = if (encontrada.tamanho > 0) {
                                " (${encontrada.tamanho / 1_000_000} MB)"
                            } else ""
                            status.text = "Versão nova: ${encontrada.versao}$mb" +
                                if (encontrada.notas.isNotBlank()) {
                                    "\n${encontrada.notas.take(400)}"
                                } else ""
                            botaoBaixar.visibility = View.VISIBLE
                        }
                    },
                    onFailure = { erro ->
                        status.text = "Não consegui verificar agora: " +
                            (erro.message ?: "erro de rede") +
                            ". Confira a internet e tente de novo."
                    }
                )
            }
        }.start()
    }
    botaoBaixar.setOnClickListener {
        val versaoNova = nova ?: return@setOnClickListener
        if (!NexaAtualizacao.podeInstalar(this)) {
            status.visibility = View.VISIBLE
            status.text = "O Android pede uma permissão para o Nexa " +
                "instalar a atualização. Libere na tela que vai abrir " +
                "e toque em Baixar e instalar de novo."
            NexaAtualizacao.pedirPermissaoInstalar(this)
            return@setOnClickListener
        }
        botaoBaixar.isEnabled = false
        botaoVerificar.isEnabled = false
        status.visibility = View.VISIBLE
        status.text = "Baixando a versão ${versaoNova.versao}…"
        Thread {
            val resultado = runCatching {
                NexaAtualizacao.baixar(this, versaoNova) { pct ->
                    runOnUiThread {
                        status.text = if (pct >= 0) {
                            "Baixando a versão ${versaoNova.versao}… $pct%"
                        } else {
                            "Baixando a versão ${versaoNova.versao}…"
                        }
                    }
                }
            }
            runOnUiThread {
                botaoBaixar.isEnabled = true
                botaoVerificar.isEnabled = true
                resultado.fold(
                    onSuccess = { arquivo ->
                        status.text = "Download pronto. Confirme a " +
                            "instalação na tela do Android."
                        runCatching { NexaAtualizacao.instalar(this, arquivo) }
                            .onFailure { erro ->
                                status.text = "Baixou, mas o instalador " +
                                    "não abriu: ${erro.message ?: "erro"}"
                            }
                    },
                    onFailure = { erro ->
                        status.text = "O download falhou: " +
                            (erro.message ?: "erro de rede") +
                            ". Tente de novo."
                    }
                )
            }
        }.start()
    }
    cartao.addView(botaoVerificar)
    cartao.adicionarComMargem(botaoBaixar, 10, this)
    return cartao
}

// ---- Personalizacao ------------------------------------------------------

internal fun MainActivity.buildPersonalizacaoCard(): LinearLayout {
    val cartao = cartaoPadrao(R.drawable.ic_personalizar, "Personalização")
    cartao.addView(textoPadrao(
        "Tema e fonte do Nexa. O visual que você já tinha continua " +
            "como opção e é o padrão; nada do que já existia foi tirado."
    ))

    cartao.addView(label("Tema", 15f, MainActivity.COLOR_TEXT, bold = true)
        .apply { setPadding(0, dp(4), 0, dp(8)) })
    val temaAtual = NexaAparencia.tema(this)
    val temas = listOf(
        NexaAparencia.TEMA_ATUAL to "Atual (escuro do Nexa)",
        NexaAparencia.TEMA_PRETO to "Preto",
        NexaAparencia.TEMA_BRANCO to "Branco",
        NexaAparencia.TEMA_AUTOMATICO to "Automático (segue o aparelho)"
    )
    for ((valor, rotulo) in temas) {
        cartao.adicionarComMargem(
            linhaEscolha(rotulo, temaAtual == valor) {
                if (NexaAparencia.tema(this) != valor) {
                    NexaAparencia.salvarTema(this, valor)
                    recreate()
                }
            }, 6, this
        )
    }

    cartao.addView(label("Fonte", 15f, MainActivity.COLOR_TEXT, bold = true)
        .apply { setPadding(0, dp(16), 0, dp(8)) })
    val fonteAtual = NexaAparencia.fonte(this)
    val fontes = listOf(
        NexaAparencia.FONTE_ATUAL to "Atual (padrão do aparelho)",
        NexaAparencia.FONTE_BRICOLAGE to "Bricolage Grotesque"
    )
    for ((valor, rotulo) in fontes) {
        cartao.adicionarComMargem(
            linhaEscolha(rotulo, fonteAtual == valor) {
                if (NexaAparencia.fonte(this) != valor) {
                    NexaAparencia.salvarFonte(this, valor)
                    recreate()
                }
            }, 6, this
        )
    }

    // Previa sempre na Bricolage de verdade, para ver a fonte mesmo
    // antes de escolher.
    val previa = label(
        "Prévia: Nexa — seu assistente pessoal",
        17f, MainActivity.COLOR_TEXT, bold = true
    ).apply { setPadding(0, dp(16), 0, 0) }
    NexaAparencia.carregarBricolage(this, negrito = true)?.let {
        previa.typeface = it
    } ?: run { previa.typeface = Typeface.DEFAULT_BOLD }
    cartao.addView(previa)
    return cartao
}

// ---- Backup --------------------------------------------------------------

internal fun MainActivity.buildBackupCard(
    onExportar: () -> Unit,
    onImportar: () -> Unit
): LinearLayout {
    val cartao = cartaoPadrao(R.drawable.ic_backup, "Backup")
    cartao.addView(textoPadrao(
        "Guarda os dados do Nexa num arquivo: rotinas, agendamentos, " +
            "ações personalizadas, memória, comandos aprendidos e " +
            "ajustes. Por segurança, a chave de IA e o pareamento da " +
            "TV não vão no arquivo — depois de importar, cole a chave " +
            "e pareie a TV de novo."
    ))
    val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    linha.addView(
        actionButton("Exportar backup", accent = true).apply {
            setOnClickListener { onExportar() }
        },
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    )
    linha.addView(
        actionButton("Importar backup").apply {
            setOnClickListener { onImportar() }
        },
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { leftMargin = dp(10) }
    )
    cartao.addView(linha)
    return cartao
}

// ---- Sobre ---------------------------------------------------------------

internal fun MainActivity.buildSobreCard(): LinearLayout {
    val cartao = cartaoPadrao(R.drawable.ic_sobre, "Sobre")
    cartao.addView(label(
        "Nexa ${NexaAtualizacao.versaoAtual(this)}",
        17f, MainActivity.COLOR_TEXT, bold = true
    ).apply { setPadding(0, 0, 0, dp(4)) })
    cartao.addView(textoPadrao(
        "Assistente pessoal por comandos de regra em português, sem " +
            "depender de IA. A IA é só complemento, uma ativa por vez."
    ))
    cartao.addView(label("O que mudou nesta versão", 15f,
        MainActivity.COLOR_TEXT, bold = true)
        .apply { setPadding(0, dp(4), 0, dp(8)) })
    for (item in NEXA_O_QUE_MUDOU) {
        cartao.addView(label("• $item", 14f, MainActivity.COLOR_MUTED)
            .apply { setPadding(0, dp(2), 0, dp(2)) })
    }
    return cartao
}

internal fun MainActivity.avisarPadrao(mensagem: String) {
    Toast.makeText(this, mensagem, Toast.LENGTH_LONG).show()
}
