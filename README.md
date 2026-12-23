# Nexa

Assistente pessoal Android do Fernando, em português, **sem IA na v1**:
você fala (ou digita) e o Nexa executa comandos por regras locais —
controlar a TV Philips/Android TV pela rede Wi-Fi, abrir apps, ligar
para contatos, marcar alarme/timer, pesquisar e dizer hora/data.
Responde na tela e em voz (TTS em pt-BR).

## Padrao dos aplicativos (v1.1.0, 2026-12-23)

Base comum dos aplicativos do Fernando, sem tirar nada que o Nexa ja
tinha: atualizar por dentro do proprio aplicativo (release do GitHub
publicada pelo `gerar-apk.yml`), Personalizacao com fonte Bricolage
Grotesque embutida e temas preto/branco (o visual atual continua como
opcao e padrao), backup exportar/importar num arquivo JSON (chave de
IA e pareamento da TV nao vao no arquivo), Configuracoes na ordem-base
Atualizacoes, Personalizacao, blocos existentes, Backup e Sobre no
fim, icones vetoriais desenhados sem emoji na interface, codigo do
padrao dividido em partes (`NexaAparencia`, `NexaAtualizacao`,
`NexaBackup`, `NexaPadraoUi`) e versao/o que mudou no Sobre.
Assinatura fixa a partir desta versao: quem tinha a anterior precisa
desinstalar uma vez para instalar esta por cima.

## Estado (v9 — palavra de ativação, automações e perguntas)

- ✅ **Palavra de ativação “Nexa”** (aba ♿ Acessibilidade, desligada
  por padrão): detector **local e offline** (sherpa-onnx, modelo
  zipformer int8 dentro do APK) — falar “Nexa”/“ei Nexa”/“ok Nexa”
  sem tocar no celular abre a faixa já ouvindo o comando (o detector
  só pega a palavra; em “Nexa, liga a TV” fale a palavra e em seguida
  o comando). É o **único** caminho de ativação por palavra (sem loop
  do reconhecedor do Android, sem segundo interruptor; o reconhecedor
  pt-BR só ouve o comando depois que a faixa abre). A faixa abre
  sozinha já ouvindo por camadas privilegiadas — acessibilidade
  ligada, “aparecer sobre outros apps”, tela cheia — com lista de
  concessões de uma vez (✅/⚪) na aba Acessibilidade; notificação
  tocável é só último recurso silencioso, nunca o esperado. Serviço
  em primeiro plano com notificação discreta, sensibilidade ajustável
  (baixa/normal/alta), opção de pausar com a tela apagada, volta após
  reiniciar se estava ligada e não acorda com a própria voz.
  **Avisos honestos:** o modelo é de fonemas em
  inglês, então pode falhar com sotaque/pronúncia ou acordar sem
  querer; microfone + CPU contínuos ainda gastam bateria (bem menos
  que o antigo reconhecedor do Android em loop, e sem mandar áudio
  para a nuvem nesta etapa); e o APK ficou bem maior por causa da
  biblioteca nativa + modelo (só arm64-v8a/armeabi-v7a; os binários
  não ficam no repositório — o workflow baixa com cache e injeta no
  build). Nós não gravamos áudio.
- ✅ **Automações quando/se/faça** (aba 🔁 Rotinas): gatilhos de fone,
  Wi-Fi, Bluetooth, abrir app, **bateria baixa/cheia, carregador
  conectado/desconectado e tela ligada/desligada**, com condição em
  texto simples (“dia de semana e entre 8 e 18”, “bateria acima de
  50”, “wifi Casa”) executando rotina ou ação personalizada.
  **Variáveis** nos passos: `{hora}`, `{data}`, `{bateria}`,
  `{resposta}` (passo HTTP anterior), `{wifi}` e outras.
- ✅ **Perguntas gerais sem chave**: clima (Open-Meteo, localização já
  permitida), calculadora e conversão de unidades por regra local,
  cotação (Frankfurter), notícias (Google News RSS) e tradução
  (MyMemory) — fontes gratuitas sem chave; sem internet, ele avisa.
  Parser mais tolerante a frase livre (“aumenta um pouco o som da
  televisão”), sem IA/chave.
- ✅ **Casa inteligente local**: modelos prontos de lâmpada/tomada
  HTTP, Tasmota, Shelly e WLED que viram ação personalizada editável,
  mais descoberta de aparelhos na rede local (mDNS). HTTP puro local
  liberado no manifesto (`usesCleartextTraffic`) porque esses
  aparelhos falam assim; internet continua HTTPS.
