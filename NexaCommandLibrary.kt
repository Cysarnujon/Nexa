package com.nexus.nexa

/**
 * Biblioteca de comandos do Nexa (menu lateral esquerdo).
 *
 * Estrutura de dados no código espelhando `comandos-android.md`:
 * categorias -> subcategorias -> comandos. Cada comando tem título,
 * frase de exemplo (quando executável, tocar executa; quando é modelo
 * com lacuna, tocar preenche a barra de digitar) e selo de estado:
 * ✅ funciona, 🔐 precisa de permissão especial/acessibilidade ligada,
 * ⏳ planejado/fase seguinte, ⛔ o Android não permite para app comum
 * (nesses casos, quando faz sentido, o Nexa abre a tela do sistema).
 *
 * A categoria "Apps" é dinâmica: os aplicativos instalados entram em
 * tempo de execução (ver MainActivity), sem travar a interface.
 */
enum class NexaCommandStatus(val badge: String, val label: String) {
    OK("✅", "Funciona"),
    LOCK("🔐", "Precisa ligar permissão/acessibilidade"),
    SOON("⏳", "Planejado"),
    BLOCKED("⛔", "Android não permite direto")
}

data class NexaLibraryCommand(
    val title: String,
    /** Frase de exemplo; null quando ainda não é executável. */
    val phrase: String?,
    val status: NexaCommandStatus,
    /** true = modelo com lacuna (ex.: "rota para …"): preenche a barra. */
    val template: Boolean = false,
    val note: String? = null
)

data class NexaLibrarySubcategory(
    val title: String,
    val commands: List<NexaLibraryCommand>
)

data class NexaLibraryCategory(
    val title: String,
    val icon: String,
    val subcategories: List<NexaLibrarySubcategory>
)

object NexaCommandLibrary {

    private fun ok(title: String, phrase: String, note: String? = null) =
        NexaLibraryCommand(title, phrase, NexaCommandStatus.OK, note = note)

    private fun lock(title: String, phrase: String, note: String? = null) =
        NexaLibraryCommand(title, phrase, NexaCommandStatus.LOCK, note = note)

    private fun soon(title: String, note: String? = null) =
        NexaLibraryCommand(title, null, NexaCommandStatus.SOON, note = note)

    private fun blocked(title: String, phrase: String? = null, note: String? = null) =
        NexaLibraryCommand(title, phrase, NexaCommandStatus.BLOCKED, note = note)

    private fun model(title: String, phrase: String, note: String? = null) =
        NexaLibraryCommand(title, phrase, NexaCommandStatus.OK, template = true, note = note)

