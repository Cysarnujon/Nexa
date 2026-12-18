# Nexa

Assistente pessoal Android do Fernando, em português, **sem IA na v1**:
você fala (ou digita) e o Nexa executa comandos por regras locais —
controlar a TV Philips/Android TV pela rede Wi-Fi, abrir apps, ligar
para contatos, marcar alarme/timer, pesquisar e dizer hora/data.
Responde na tela e em voz (TTS em pt-BR).

## Estado (v1)

- ✅ Tela única com botão grande de microfone (reconhecimento de voz
  pt-BR do Android), campo para digitar comando, histórico dos últimos
  20 comandos e lista persistida de **frases não entendidas** (para
  ensinar o Nexa depois; dá para limpar na tela).
- ✅ Widget na tela inicial e tile nas Configurações rápidas: tocar
  abre o Nexa **já ouvindo**.
- ✅ Controle de TV Android TV/Google TV (protocolo Android TV Remote
  v2, o mesmo do Teclado Barra Pro): descoberta na rede, pareamento com
  código de 6 caracteres, reconexão automática ao abrir o app e
  comando enfileirado se você falar com a TV desconectada.
- ⏳ Sem palavra de ativação ("ei, Nexa") por enquanto — é toque para
  falar. Sem IA: o que ele não entende cai na lista de não entendidas.

Arquivos na raiz do repositório:

| Arquivo | O que é |
| --- | --- |
| `MainActivity.kt` | Tela, voz (ouvir/falar), executor de comandos, seção da TV |
| `CommandParser.kt` | Interpreta a frase em pt-BR e vira um comando |
| `TvProtocol.kt` / `TvClient.kt` | Protocolo e cliente da TV (reaproveitados do Teclado Barra Pro) |
| `NexaWidget.kt` | Widget + tile de Configurações rápidas |
| `tests/CommandParserTest.kt` | Testes unitários do parser |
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
normais funcionam:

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

**Celular:**

- "abre o WhatsApp" — qualquer app pelo nome que aparece na gaveta
  (também: "abre a câmera", "abre as configurações", "abre o telefone",
  "abre as mensagens", "abre o relógio", "abre a galeria")
- "liga para Maria" — acha o contato e abre o discador já preenchido
  (você confirma tocando em ligar; o Nexa não liga sozinho)
- "alarme para as 7 e meia" / "timer de 10 minutos"
- "pesquisa receita de bolo" — busca na web
- "procura no YouTube música ao vivo"
- "que horas são" / "que dia é hoje" / "ajuda"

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

Nada sai do aparelho além do reconhecimento de voz do próprio Android
(que pode usar a nuvem do Google, conforme o aparelho) e das buscas que
você pedir. Sem conta, sem servidor do Nexa, sem telemetria.

## Fases futuras

- **Segurar volume / controle contínuo** e mais teclas da TV
  (direcional, OK, menu) por voz.
- **Serviço de Acessibilidade opcional**: tocar em botões de outros
  apps, ler a tela e executar fluxos ("manda mensagem para…").
- **IA como reserva**: quando a regra não entender, perguntar a um
  modelo (com chave do próprio usuário) e transformar a resposta em
  ação — mantendo as regras como caminho principal, rápido e offline.
- **Palavra de ativação** ("ei, Nexa") com escuta de baixo consumo.
- Integração com o Teclado Barra Pro, o app de anotações e o Nexus
  Music.