- ✅ **Sugestões proativas**: comando repetido em horário parecido em
  dias diferentes vira sugestão de rotina na aba Rotinas — só
  sugestão, nunca executa sozinho; interruptor para desligar.
- ✅ **Ações personalizadas montáveis no APK** (menu lateral ☰ ›
  ⚡ Ações; home continua limpa): criar/editar/excluir ação com nome =
  frase de voz que dispara e passos um por linha no formato
  `bloco: valor` — `abrir app`, `abrir site/link`, `chamar endereço`
  (HTTP GET, fala a resposta curta), `post <url> | <corpo>`, `esperar`,
  `falar`, `vibrar`, `lanterna ligar/desligar`, `volume mídia`,
  `brilho`, `comando` (qualquer frase do Nexa), `rotina`, `voltar`,
  `início`, `recentes`, `notificações` (acessibilidade). Execução em
  sequência com progresso; passo que falhar é reportado e não cancela
  os seguintes. Dispara por voz pelo nome, por toque, como passo de
  rotina e como destino do aprendizado ("quando eu disser X, faça
  <ação>"). Persistência local, exportar/importar JSON de copiar e
  colar, dois exemplos prontos editáveis ("hora de focar" e
  "preparar o celular"). Só blocos simples e seguros: sem código
  arbitrário, só http/https.
- ✅ **Música dos arquivos do aparelho**: "toca música", "toca
  <nome/artista>" e "minhas músicas" reproduzem os arquivos de áudio
  do aparelho (MediaStore) no player interno do Nexa, com fila e
  busca por título/artista. "Pausa a música", "próxima música",
  "música anterior" e avançar/retroceder controlam esse player (e,
  se nada estiver tocando nele, as teclas de mídia do sistema).
  Permissão de músicas e áudios é pedida só nesse comando.
- ✅ **Memória contextual com privacidade** (aba 🧠 Memória): tudo
  local, nada sai do aparelho. "Lembra que…", "o que você lembra de
  mim?", "o que conversamos ontem?", "continue de onde paramos",
  "esqueça <isso>", categorias (pessoal, dispositivos, preferências,
  tarefas/projetos, conversa), ver/apagar um item/apagar tudo e
  interruptor para desligar. Referências simples funcionam: "aumenta
  mais" repete o último ajuste, "liga ela de novo" usa o último
  assunto. Só fatos explícitos são aprendidos sozinhos (TV pareada,
  rotina criada).
- ✅ **Aprendizado de comandos**: na lista de frases não entendidas,
  botão **Ensinar** associa a frase a uma ação da biblioteca ou a uma
  rotina; por voz, "quando eu disser X, faça Y". Depois, falar a
  frase executa. Aprendizados ficam na aba Memória e dá para apagar.
- ✅ **Controle da voz**: "fale mais devagar/rápido" (velocidade
  guardada), "repita o que disse", "responda por texto/por voz" e
  "mude sua voz" (alterna as vozes pt-BR instaladas, se houver mais
  de uma).
- ✅ **Gatilhos de automação** (aba Rotinas): executar rotina ao
  conectar o fone, entrar num Wi-Fi nomeado, conectar um Bluetooth
  nomeado ou abrir um aplicativo. Desligados por padrão, precisam da
  acessibilidade ligada; Wi-Fi/Bluetooth em segundo plano variam por
  aparelho e podem atrasar.
- ✅ **Aplicativos**: "abre o site <endereço>", "manda mensagem no
  WhatsApp pra <nome> dizendo <texto>" (pede confirmação falada e
  abre a conversa com o texto pronto — o envio final é toque seu,
  nunca automático) e "fecha o aplicativo" (sai para a tela inicial;
  o Android não deixa fechar outro app de vez).

- ✅ **Home limpa**: só o botão grande **FALAR**, barra de digitar
  comando estilo chat (campo + microfone + enviar) e atalhos de comando
  tocáveis acima da barra de navegação inferior. O resto saiu da home:
  **TV**, **Acessibilidade** (estado, botões de ligar e diagnóstico
  recolhível) e **Histórico** (histórico, frases não entendidas e
  exemplos) são abas próprias na barra inferior. Engrenagem no topo
  abre a aba Acessibilidade; sino lê as notificações.