    val categories: List<NexaLibraryCategory> = listOf(
        NexaLibraryCategory(
            "Android", "🤖",
            listOf(
                NexaLibrarySubcategory(
                    "Controle do celular",
                    listOf(
                        ok("Aumentar volume do celular", "aumenta o volume do celular"),
                        ok("Diminuir volume do celular", "diminui o volume do celular"),
                        ok("Volume da mídia", "aumenta o volume da mídia"),
                        ok("Volume do toque", "aumenta o volume do toque"),
                        ok("Silenciar o celular", "silencia o celular"),
                        ok("Modo silencioso", "modo silencioso"),
                        ok("Modo vibração", "modo vibração"),
                        ok("Modo normal (som)", "tira do silencioso"),
                        blocked("Modo avião", "abre o modo avião", "Abre a tela do sistema"),
                        blocked("Wi-Fi ligar/desligar", "liga o wi-fi", "Abre as configurações de Wi-Fi; direto o Android não permite"),
                        blocked("Dados móveis ligar/desligar", "liga os dados móveis", "Abre a tela de dados móveis; direto o Android não permite"),
                        blocked("Bluetooth ligar/desligar", "abre o bluetooth", "Abre as configurações de Bluetooth"),
                        ok("Ligar a lanterna", "liga a lanterna"),
                        ok("Desligar a lanterna", "desliga a lanterna"),
                        lock("Aumentar o brilho", "aumenta o brilho", "Conceder “alterar configurações” uma vez"),
                        lock("Diminuir o brilho", "diminui o brilho", "Conceder “alterar configurações” uma vez"),
                        ok("Economia de bateria", "abre a economia de bateria", "Abre a tela do sistema"),
                        ok("Nível da bateria", "quanto tem de bateria"),
                        lock("Bloquear a tela", "bloqueia a tela", "Acessibilidade ligada; Android 9+"),
                        lock("Captura de tela", "tira print", "Acessibilidade ligada; Android 9+"),
                        soon("Gravar a tela", "Exige consentimento do sistema a cada gravação"),
                        lock("Reiniciar / desligar o celular", "desliga o celular", "Pede confirmação e abre o menu de energia; direto só sistema/root")
                    )
                ),
                NexaLibrarySubcategory(
                    "Aplicativos",
                    listOf(
                        model("Abrir aplicativo pelo nome", "abre o ", "Complete com o nome do app"),
                        soon("Fechar aplicativo", "“Volta”, “tela inicial” e recentes já funcionam"),
                        lock("Aplicativos recentes", "aplicativos recentes", "Acessibilidade ligada"),
                        ok("Abrir configurações", "abre as configurações"),
                        ok("Abrir a câmera", "abre a câmera"),
                        ok("Abrir a galeria", "abre a galeria"),
                        ok("Abrir contatos", "abre os contatos"),
                        ok("Abrir o telefone", "abre o telefone"),
                        ok("Abrir mensagens", "abre as mensagens"),
                        ok("Abrir o navegador", "abre o navegador"),
                        ok("Abrir a Play Store", "abre a play store"),
                        model("Desinstalar aplicativo", "desinstala o ", "Abre a confirmação do Android"),
                        ok("Aplicativos instalados", "quais aplicativos instalados")
                    )
                ),
                NexaLibrarySubcategory(
                    "Chamadas e mensagens",
                    listOf(
                        model("Ligar para contato", "liga para ", "Abre o discador preenchido"),
                        soon("Atender / recusar / encerrar chamada"),
                        model("Enviar SMS", "manda sms para ", "Complete: nome dizendo a mensagem"),
                        soon("Ler SMS"),
                        soon("Criar contato", "Abrir contatos já funciona"),
                        model("Pesquisar contato", "pesquisa contato "),
                        soon("Compartilhar contato")
                    )
                ),
                NexaLibrarySubcategory(
                    "Internet e conectividade",
                    listOf(
                        blocked("Conectar ao Wi-Fi", "abre o wi-fi", "Abre a tela de redes"),
                        blocked("Ponto de acesso / compartilhar internet", "abre o ponto de acesso", "Abre a tela de rede"),
                        blocked("NFC ligar/desligar", "abre o nfc", "Abre a tela de NFC"),
                        ok("Conectar dispositivo Bluetooth", "abre o bluetooth", "Abre a tela de Bluetooth"),
                        ok("Ver redes disponíveis", "abre o wi-fi", "Na tela de Wi-Fi")
                    )
                ),
                NexaLibrarySubcategory(
                    "Áudio e mídia",
                    listOf(
                        ok("Tocar músicas do aparelho", "toca música", "Arquivos do aparelho, player do Nexa"),
                        model("Tocar música/artista específico", "toca ", "Ex.: toca legião urbana"),
                        ok("Minhas músicas", "minhas músicas", "Lista os arquivos de música"),
                        ok("Pausar a música", "pausa a música"),
                        ok("Próxima música", "próxima música"),
                        ok("Música anterior", "música anterior"),
                        ok("Avançar o áudio", "avança o áudio"),
                        ok("Retroceder o áudio", "retrocede o áudio"),
                        ok("Avançar/retroceder 10s", "avança a música"),
                        soon("Ativar legendas", "Depende do app que está tocando")
                    )
                ),
                NexaLibrarySubcategory(
                    "Tela e navegação",
                    listOf(
                        lock("Voltar", "volta", "Acessibilidade ligada"),
                        lock("Tela inicial", "tela inicial", "Acessibilidade ligada"),
                        lock("Painel de notificações", "abre as notificações", "Acessibilidade ligada"),
                        lock("Configurações rápidas", "configurações rápidas", "Acessibilidade ligada"),
                        lock("Girar tela / bloquear rotação", "trava a rotação", "Conceder “alterar configurações” uma vez; “gira a tela” e “destrava a rotação” também"),
                        ok("Modo escuro", "ativa o modo escuro", "Abre as configurações de tela"),
                        ok("Modo claro", "ativa o modo claro", "Abre as configurações de tela"),
                        ok("Tamanho da fonte/tela", "abre as configurações de tela"),
                        lock("Dividir a tela", "divide a tela", "Acessibilidade ligada"),
                        lock("Não perturbe", "ativa o não perturbe", "Conceder acesso uma vez")
                    )
                ),
                NexaLibrarySubcategory(
                    "Arquivos e armazenamento",
                    listOf(
                        ok("Gerenciador de arquivos", "abre o gerenciador de arquivos"),
                        soon("Criar/copiar/mover/renomear/excluir arquivo", "Dentro do gerenciador"),
                        soon("Pesquisar arquivo"),
                        ok("Espaço livre", "quanto espaço livre")
                    )
                ),
                NexaLibrarySubcategory(
                    "Notificações",
                    listOf(
                        lock("Mostrar notificações", "abre as notificações", "Acessibilidade ligada"),
                        lock("Ler notificações", "lê as notificações", "Acesso a notificações ligado"),
                        lock("Limpar notificações", "limpa as notificações", "Acesso a notificações ligado"),
                        lock("Abrir última notificação", "abre a última notificação", "Acesso a notificações ligado"),
                        ok("Silenciar notificações", "ativa o não perturbe", "Com acesso concedido")
                    )
                ),
                NexaLibrarySubcategory(
                    "Localização e mapas",
                    listOf(
                        blocked("Localização ligar/desligar", "abre a localização", "Abre a tela de localização"),
                        lock("Onde estou", "onde estou", "Permissão de localização pedida na hora"),
                        ok("Abrir os mapas", "abre os mapas"),
                        model("Traçar rota", "rota para "),
                        soon("Compartilhar localização")
                    )
                ),
                NexaLibrarySubcategory(
                    "Segurança e privacidade",
                    listOf(
                        ok("Permissões dos aplicativos", "abre as permissões"),
                        ok("Configurações de segurança", "abre as configurações de segurança"),
                        soon("Gerenciador de senhas", "Depende do aparelho/conta"),
                        ok("Verificar atualizações", "verifica atualizações", "Abre a tela do sistema"),
                        ok("Dispositivos conectados", "abre o bluetooth", "Nas configurações de Bluetooth")
                    )
                ),
                NexaLibrarySubcategory(
                    "Sensores e hardware",
                    listOf(
                        ok("Sensores disponíveis", "quais sensores"),
                        soon("Orientação / acelerômetro / giroscópio ao vivo"),
                        ok("Temperatura e carga da bateria", "quanto tem de bateria"),
                        ok("Informações do aparelho", "informações do aparelho")
                    )
                ),
                NexaLibrarySubcategory(
                    "Automação",
                    listOf(
                        ok("Modo cinema", "modo cinema", "TV + Netflix + volume + brilho baixo + não perturbe"),
                        ok("Modo trabalho", "modo trabalho", "Vibração + brilho + WhatsApp"),
                        ok("Modo dormir", "modo dormir", "TV desligada + silencioso + alarme"),
                        ok("Desligar equipamentos", "desligar equipamentos", "TV + lanterna + música"),
                        model("Agendar rotina por voz", "todo dia às 23h modo dormir", "Troque horário e rotina"),
                        model("Executar rotina própria", "rotina ", "Complete com o nome criado na aba Rotinas"),
                        lock("Gatilhos (fone, Wi-Fi, Bluetooth, abrir app)", "ajuda", "Configurar na aba Rotinas; precisa acessibilidade"),
                        model("Ensinar comando", "quando eu disser ", "Ex.: quando eu disser festa, faça modo cinema")
                    )
                ),
                NexaLibrarySubcategory(
                    "Ações personalizadas",
                    listOf(
                        ok("Hora de focar (exemplo)", "hora de focar", "Exemplo editável em ☰ › ⚡ Ações"),
                        ok("Preparar o celular (exemplo)", "preparar o celular", "Exemplo editável em ☰ › ⚡ Ações"),
                        model("Executar ação própria", "ação ", "Complete com o nome criado em ☰ › ⚡ Ações; ou fale só o nome"),
                        ok("Criar ação com blocos", "ajuda", "Menu lateral ☰ › ⚡ Ações: falar, abrir app/site, chamar endereço, post, esperar, vibrar, lanterna, volume mídia, brilho, comando, rotina, voltar/início/recentes/notificações"),
                        lock("Blocos de tela de qualquer app", "ajuda", "Nas ⚡ Ações: tocar: Salvar, digitar: texto, digitar em busca: texto, rolar até achar: Nome, esperar aparecer: Nome, ler valor: Total -> total. Precisa da acessibilidade ligada; sem IA"),
                        ok("Lógica: se, repetir, variável e conta", "ajuda", "Nas ⚡ Ações: se: tela tem X / bateria acima de 50 / hora entre 8 e 18 / wifi Casa / {total} > 50, senão, fim se; repetir: 3 e repetir até aparecer: Nome; guardar: nome = valor; conta: total = {preco} * 2. Use {variavel} nos outros blocos"),
                        ok("Editor visual de blocos", "ajuda", "☰ › ⚡ Ações › Editor visual: toque em ＋ Bloco, preencha o campo, reordene com ↑ ↓, edite com ✏️ e apague com 🗑. O editor de texto continua como alternativa"),
                        ok("Exportar/importar ação", "ajuda", "JSON de copiar e colar, em ☰ › ⚡ Ações")
                    )
                ),
                NexaLibrarySubcategory(
                    "Memória e aprendizado",
                    listOf(
                        model("Guardar na memória", "lembra que ", "Ex.: lembra que meu nome é Fernando"),
                        ok("O que você lembra de mim", "o que você lembra de mim"),
                        ok("O que conversamos ontem", "o que conversamos ontem"),
                        ok("Continue de onde paramos", "continue de onde paramos"),
                        model("Esquecer algo", "esqueça ", "Ex.: esqueça meu nome"),
                        ok("Desligar a memória", "desliga a memória"),
                        ok("Ligar a memória", "liga a memória")
                    )
                ),
                NexaLibrarySubcategory(
                    "Controle da voz",
                    listOf(
                        ok("Fale mais devagar", "fale mais devagar"),
                        ok("Fale mais rápido", "fale mais rápido"),
                        ok("Repita o que disse", "repita o que disse"),
                        ok("Mude sua voz", "mude sua voz"),
                        ok("Responda por texto", "responda por texto"),
                        ok("Responda por voz", "responda por voz")
                    )
                ),
                NexaLibrarySubcategory(
                    "Perguntas e contas",
                    listOf(
                        ok("Clima de hoje", "como está o clima", "Open-Meteo, sem chave; usa localização já permitida"),
                        ok("Clima de amanhã", "vai chover amanhã"),
                        model("Calculadora", "quanto é ", "Ex.: quanto é 15% de 200; raiz de 144"),
                        model("Converter unidades", "converte ", "Ex.: converte 10 km para milhas"),
                        ok("Cotação do dólar", "quanto vale um dólar", "Fonte gratuita sem chave"),
                        ok("Notícias de hoje", "notícias de hoje"),
                        model("Traduzir", "como se diz ", "Ex.: como se diz bom dia em inglês")
                    )
                ),
                NexaLibrarySubcategory(
                    "Palavra de ativação e automações",
                    listOf(
                        lock("Acordar falando Nexa", "ajuda", "Ligar na aba Acessibilidade; detector local e offline, sensibilidade ajustável — microfone contínuo ainda gasta bateria"),
                        lock("Automações quando/se/faça", "ajuda", "Aba Rotinas: bateria, carregador, tela, fone, Wi-Fi, Bluetooth, app + condição"),
                        lock("Casa inteligente HTTP", "ajuda", "Aba Rotinas: modelos de lâmpada/tomada e descoberta na rede local"),
                        lock("Sugestões proativas", "ajuda", "Aba Rotinas; só sugere, nunca executa sozinho")
                    )
                ),
                NexaLibrarySubcategory(
                    "Hora, alarme e timer",
                    listOf(
                        ok("Que horas são", "que horas são"),
                        ok("Que dia é hoje", "que dia é hoje"),
                        model("Criar alarme", "alarme para as ", "Ex.: alarme para as 7 e meia"),
                        model("Criar timer", "timer de ", "Ex.: timer de 10 minutos"),
                        ok("Ajuda", "ajuda")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "TV", "📺",
            listOf(
                NexaLibrarySubcategory(
                    "Philips / Android TV",
                    listOf(
                        ok("Ligar a TV", "liga a TV"),
                        ok("Desligar a TV", "desliga a TV"),
                        ok("Aumentar o volume da TV", "aumenta o volume"),
                        ok("Diminuir o volume da TV", "diminui o volume"),
                        model("Volume exato da TV", "volume ", "Ex.: volume 20"),
                        ok("Silenciar a TV", "silencia a TV"),
                        ok("Canal para cima", "canal para cima"),
                        ok("Canal para baixo", "canal para baixo"),
                        ok("Netflix na TV", "abre a Netflix na TV"),
                        ok("YouTube na TV", "abre o YouTube na TV"),
                        ok("Prime Video na TV", "abre o Prime na TV"),
                        ok("Tela inicial da TV", "tela inicial da TV"),
                        ok("Voltar na TV", "volta na TV"),
                        ok("Pausar na TV", "pausa"),
                        ok("Continuar na TV", "continua")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "YouTube", "▶️",
            listOf(
                NexaLibrarySubcategory(
                    "Reprodução",
                    listOf(
                        ok("Abrir YouTube", "abre o youtube"),
                        ok("Reproduzir vídeo", "reproduz o vídeo"),
                        ok("Pausar vídeo", "pausa o vídeo", "“Pausa” sozinho continua sendo da TV"),
                        ok("Continuar reprodução", "continua o vídeo"),
                        ok("Avançar vídeo", "avança o vídeo"),
                        ok("Voltar vídeo", "volta o vídeo 10 segundos"),
                        ok("Próximo vídeo", "próximo vídeo"),
                        ok("Vídeo anterior", "vídeo anterior"),
                        ok("Reiniciar vídeo", "reinicia o vídeo"),
                        ok("Reproduzir do início", "reproduz o vídeo do início"),
                        lock("Ativar tela cheia", "ativa a tela cheia do vídeo", "Acessibilidade ligada; botão visível no vídeo"),
                        lock("Sair da tela cheia", "sai da tela cheia do vídeo", "Acessibilidade ligada; botão visível no vídeo")
                    )
                ),
                NexaLibrarySubcategory(
                    "Pesquisa",
                    listOf(
                        model("Pesquisar no YouTube", "procura no youtube ", "Ex.: procura no youtube Gusttavo Lima"),
                        model("Buscar no YouTube", "buscar ", "Complete e termine com “no youtube”"),
                        model("Buscar música", "buscar música ", "Complete e termine com “no youtube”"),
                        model("Buscar vídeos sobre", "buscar vídeos sobre ", "Complete e termine com “no youtube”"),
                        model("Buscar canais", "buscar canais de ", "Complete e termine com “no youtube”"),
                        model("Pesquisar tutoriais", "pesquisar tutoriais de ", "Complete e termine com “no youtube”"),
                        model("Pesquisar vídeos recentes", "pesquisar vídeos recentes sobre ", "Complete e termine com “no youtube”"),
                        lock("Abrir primeiro resultado", "abre o primeiro resultado", "Acessibilidade ligada; resultados visíveis na tela")
                    )
                ),
                NexaLibrarySubcategory(
                    "Controle",
                    listOf(
                        ok("Aumentar volume do vídeo", "aumenta o volume do youtube", "“Aumenta o volume” sozinho continua sendo da TV"),
                        ok("Diminuir volume do vídeo", "diminui o volume do youtube"),
                        ok("Silenciar vídeo", "silencia o vídeo"),
                        ok("Ativar som do vídeo", "ativa o som do vídeo"),
                        ok("Avançar 10 segundos", "avança o vídeo 10 segundos"),
                        ok("Voltar 10 segundos", "volta o vídeo 10 segundos"),
                        ok("Avançar 30 segundos", "avança o vídeo 30 segundos"),
                        ok("Voltar 30 segundos", "volta o vídeo 30 segundos"),
                        lock("Aumentar velocidade", "aumenta a velocidade do vídeo", "Acessibilidade ligada; menu do vídeo"),
                        lock("Diminuir velocidade", "diminui a velocidade do vídeo", "Acessibilidade ligada; menu do vídeo"),
                        lock("Velocidade normal", "velocidade normal do vídeo", "Acessibilidade ligada; menu do vídeo")
                    )
                ),
                NexaLibrarySubcategory(
                    "Navegação",
                    listOf(
                        ok("Abrir Shorts", "abre os shorts"),
                        ok("Abrir inscrições", "abre as inscrições do youtube"),
                        ok("Abrir histórico", "abre o histórico do youtube"),
                        ok("Abrir biblioteca", "abre a biblioteca do youtube"),
                        ok("Abrir playlists", "abre as playlists do youtube"),
                        ok("Abrir vídeos curtidos", "abre os vídeos curtidos"),
                        ok("Abrir downloads", "abre os downloads do youtube"),
                        ok("Abrir página inicial", "abre a página inicial do youtube"),
                        ok("Abrir meu canal", "abre meu canal no youtube")
                    )
                ),
                NexaLibrarySubcategory(
                    "Música",
                    listOf(
                        model("Tocar música no YouTube", "toca ", "Complete e termine com “no youtube”; sem isso toca arquivo do aparelho"),
                        model("Tocar artista no YouTube", "toca músicas de ", "Complete e termine com “no youtube”"),
                        model("Tocar álbum no YouTube", "toca o álbum ", "Complete e termine com “no youtube”"),
                        model("Tocar playlist no YouTube", "toca a playlist ", "Complete e termine com “no youtube”"),
                        ok("Músicas relaxantes", "toca músicas relaxantes no youtube"),
                        ok("Música para dormir", "toca música para dormir no youtube"),
                        ok("Música para estudar", "toca música para estudar no youtube"),
                        ok("Próxima música no YouTube", "próxima música no youtube"),
                        lock("Repetir música", "repetir música no youtube", "Acessibilidade ligada; playlist tocando"),
                        lock("Reprodução aleatória", "ativa a reprodução aleatória no youtube", "Acessibilidade ligada; playlist tocando")
                    )
                ),
                NexaLibrarySubcategory(
                    "Outros comandos",
                    listOf(
                        lock("Inscrever-se no canal", "inscreve no canal", "Acessibilidade ligada; botão visível no vídeo"),
                        lock("Curtir vídeo", "curte o vídeo", "Acessibilidade ligada; botão visível no vídeo"),
                        lock("Descurtir vídeo", "descurte o vídeo", "Acessibilidade ligada; botão visível no vídeo"),
                        lock("Adicionar aos favoritos", "adiciona o vídeo aos favoritos", "Acessibilidade ligada; Salvar/Favoritos visíveis"),
                        lock("Compartilhar vídeo", "compartilha o vídeo", "Acessibilidade ligada; botão visível no vídeo"),
                        lock("Ativar legendas", "ativa as legendas do vídeo", "Acessibilidade ligada; controles visíveis"),
                        lock("Desativar legendas", "desativa as legendas do vídeo", "Acessibilidade ligada; controles visíveis"),
                        lock("Mostrar descrição", "mostra a descrição do vídeo", "Acessibilidade ligada; descrição visível"),
                        lock("Ativar modo ambiente", "ativa o modo ambiente do vídeo", "Acessibilidade ligada; só em alguns vídeos")
                    )
                ),
                NexaLibrarySubcategory(
                    "Na TV",
                    listOf(
                        ok("YouTube na TV", "abre o YouTube na TV")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "WhatsApp", "💬",
            listOf(
                NexaLibrarySubcategory(
                    "Mensagens e chamadas",
                    listOf(
                        ok("Abrir o WhatsApp", "abre o whatsapp"),
                        model("Enviar mensagem no WhatsApp", "manda mensagem no whatsapp pra ", "Pede confirmação e abre conversa pronta"),
                        soon("Ligar pelo WhatsApp", "“Liga para …” abre o discador do celular")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "Navegador", "🌐",
            listOf(
                NexaLibrarySubcategory(
                    "Busca e páginas",
                    listOf(
                        ok("Abrir o navegador", "abre o navegador"),
                        model("Pesquisar na web", "pesquisa "),
                        model("Abrir site pelo endereço", "abre o site ", "Ex.: abre o site exemplo.com")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "Autonomia (apps mapeados)", "🤖",
            listOf(
                NexaLibrarySubcategory(
                    "Google Agenda",
                    listOf(
                        lock("Criar evento", "cria um evento dentista amanhã às 15 na agenda", "Abre preenchido e toca em Salvar; acessibilidade ligada"),
                        lock("Abrir hoje", "abre hoje na google agenda", "Acessibilidade ligada"),
                        lock("Abrir a semana", "abre a semana na google agenda", "Acessibilidade ligada"),
                        model("Buscar evento", "busca evento ", "Complete e termine com “na agenda”")
                    )
                ),
                NexaLibrarySubcategory(
                    "Relógio",
                    listOf(
                        ok("Criar alarme no Relógio", "cria alarme para as 7 no relógio", "Intent oficial do Relógio do Google"),
                        ok("Criar timer no Relógio", "timer de 10 minutos no relógio", "Intent oficial do Relógio do Google"),
                        lock("Abrir alarmes", "abre os alarmes no relógio", "Acessibilidade ligada para a aba"),
                        lock("Iniciar cronômetro", "inicia o cronômetro", "Acessibilidade ligada"),
                        lock("Pausar cronômetro", "pausa o cronômetro", "Acessibilidade ligada"),
                        lock("Zerar cronômetro", "zera o cronômetro", "Acessibilidade ligada")
                    )
                ),
                NexaLibrarySubcategory(
                    "Google Keep",
                    listOf(
                        lock("Criar nota", "anota no keep comprar leite", "Abre o editor preenchido e volta para salvar"),
                        lock("Criar lista de compras", "cria uma lista de compras no keep com leite e ovos", "Itens depois do “com”, separados por “e”"),
                        model("Buscar nota", "busca nota ", "Complete e termine com “no keep”"),
                        model("Fixar nota", "fixa a nota ", "Complete e termine com “no keep”")
                    )
                ),
                NexaLibrarySubcategory(
                    "YouTube (autonomia)",
                    listOf(
                        lock("Buscar e tocar o primeiro resultado", "busca gusttavo lima no youtube e toca o primeiro resultado", "Acessibilidade ligada; mais comandos na categoria YouTube")
                    )
                ),
                NexaLibrarySubcategory(
                    "Ensinar caminho (gravar toques)",
                    listOf(
                        lock("Gravar caminho", "grava um caminho chamado teste", "Depois toque nos botões do app na ordem certa"),
                        lock("Parar gravação", "para de gravar o caminho"),
                        lock("Executar caminho gravado", "executa o caminho teste"),
                        lock("Listar caminhos gravados", "lista os caminhos gravados"),
                        lock("Editar caminho gravado", "ajuda", "Aba Acessibilidade › Caminhos gravados › Editar passos: trocar nome do botão/texto digitado, inserir espera, digitação ou “se aparecer X, toca; senão, volta”, apagar e reordenar — sem gravar de novo"),
                        lock("Cancelar automação", "cancela a automação", "Para a tarefa em andamento na hora")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "IA (Gemini ou NVIDIA)", "🤖",
            listOf(
                NexaLibrarySubcategory(
                    "Reserva quando não entender",
                    listOf(
                        model(
                            "Perguntar pra IA", "pergunta pra ia ",
                            "Força a IA ativa; precisa da sua chave " +
                                "(Gemini ou NVIDIA) na aba Acessibilidade, " +
                                "seção IA"
                        ),
                        model(
                            "Nexa, pensa", "pensa ",
                            "Mesmo efeito: “Nexa, pensa …” força a IA"
                        ),
                        lock(
                            "Frase não entendida vai pra IA", "pergunta pra ia o que voce sabe fazer",
                            "Automático, só com a chave da IA ativa colada " +
                                "e interruptor ligado; uma IA por vez, sem " +
                                "a outra entrar sozinha. Sem chave, tudo " +
                                "segue pelas regras locais"
                        )
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "Assistente padrão", "🎙️",
            listOf(
                NexaLibrarySubcategory(
                    "Gesto/botão do sistema abre a faixa",
                    listOf(
                        lock(
                            "Virar assistente padrão",
                            "abre o assistente padrão",
                            "Abre a tela do sistema para escolher o Nexa " +
                                "(Apps padrão → App de assistência digital " +
                                "→ Nexa); também há botão na aba " +
                                "Acessibilidade, seção “Assistente padrão " +
                                "do Android”. Quem escolhe é você; sem " +
                                "root o Nexa não se impõe"
                        ),
                        blocked(
                            "Forçar assistente padrão sem escolher",
                            null,
                            "O Android não permite: só você escolhe na tela " +
                                "do sistema. Depois de escolhido, o " +
                                "gesto/botão de assistente abre a faixa já " +
                                "ouvindo, inclusive com a tela bloqueada"
                        ),
                        ok(
                            "Sem ser padrão, tudo continua",
                            "que horas são",
                            "Bolinha flutuante, palavra “Nexa”, segurar " +
                                "volume, widget e tile abrem a mesma faixa " +
                                "mesmo se outro assistente for o padrão"
                        )
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "Controle de tela", "🖐️",
            listOf(
                NexaLibrarySubcategory(
                    "Rolar em qualquer app",
                    listOf(
                        lock("Rolar pra baixo", "rola pra baixo", "Acessibilidade ligada"),
                        lock("Rolar pra cima", "rola pra cima", "Acessibilidade ligada"),
                        lock("Rolar até o fim", "rola até o fim", "Repete até o conteúdo parar de mudar"),
                        lock("Rolar até o topo", "rola até o topo", "Repete até o conteúdo parar de mudar"),
                        lock("Auto rolagem", "auto rolagem", "Rola sozinho até o fim ou “para de rolar”"),
                        lock("Parar auto rolagem", "para de rolar"),
                        lock("Auto rolagem mais rápido", "rola mais rápido", "Com ela ligada, “mais rápido” sozinho também vale"),
                        lock("Auto rolagem mais devagar", "rola mais devagar", "Com ela ligada, “mais devagar” sozinho também vale")
                    )
                ),
                NexaLibrarySubcategory(
                    "Tocar e digitar",
                    listOf(
                        model("Tocar em botão pelo nome", "toca em ", "Ex.: toca em parar; botão visível com nome acessível"),
                        model("Tocar item por número", "toca no item ", "Ex.: toca no item 3; ordem dos itens visíveis na tela"),
                        model("Digitar no campo focado", "digita ", "Ex.: digita bom dia; acrescenta ao campo focado"),
                        lock("Apagar o texto do campo", "apaga o texto"),
                        lock("Selecionar tudo", "seleciona tudo"),
                        lock("Copiar texto selecionado", "copia o texto selecionado"),
                        lock("Colar no campo focado", "cola o texto")
                    )
                ),
                NexaLibrarySubcategory(
                    "Tela e sistema",
                    listOf(
                        lock("Ler a tela (só sob pedido)", "lê a tela", "Fala o texto visível; nunca lê por conta própria"),
                        lock("Travar a rotação", "trava a rotação", "Conceder “alterar configurações” uma vez"),
                        lock("Destravar a rotação", "destrava a rotação"),
                        lock("Girar a tela", "gira a tela"),
                        lock("Bloquear a tela", "bloqueia a tela", "Acessibilidade ligada; Android 9+"),
                        lock("Menu de energia", "abre o menu de energia", "Desligar/reiniciar: o toque final é seu")
                    )
                )
            )
        ),
        NexaLibraryCategory(
            "Apps", "🧩",
            listOf(
                NexaLibrarySubcategory(
                    "Gerenciar",
                    listOf(
                        ok("Quais aplicativos instalados", "quais aplicativos instalados"),
                        model("Desinstalar aplicativo", "desinstala o ")
                    )
                )
                // Subcategoria "Instalados" entra dinamicamente na UI.
            )
        )
    )

    /** Total de comandos do catálogo fixo (sem os apps dinâmicos). */
    val totalCommands: Int
        get() = categories.sumOf { category ->
            category.subcategories.sumOf { it.commands.size }
        }

    /** Busca sem acento/caixa em título, frase e nomes de categoria. */
    fun search(query: String): List<Triple<String, String, NexaLibraryCommand>> {
        val wanted = CommandParser.normalize(query)
        if (wanted.isBlank()) return emptyList()
        val results = mutableListOf<Triple<String, String, NexaLibraryCommand>>()
        for (category in categories) {
            for (subcategory in category.subcategories) {
                for (command in subcategory.commands) {
                    val haystack = CommandParser.normalize(
                        "${category.title} ${subcategory.title} ${command.title} " +
                            "${command.phrase ?: ""} ${command.note ?: ""}"
                    )
                    if (wanted.split(' ').all { it in haystack }) {
                        results.add(Triple(category.title, subcategory.title, command))
                    }
                }
            }
        }
        return results
    }
}

/** Opção tocável do diálogo "Ensinar": rótulo visível + frase executada. */
data class NexaTeachOption(
    val label: String,
    val phrase: String,
    val group: String
)

/**
 * Monta as opções do diálogo "Ensinar" (frase não entendida -> ação).
 * Lógica pura/testável: ações personalizadas e rotinas primeiro (são as
 * do próprio Fernando), depois comandos executáveis da biblioteca.
 * Modelos com lacuna e itens planejados ficam fora; duplicatas pela
 * frase normalizada aparecem uma vez só.
 */
object NexaTeachOptions {

    fun build(
        routineNames: List<String>,
        customActionNames: List<String>
    ): List<NexaTeachOption> {
        val options = mutableListOf<NexaTeachOption>()
        val seen = mutableSetOf<String>()
        fun add(label: String, phrase: String, group: String) {
            val cleanPhrase = phrase.trim()
            if (cleanPhrase.isEmpty()) return
            if (!seen.add(CommandParser.normalize(cleanPhrase))) return
            options.add(NexaTeachOption(label.trim(), cleanPhrase, group))
        }
        for (name in customActionNames) {
            add("⚡ $name", name, "Suas ações")
        }
        for (name in routineNames) {
            add("🔁 Rotina: $name", "rotina $name", "Suas rotinas")
        }
        for (category in NexaCommandLibrary.categories) {
            for (subcategory in category.subcategories) {
                for (command in subcategory.commands) {
                    val phrase = command.phrase ?: continue
                    if (command.template) continue
                    if (command.status == NexaCommandStatus.SOON) continue
                    add(
                        "${command.status.badge} ${command.title} — “$phrase”",
                        phrase,
                        "${category.title} · ${subcategory.title}"
                    )
                }
            }
        }
        return options
    }

    /** Filtro da busca do diálogo: sem acento/caixa, todas as palavras. */
    fun filter(options: List<NexaTeachOption>, query: String): List<NexaTeachOption> {
        val wanted = CommandParser.normalize(query)
        if (wanted.isBlank()) return options
        val words = wanted.split(' ')
        return options.filter { option ->
            val haystack = CommandParser.normalize(
                "${option.group} ${option.label} ${option.phrase}"
            )
            words.all { it in haystack }
        }
    }
}