- ✅ **Automação e rotinas** (aba 🔁 Rotinas): modos embutidos
  editáveis — **modo cinema** (liga a TV, Netflix, volume 20, brilho 20,
  não perturbe), **modo trabalho** (vibração, brilho 70, WhatsApp),
  **modo dormir** (desliga TV e lanterna, silencioso, não perturbe,
  alarme para as 7) e **desligar equipamentos** (TV, lanterna, música).
  Passos executam em sequência com progresso na tela e só o resumo
  falado; passo que falhar não cancela os outros. Editor para criar
  rotina própria (passos digitados ou escolhidos da biblioteca) —
  falar o nome executa. **Agendamento** por horário e dias da semana
  na aba ou por voz ("todo dia às 23h modo dormir",
  "de segunda a sexta às 7 e meia modo trabalho"): roda mesmo com o
  app fechado (faixa inferior executa) e reagenda após reiniciar.
  Horário exato no Android 12+ pede a permissão "alarmes e lembretes"
  (botão na aba); sem ela, roda numa janela de até 10 minutos.
- ✅ **YouTube no celular**: abrir, buscar (música, canais, tutoriais,
  recentes), navegar (Shorts, inscrições, histórico, biblioteca,
  playlists, curtidos, downloads, meu canal) por deep link; reproduzir/
  pausar/próximo/anterior/avançar/voltar/reiniciar e volume por teclas
  de mídia; tela cheia, legendas, curtir/descurtir, inscrever-se,
  salvar nos favoritos, compartilhar, descrição, velocidade, repetir/
  aleatório e modo ambiente tocando no botão visível via
  acessibilidade — se o botão não estiver na tela, ele diz, não finge.
  "Pausa"/"aumenta o volume" sozinhos continuam sendo da TV.
- ✅ **Biblioteca de comandos** no menu lateral esquerdo (☰): Android
  (todas as subcategorias do catálogo), TV, YouTube, WhatsApp,
  Navegador e Apps (com os aplicativos instalados, dinâmicos). Cada
  comando mostra frase de exemplo e selo ✅/🔐/⏳/⛔; tocar executa
  (modelo com lacuna preenche a barra de digitar). Busca no topo.
- ✅ **Faixa inferior**: botão flutuante de acessibilidade, segurar
  volume, widget e tile abrem só uma faixa fina na parte inferior da
  tela, por cima do aplicativo atual — ouve, mostra o que entendeu e a
  resposta, executa e some sozinha, voltando ao aplicativo anterior.
  O app inteiro só abre pelo ícone na gaveta (configurações, TV,
  histórico e biblioteca). X e toque fora fecham a faixa; em erro,
  tocar no microfone tenta de novo.
- ✅ Widget na tela inicial e tile nas Configurações rápidas: tocar
  abre a faixa **já ouvindo**.
- ✅ Controle de TV Android TV/Google TV (protocolo Android TV Remote
  v2, o mesmo do Teclado Barra Pro): descoberta na rede, pareamento com
  código de 6 caracteres, reconexão automática ao abrir o app e
  comando enfileirado se você falar com a TV desconectada.
- ✅ Comandos do celular: lanterna, volume do celular/mídia/toque,
  brilho, bateria/carregamento, modo vibração/silencioso/não perturbe,
  telas de Wi-Fi/Bluetooth/modo avião/permissões/segurança, aplicativos
  instalados, desinstalar pelo nome, SMS preenchido, pesquisar contato,
  mídia do celular, arquivos, armazenamento, mapas/rota, localização,
  informações do aparelho e sensores.
- ✅ **Acessibilidade opcional** (ligada uma vez na tela do Android):
  segurar volume + ou − por ~600 ms, com a tela ligada e em qualquer
  aplicativo, abre a faixa inferior já ouvindo (toque curto continua ajustando
  o volume). Comandos novos: "volta", "tela inicial", "aplicativos
  recentes", "abre as notificações", "configurações rápidas", "captura
  a tela", "bloqueia a tela", "divide a tela". O Nexa **não lê o
  conteúdo da tela**.
- ✅ **Acesso a notificações opcional** (ligado uma vez na tela do
  Android): "lê as notificações" (5 mais recentes, em voz), "limpa as
  notificações", "abre a última notificação". Nada é gravado em disco.
- 📋 Catálogo completo da lista de comandos Android, com o que funciona,
  o que precisa de permissão especial/acessibilidade e o que o Android
  não permite: [`comandos-android.md`](comandos-android.md).
- ⏳ Segurar volume só acorda com a tela ligada: com a tela apagada o
  Android não entrega a tecla de volume a aplicativo comum (para tela
  apagada, a palavra de ativação local acima é o caminho, se ligada).
  Sem IA: o que ele não entende cai na lista de não entendidas.

Arquivos na raiz do repositório:

| Arquivo | O que é |
| --- | --- |
| `MainActivity.kt` | Tela completa + motor compartilhado: voz, executor de comandos, TV |
| `NexaStripActivity.kt` | Faixa inferior que flutua sobre o app atual ao acordar externo |
| `CommandParser.kt` | Interpreta a frase em pt-BR e vira um comando |
| `NexaCommandLibrary.kt` | Catálogo da biblioteca de comandos (menu lateral) |
| `NexaRoutines.kt` | Rotinas/modos, agendamento (AlarmManager) e receptor de boot |
| `NexaCustomActions.kt` | Ações personalizadas com blocos: parse, persistência, JSON, HTTP |
| `NexaMusic.kt` / `NexaMemory.kt` | Player dos arquivos do aparelho / memória, aprendizado e gatilhos |
| `TvProtocol.kt` / `TvClient.kt` | Protocolo e cliente da TV (reaproveitados do Teclado Barra Pro) |
| `NexaWidget.kt` | Widget + tile de Configurações rápidas |
| `NexaAccessibilityService.kt` | Acessibilidade opcional: segurar volume + ações globais |
| `NexaNotificationService.kt` | Ouvinte de notificações opcional: ler/limpar/abrir |
| `NexaWakeWord.kt` | Palavra de ativação local/offline (sherpa-onnx): serviço, sensibilidade, diagnóstico |
| `tests/CommandParserTest.kt` | Testes unitários do parser |
| `comandos-android.md` | Catálogo de comandos Android (✅/🔐/⛔) |
| `.github/workflows/gerar-apk.yml` | Monta o projeto Gradle, roda os testes e gera o APK |

## Como compilar e instalar

O APK é gerado pelo **GitHub Actions** — não precisa de Android Studio:

1. Faça push para `main` (ou rode o workflow manualmente em
   **Actions → Gerar APK Nexa → Run workflow**).
2. Quando terminar, abra a execução em **Actions** e baixe o artefato
   **`nexa-release`** (contém `app-release.apk`, assinado com a chave
   debug — é para uso pessoal, não para a Play Store).
3. Passe o APK para o celular e instale (o Android vai pedir para
   permitir instalar de fontes desconhecidas, como nos outros apps).
4. Abra o Nexa, permita o microfone quando ele pedir, e fale.
   Opcional: adicione o **widget** na tela inicial e/ou o **tile
   "Nexa"** nas Configurações rápidas (editar tiles → arrastar o Nexa).

### Se o workflow não subir pela integração

A integração que faz push pode não ter permissão para criar arquivos em
`.github/workflows/` (o GitHub exige o escopo `workflow` no token).
Nesse caso, crie o arquivo uma vez na mão — depois disso os pushes
normais funcionam. O arquivo mantém **sempre o mesmo nome** no
repositório: quando ele mudar, cole o conteúdo completo por cima do
existente, sem apagar nem renomear.

1. No GitHub, abra o repositório do Nexa e clique em **Add file →
   Create new file**.
2. No nome do arquivo, digite exatamente:
   `.github/workflows/gerar-apk.yml`
   (ao digitar as barras, o GitHub cria as pastas sozinho).
3. Cole o conteúdo completo do `gerar-apk.yml` (o mesmo arquivo que
   acompanha este projeto) e clique em **Commit changes**.
4. Vá em **Actions** e confira a execução "Gerar APK Nexa"; baixe o
   artefato `nexa-release` como acima.

## Comandos suportados (exemplos)

**TV** (precisa parear antes — veja abaixo):

- "liga a TV" / "desliga a TV"
- "aumenta o volume" / "diminui o volume" / "volume 20" / "silencia a TV"
- "canal para cima" / "canal para baixo"
- "abre a Netflix na TV" / "abre o YouTube na TV" / "abre o Prime na TV"
- "tela inicial da TV" / "volta na TV" / "pausa na TV" / "continua na TV"

**Celular** (catálogo completo em [`comandos-android.md`](comandos-android.md)):

- "abre o WhatsApp" — qualquer app pelo nome (também câmera, galeria,
  contatos, telefone, mensagens, navegador, Play Store, configurações)
- "liga para Maria" / "manda sms pra Maria dizendo chego já" /
  "pesquisa contato Maria"
- "liga/desliga a lanterna", "aumenta o volume do celular",
  "aumenta o brilho", "quanto tem de bateria", "modo vibração",
  "não perturbe", "abre o Wi-Fi" (abre a tela: alternar direto é
  bloqueado pelo Android)
- "quais aplicativos instalados", "desinstala o aplicativo X"
- "toca música" / "pausa a música" / "próxima música"
- "alarme para as 7 e meia" / "timer de 10 minutos"
- "pesquisa receita de bolo", "procura no YouTube música ao vivo"
- "abre os mapas", "rota para o centro", "onde estou"
- "quanto espaço livre", "informações do aparelho", "quais sensores"
- "que horas são" / "que dia é hoje" / "ajuda"

> "Aumenta o volume" e "pausa" sozinhos continuam sendo da TV. Para o
> celular, diga "volume do celular" e "pausa a música". "Volta" e
> "tela inicial" sozinhos são do celular; na TV, diga "volta na TV".

**Com acessibilidade / notificações ligadas** (veja abaixo):

- Segurar volume + ou − (~600 ms, tela ligada) — abre a faixa ouvindo
- "volta", "tela inicial", "aplicativos recentes"
- "abre as notificações", "configurações rápidas"
- "captura a tela" / "tira print", "bloqueia a tela", "divide a tela"
- "lê as notificações", "limpa as notificações",
  "abre a última notificação"

## Como ligar acessibilidade e notificações

Na tela do Nexa, seção **Acessibilidade e notificações**, dá para ver o
estado de cada serviço e abrir as telas certas do Android:

1. **Ligar acessibilidade** → na lista de serviços instalados, toque em
   **Nexa** e ligue (o Android pede uma confirmação). Libera segurar
   volume para acordar o Nexa e os comandos de voltar/home/recentes/
   painel/captura/bloquear/dividir tela e os botões do YouTube
   (curtir, legendas, tela cheia...). Para achar esses botões ele lê
   os rótulos da tela atual só no momento do comando
   (`canRetrieveWindowContent=true`) e não guarda nada.
2. **Acesso a notificações** → ligue o **Nexa** na lista. Libera ler,
   limpar e abrir notificações por voz. O conteúdo é falado na hora e
   **nada fica gravado** no aparelho.

Limitações honestas: segurar volume só funciona com a **tela ligada**
(com a tela apagada o Android não entrega a tecla a aplicativo comum);
captura e bloqueio de tela exigem Android 9+; dividir tela depende de o
aparelho/aplicativo aceitar. Se um comando precisar de um serviço
desligado, o Nexa fala o motivo e abre a tela para ligar.

**Botão flutuante:** se o atalho de acessibilidade do Nexa estiver
ligado nas configurações do Android, o botão flutuante (microfone) que
aparece na tela também abre a faixa inferior já ouvindo ao tocar — mesmo caminho
do segurar volume. Uma bolha flutuante própria (overlay "exibir sobre
outros apps") ficou como opção futura: o botão do sistema já cumpre o
papel sem mais uma permissão especial.

**Se segurar volume não acordar:** ao detectar o gesto o Nexa vibra
**duas vezes** na hora, antes de abrir qualquer tela. Se vibrar e não
abrir, o aparelho está barrando a abertura em segundo plano — nesse caso
ele tenta uma telinha trampolim transparente e, se ainda assim não vier
para a frente, posta uma notificação "Toque para falar com o Nexa"
(precisa da permissão de notificações liberada). Se nem vibrar, a tecla
não está chegando ao serviço. A seção **Acessibilidade e notificações**
mostra o diagnóstico: serviço conectado, última tecla de volume vista,
último segurar detectado e o resultado da última tentativa de abertura —
é esse texto que vale reportar se algo falhar.

O que ele não entender entra na lista **Frases não entendidas** da tela
— é o material para ensinar comandos novos nas próximas versões.

## Como parear a TV

1. Celular e TV na **mesma rede Wi-Fi**, TV ligada.
2. No Nexa, na seção **TV Philips / Android TV**, toque em
   **Buscar TVs na rede** e toque na sua TV na lista
   (ou digite o IP da TV e toque em **Parear**).
3. A TV mostra um **código de 6 caracteres** — digite no Nexa e toque
   em **Confirmar código**.
4. Pronto: o Nexa guarda o pareamento, conecta sozinho ao abrir e os
   comandos de TV passam a funcionar. **Esquecer TV** desfaz o
   pareamento local (dá para parear de novo quando quiser).

Observações: ligar a TV por voz só funciona se ela estiver em espera
com a rede ativa (se estiver desligada da tomada ou em espera profunda
sem rede, nenhum app acorda). O volume exato ("volume 20") depende de
a TV ter informado o volume atual na sessão; se ainda não souber, o
Nexa avisa e sugere aumentar/diminuir.

## Permissões e por quê

| Permissão | Para quê |
| --- | --- |
| Microfone (`RECORD_AUDIO`) | Ouvir os comandos de voz (pedida ao tocar em Falar) |
| Contatos (`READ_CONTACTS`) | Achar o número no "liga para \<nome\>" (pedida só nesse comando) |
| Internet / estado da rede e do Wi-Fi / multicast | Descobrir, parear e controlar a TV na rede local |
| Acessibilidade (opcional, ligada na tela do sistema) | Segurar volume/botão flutuante abre a faixa; voltar/home/recentes/painel/captura/bloquear/dividir tela. Não lê a tela |
| Acesso a notificações (opcional, ligado na tela do sistema) | Ler/limpar/abrir notificações por voz, sem gravar nada |
| Alarmes exatos (`SCHEDULE_EXACT_ALARM`) + boot (`RECEIVE_BOOT_COMPLETED`) | Rotina agendada no horário certo e reagendada ao reiniciar o celular |

Nada sai do aparelho além do reconhecimento de voz do próprio Android
(que pode usar a nuvem do Google, conforme o aparelho), das buscas que
você pedir e — só se você colar sua chave e ligar — da frase que as
regras não entenderem, enviada à IA ativa que você escolher
(Gemini ou NVIDIA; ver abaixo). Sem conta do
Nexa, sem servidor do Nexa, sem telemetria.

## IA como reserva (Gemini ou NVIDIA, chave sua)

A base continua regra local, rápida e offline. A IA é opcional,
desligada até você colar sua chave, e só entra quando o Nexa não
entende a frase — ou quando você força com “pergunta pra IA …” /
“Nexa, pensa …”. **Uma IA funciona por vez**: na seção IA você
escolhe a ativa (Gemini ou NVIDIA) e só ela responde; se ela
falhar ou bater o limite, a outra **não** entra sozinha — você
troca no seletor quando quiser. Se a IA reconhecer um comando, ele
executa pelo caminho normal; se for pergunta, ela responde curto
em voz.

Como criar a chave de graça:

- **Gemini:** abra **aistudio.google.com/apikey**, entre com sua
  conta Google, toque em **Create API key** e copie.
- **NVIDIA:** abra **build.nvidia.com**, crie a conta gratuita,
  abra um modelo com endpoint gratuito e gere a chave em
  **Generate API Key**, depois copie.

No Nexa: aba **Acessibilidade** → seção **IA** → toque em
**Gemini** ou **NVIDIA** (a ativa fica marcada ●) → cole a chave
dela → **Salvar chave** → **Testar chave**. Salvar a chave de um
provedor já deixa ele como ativo; para trocar depois, é só tocar
no outro nome no seletor.

As chaves ficam só neste aparelho, criptografadas
(AndroidKeyStore), mostradas mascaradas, com botão para apagar a
da ativa e contador de chamadas do dia da ativa. Nunca vão
embutidas no APK. Modelos: `gemini-3.5-flash-lite` (plano
gratuito do AI Studio) e `nvidia/nemotron-3.5-lightning-30b-a3b`
(endpoint gratuito da NVIDIA). Aviso honesto: nos planos
gratuitos Google e NVIDIA podem usar o conteúdo enviado para
melhorar os produtos deles; por isso só a frase não entendida (ou
a pergunta explícita) sai do aparelho, com contexto mínimo, e
frase com cara de senha/token/cartão/CPF nem é enviada. Se bater
o limite gratuito (erro 429), o Nexa avisa e as regras locais
continuam funcionando.


## Autonomia nos seus apps (mapeamento, sem IA)

Com a acessibilidade ligada, o Nexa executa tarefas **dentro** do
Google Agenda, do Relógio, do Google Keep e do YouTube, tocando nos
botões pelo nome (nunca por posição fixa na tela) e usando os
caminhos oficiais do Android quando existem. Nada disso depende do
IA: ela continua sendo só reserva para frase não entendida (e,
se um caminho mapeado falhar com a chave ligada, ele pede uma
sugestão uma única vez).

Exemplos:

- "cria um evento dentista amanhã às 15 na agenda" — abre o evento
  preenchido e toca em Salvar.
- "abre hoje na google agenda" / "abre a semana na google agenda" /
  "busca evento dentista na agenda".
- "cria alarme para as 7 no relógio" / "timer de 10 minutos no
  relógio" / "abre os alarmes no relógio".
- "inicia o cronômetro" / "pausa o cronômetro" / "zera o cronômetro".
- "anota no keep comprar leite" / "cria uma lista de compras no keep
  com leite e ovos" / "busca nota compras no keep" / "fixa a nota
  compras no keep".
- "busca Gusttavo Lima no YouTube e toca o primeiro resultado"
  (curtir, inscrever-se, tela cheia etc. já estavam na categoria
  YouTube da biblioteca).

Ensinar caminho novo: diga "grava um caminho chamado teste", vá ao
aplicativo e toque nos botões na ordem certa, depois diga "para de
gravar o caminho" (ou toque em Parar gravação na notificação). O
Nexa guarda só os rótulos dos botões tocados — não guarda texto
digitado nem conteúdo da tela — e depois executa sozinho com
"executa o caminho teste". "Lista os caminhos gravados" mostra os
que existem; "apaga o caminho teste" remove. E dá para **editar o
caminho sem gravar de novo**: aba **Acessibilidade → Caminhos
gravados → Editar passos** lista cada passo e permite trocar o nome
do botão ou o texto digitado (✏️), apagar (🗑), reordenar (↑ ↓) e
acrescentar **espera**, **digitação**, **voltar** e a condição
**"se aparecer X, toca; senão, volta"**.

Durante uma automação, o progresso aparece na tela e numa
notificação com botão **Cancelar**; por voz, "cancela a automação"
para na hora. Se um botão não for encontrado (o app mudou o visual
ou o elemento não tem nome acessível), a tarefa para e o Nexa fala
exatamente o que não achou, em vez de fingir que fez. Sem
acessibilidade ligada, ele abre o aplicativo já preenchido e diz o
toque que falta para você terminar.

## Assistente padrão do Android

O Nexa pode ser o **app de assistência digital padrão** do aparelho.
Escolhido como padrão, o gesto/botão de assistente do sistema
(deslizar do canto, segurar o botão inicial ou o de energia —
depende do fabricante), inclusive com a tela bloqueada, abre a
**mesma faixa inferior já ouvindo** da bolinha flutuante, da palavra
"Nexa" e do segurar-volume. O intent de assistência do Android
(`ACTION_ASSIST`) também cai na faixa.

Como ativar (quem escolhe é você — sem root nenhum app se impõe
como padrão):

1. No Nexa: aba **Acessibilidade** → seção **Assistente padrão do
   Android** → **Escolher o Nexa como assistente** (abre a tela
   certa do sistema), ou diga **"abre o assistente padrão"**.
2. Confirme o Nexa — caminho manual equivalente: **Configurações →
   Apps → Apps padrão → App de assistência digital → Nexa**.
3. Volte ao Nexa: a seção mostra **Assistente padrão: ✅ Sim**
   (se for outro, mostra qual é o atual).

Limites honestos: o gesto/botão exato quem define é o fabricante, e
alguns aparelhos reservam o botão de energia para o assistente de
fábrica mesmo com outro padrão escolhido. O Nexa não tem
reconhecimento de voz próprio: o serviço de reconhecimento exigido
para ser assistente delega ao reconhecedor do sistema já instalado
(ex.: o do Google), que pode usar a nuvem conforme o aparelho — o
mesmo de sempre. E se o Nexa **não** for o padrão, nada quebra:
bolinha, palavra-chave, segurar volume, widget e tile continuam
abrindo a mesma faixa.

## Controle de tela e sistema (qualquer app, sem IA)

Com a acessibilidade ligada, o Nexa controla a tela do aplicativo
aberto por voz, sem depender de IA:

- **Rolar**: "rola pra baixo/cima", "rola até o fim/topo". Cada
  rolada é um arrastar grande (70% da tela) dentro da área rolável
  principal — no feed do YouTube avança vários vídeos, não um item
  só; se o conteúdo não mudar, ele arrasta maior ainda e só então
  tenta a rolagem de acessibilidade do aplicativo.
- **Auto rolagem**: "auto rolagem" ou "rola sozinho" rola em
  intervalos (pausa para o conteúdo carregar) até chegar ao fim
  (ele avisa e para) ou você dizer
  "para de rolar". "Rola mais rápido/devagar" ajusta a velocidade;
  com ela ligada, "mais rápido", "mais devagar" e "para" sozinhos
  também valem. Há botão de parar na notificação.
- **Tocar**: "toca em parar" acha o botão pelo nome visível;
  "toca no item 3" / "escolhe o terceiro item" toca no item pela
  ordem dos itens visíveis e tocáveis da tela.
- **Digitar**: "digita bom dia" escreve no campo focado (acrescenta
  ao que já estiver lá); "apaga o texto", "seleciona tudo", "copia o
  texto selecionado" e "cola o texto" agem no mesmo campo.
- **Ler a tela**: só quando você pede ("lê a tela") — ele fala o
  texto visível, sem guardar nada, e nunca lê por conta própria.
- **Rotação**: "trava a rotação", "destrava a rotação" e "gira a
  tela" (precisa da concessão "alterar configurações do sistema",
  a mesma do brilho; ele abre a tela se faltar).
- **Conectividade e economia**: "liga o wi-fi/bluetooth/modo
  avião/dados móveis" e "ativa a economia de bateria" abrem a tela
  do sistema — o Android não deixa aplicativo comum alternar isso
  direto, e ele fala isso. "Bloqueia a tela" já funcionava.
- **Desligar/reiniciar**: "desliga o celular" / "reinicia o celular"
  pedem confirmação ("sim") e abrem o menu de energia; direto, só
  sistema/root. "Abre o menu de energia" abre sem confirmar.

Limites honestos: botão sem nome acessível ou fora da vista não é
achado (ele avisa, não finge); item por número segue a ordem visual
dos tocáveis, que pode não bater com a sua contagem em telas muito
cheias; auto rolagem em tela de conteúdo infinito (feed) só para
quando você mandar; e alguns aplicativos bloqueiam a acessibilidade.

## Criar sem depender: blocos de tela, lógica e editor visual

Nas **⚡ Ações** (menu lateral ☰), além dos blocos de sempre, agora
dá para montar automação nova sozinho — sem IA, sem cota e sem
pedir código. Os blocos de tela funcionam em **qualquer aplicativo**
com a acessibilidade ligada, procurando o elemento pelo nome:

- `tocar: Salvar` — toca no botão com esse nome (rola procurando).
- `digitar: texto` / `digitar em busca: texto` — digita no campo
  focado/primeiro campo, ou no campo com esse nome (substitui o
  conteúdo).
- `rolar até achar: Nome`, `rolar: baixo` / `rolar: cima`.
- `esperar aparecer: Nome | 15` — espera até 15s o nome aparecer.
- `ler tela: variavel` / `ler valor: Total -> total` — lê da tela
  para uma variável da ação; depois use `{total}` nos outros blocos.
- `guardar: nome = valor` e `conta: total = {preco} * 2`
  (`+ - * / %` e parênteses; o número é extraído do texto lido,
  ex.: "R$ 1.234,56").
- `se: <condição>` … `senão` … `fim se` — condição pode ser
  `tela tem X`, `tela não tem X`, `bateria acima de 50`,
  `bateria carregando`, `hora entre 8 e 18`, `hora depois das 18`,
  `wifi Casa`, `sem wifi`, `{total} > 50`, `nome contém texto`,
  `nome vazio`.
- `repetir: 3` … `fim repetir` e `repetir até aparecer: Nome` …
  `fim repetir` (com teto de voltas e de passos, nunca laço
  infinito). Se/repetir aninham livremente.

Exemplo montado (ler um total e avisar):

```
abrir app: Google Keep
esperar aparecer: Pesquisar | 10
tocar: Pesquisar
digitar em busca: compras
esperar: 2
ler valor: Total -> total
se: {total} > 50
falar: Passou de 50: {total}
senão
falar: Está em {total}
fim se
```

O **editor visual de blocos** (mesma tela das ⚡ Ações) monta isso
tocando: **＋ Bloco** → escolher → preencher o campo; cada bloco
pode subir/descer (↑ ↓), ser editado (✏️) e apagado (🗑). Ele
escreve as mesmas linhas do editor de texto, que continua como
alternativa — os dois montam a mesma ação.

Limites honestos: elemento sem nome acessível não é achado (a ação
fala o que faltou e continua os outros passos); `ler valor` lê o
texto do elemento com aquele nome, então o número precisa estar
nele (ex.: "Total: R$ 50"); variável só vive durante a ação; e
condição de tela/repetir-até-aparecer precisam da acessibilidade
ligada.

## Fases futuras

- Mais teclas da TV (direcional, OK, menu) por voz.
- **Acessibilidade avançada**: executar fluxos ("manda mensagem
  para…"), fechar aplicativo, atender/recusar chamada. (Tocar em
  botões de outros apps e ler a tela sob pedido já entraram no
  controle de tela.)
- **Palavra de ativação** ("ei, Nexa") com escuta de baixo consumo
  de verdade (DSP dedicado) — hoje é o detector local sherpa-onnx.
- Integração com o Teclado Barra Pro, o app de anotações e o Nexus
  Music.
