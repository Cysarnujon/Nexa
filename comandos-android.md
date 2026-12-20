# Comandos Android do Nexa — catálogo

Lista trazida por Fernando (organizada com ajuda do ChatGPT), conferida
comando a comando contra o que o Android permite para um aplicativo comum.

Legenda:

- ✅ **Implementado** — funciona nesta versão (por regra, em pt-BR).
- 🔐 **Permissão especial / fase seguinte** — precisa de acessibilidade,
  ouvinte de notificações, acesso especial concedido na tela do sistema,
  ou entra numa fase posterior.
- ⛔ **Android não permite** para aplicativo comum (sem root/ADB de
  sistema). Nesses casos o Nexa, quando faz sentido, abre a tela do
  sistema para o toque final ser do Fernando — e fala que fez isso.

> Regra de desambiguação: "aumenta o volume" e "pausa" sozinhos continuam
> sendo da **TV** (compatibilidade com a v1). Para o celular, diga
> "volume do celular/da mídia/do toque" e "pausa a música". "Volta" e
> "tela inicial" sozinhos são do **celular**; "volta na TV" e "tela
> inicial da TV" são da TV.
>
> **Biblioteca de comandos**: este catálogo também vive dentro do app,
> no menu lateral esquerdo (☰), junto das categorias TV, YouTube,
> WhatsApp, Navegador e Apps (instalados dinâmicos), com busca e
> toque para executar. A estrutura no código é `NexaCommandLibrary.kt`
> e espelha este arquivo.
>
> **Segurar volume**: com a acessibilidade ligada, segurar volume + ou −
> por ~600 ms, com a **tela ligada** e em qualquer aplicativo, acorda o
> Nexa já ouvindo. Toque curto continua ajustando o volume normalmente.
> Com a tela apagada o Android não entrega a tecla a aplicativo comum,
> então segurar volume não acorda o Nexa de tela apagada.

## 1. Controle do celular

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Aumentar/diminuir volume | ✅ | "volume do celular/da mídia/do toque", com passos ou porcentagem |
| Silenciar celular | ✅ | "silencia o celular" (mídia) e "modo silencioso" (toque) |
| Ativar vibração | ✅ | "modo vibração" |
| Ativar modo avião | ⛔ direto / ✅ tela | Abre a tela do modo avião |
| Ativar/desativar Wi-Fi | ⛔ direto / ✅ tela | Abre as configurações de Wi-Fi |
| Ativar/desativar Bluetooth | ⛔ direto / ✅ tela | Abre as configurações de Bluetooth |
| Ligar/desligar lanterna | ✅ | "liga/desliga a lanterna" |
| Aumentar/diminuir brilho | ✅ 🔐 | Precisa conceder "alterar configurações do sistema" uma vez; o Nexa abre essa tela se faltar |
| Ativar economia de bateria | ✅ tela | Abre a tela de economia de bateria |
| Ver nível da bateria | ✅ | "quanto tem de bateria" (fala nível, carregamento e temperatura) |
| Bloquear tela | ✅ 🔐 | "bloqueia a tela" (acessibilidade ligada; Android 9+) |
| Captura de tela | ✅ 🔐 | "captura a tela" / "tira print" (acessibilidade ligada; Android 9+) |
| Gravar tela | 🔐 | Exige consentimento do sistema a cada gravação; fase seguinte |
| Reiniciar / desligar celular | ⛔ direto / ✅ menu | "desliga/reinicia o celular" pede confirmação e abre o menu de energia; direto só sistema/root |

## 2. Aplicativos

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Abrir aplicativo | ✅ | Pelo nome falado |
| Fechar aplicativo | 🔐 | Não nesta fase ("volta"/"tela inicial"/recentes já funcionam) |
| Alternar aplicativo / recentes | ✅ 🔐 | "aplicativos recentes" (acessibilidade ligada) |
| Abrir configurações | ✅ | "abre as configurações" e telas específicas |
| Abrir câmera / galeria / contatos / telefone / mensagens | ✅ | Atalhos do sistema |
| Abrir navegador / Play Store | ✅ | "abre o navegador", "abre a Play Store" |
| Desinstalar aplicativo | ✅ | Abre a tela de desinstalação; confirmação é do Fernando |
| Consultar aplicativos instalados | ✅ | "quais aplicativos instalados" (fala a quantidade e lista na tela) |

## 3. Chamadas e mensagens

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Ligar para contato | ✅ | Abre o discador preenchido (não liga sozinho) |
| Atender / recusar / encerrar chamada | 🔐 | Acessibilidade/telefonia avançada (fase seguinte) |
| Enviar SMS | ✅ | Abre mensagens preenchido ("manda sms pra Maria dizendo…"); envio é toque do Fernando |
| Ler SMS | 🔐 | Permissão de SMS + fase seguinte |
| Criar contato | ⏳ | Não nesta versão (abrir contatos funciona) |
| Pesquisar contato | ✅ | "pesquisa contato Maria" (fala nome/número e abre) |
| Compartilhar contato | ⏳ | Não nesta versão |

## 4. Internet e conectividade

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Conectar/desconectar Wi-Fi | ⛔ direto / ✅ tela | Abre as configurações de Wi-Fi |
| Compartilhar internet / ponto de acesso | ⛔ direto / ✅ tela | Abre a tela de rede |
| Ativar/desativar NFC | ⛔ direto / ✅ tela | Abre a tela de NFC |
| Conectar dispositivo Bluetooth | ✅ tela | Abre as configurações de Bluetooth |
| Ver redes disponíveis | ✅ tela | Na tela de Wi-Fi |
| Dados móveis ligar/desligar | ⛔ direto / ✅ tela | "liga os dados móveis" abre a tela de dados móveis |

## 5. Áudio e mídia

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Reproduzir / pausar música | ✅ | Arquivos do aparelho no player interno ("toca música", "toca <artista>", "minhas músicas"); permissão de áudios pedida na hora |
| Próxima / anterior | ✅ | "próxima música", "música anterior" |
| Avançar / retroceder áudio | ✅ | Teclas de avanço/retrocesso |
| Volume da mídia +/− | ✅ | "volume da mídia" |
| Reproduzir música específica | ✅ | Busca por título/artista nos arquivos do aparelho |
| Ativar legendas | ⏳ | Depende do app que está tocando |

## 6. Tela e navegação

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Voltar / tela inicial (celular) | ✅ 🔐 | "volta" / "tela inicial" (acessibilidade ligada). "Volta na TV" continua TV |
| Painel de notificações / configurações rápidas | ✅ 🔐 | "abre as notificações" / "configurações rápidas" (acessibilidade ligada) |
| Girar tela / bloquear rotação | ✅ 🔐 | "gira a tela", "trava/destrava a rotação" (concessão "alterar configurações", a mesma do brilho) |
| Modo escuro / claro | ✅ tela | Abre as configurações de tela (tema do sistema não é alternável por app comum) |
| Tamanho da fonte/tela | ✅ tela | Nas configurações de tela |
| Dividir tela | ✅ 🔐 | "divide a tela" (acessibilidade ligada; se o aparelho/app aceitar) |
| Não perturbe | ✅ 🔐 | Precisa conceder acesso ao não perturbe uma vez; o Nexa abre essa tela se faltar |

## 7. Arquivos e armazenamento

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Abrir gerenciador de arquivos | ✅ | "abre o gerenciador de arquivos" |
| Criar pasta/arquivo, copiar, mover, renomear, excluir, compartilhar, compactar | ⏳ | Dentro do gerenciador; automação por voz é fase seguinte (acessibilidade/escopo de armazenamento) |
| Pesquisar arquivo | ⏳ | Fase seguinte |
| Consultar armazenamento | ✅ | "quanto espaço livre" (fala GB livres/total) |

## 8. Notificações

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Mostrar notificações | ✅ 🔐 | "abre as notificações" (acessibilidade ligada) |
| Ler / limpar / descartar / abrir notificação | ✅ 🔐 | "lê as notificações", "limpa as notificações", "abre a última notificação" (acesso a notificações ligado; lidas só em voz, nada gravado) |
| Silenciar notificações | ✅ parcial | Não perturbe (com acesso concedido) |
| Consultar recentes | ✅ 🔐 | "lê as notificações" lê as 5 mais recentes |

## 9. Localização e mapas

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Ativar/desativar localização | ⛔ direto / ✅ tela | Abre a tela de localização |
| Consultar localização | ✅ 🔐 | "onde estou" (permissão de localização pedida na hora) |
| Abrir mapas | ✅ | "abre os mapas" |
| Traçar rota | ✅ | "rota para o centro" |
| Compartilhar localização | ⏳ | Fase seguinte |
| Consultar endereço | ✅ parcial | "onde estou" fala rua/bairro/cidade quando disponíveis |

## 10. Segurança e privacidade

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Abrir permissões / aplicativos | ✅ | "abre as permissões" |
| Configurações de segurança | ✅ | "abre as configurações de segurança" |
| Ativar bloqueio de tela | ✅ tela | Nas configurações de segurança |
| Gerenciador de senhas | ⏳ | Depende do aparelho/conta |
| Verificar atualizações | ✅ tela | "verifica atualizações" abre a tela do sistema |
| Dispositivos conectados | ✅ tela | Nas configurações de Bluetooth |

## 11. Sensores e hardware

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Consultar sensores disponíveis | ✅ | "quais sensores" (quantidade + exemplos) |
| Orientação / acelerômetro / giroscópio / proximidade | ⏳ | Leitura ao vivo é fase seguinte |
| Temperatura da bateria | ✅ | Junto do nível da bateria, quando o aparelho informa |
| Estado de carregamento / nível | ✅ | "quanto tem de bateria" |

## 12. Automação

| Comando | Estado | Como o Nexa faz |
| --- | --- | --- |
| Rotinas e sequências | ✅ | Aba Rotinas: "modo cinema" (TV + Netflix + volume 20 + brilho 20 + não perturbe), "modo trabalho", "modo dormir", "desligar equipamentos"; passos em sequência, falha não cancela os outros |
| Criar/editar rotina própria | ✅ | Editor na aba Rotinas (passos digitados ou da biblioteca); falar o nome executa |
| Executar em horário programado | ✅ | AlarmManager na aba Rotinas ou por voz ("todo dia às 23h modo dormir"); sobrevive a reinício (BOOT_COMPLETED); horário exato pede permissão no Android 12+, senão janela de até 10 min |
| Gatilhos (fone, Wi-Fi, Bluetooth, abrir app) | 🔐 | Aba Rotinas; precisa acessibilidade ligada |
| Atalhos e regras condicionais | ✅ parcial | Frase ensinada + ações personalizadas com blocos (seção 15); condição "se… então…" ainda não |

## 13. Avançados

| Recurso | Estado |
| --- | --- |
| Abrir telas de configurações por Intent | ✅ usado em vários comandos |
| Serviços em segundo plano | ✅ parcial | Segurar volume acorda o Nexa com a tela ligada (acessibilidade); palavra de ativação local/offline (sherpa-onnx) opcional, desligada por padrão |
| Accessibility Service | ✅ | Segurar volume, voltar/home/recentes, painel, captura, bloquear, dividir tela. Lê rótulos de botões só p/ comandos do YouTube, sem gravar |
| Notification Listener | ✅ | Ler/limpar/abrir notificações, sem gravar nada |
| WorkManager / AlarmManager | ✅ AlarmManager nas rotinas agendadas; alarme/timer usam o relógio do sistema |
| Informações do sistema | ✅ "informações do aparelho" |
| ADB / root | ⛔ fora do desenho do Nexa (uso pessoal sem root) |

## TV Philips / Android TV (já existia)

✅ Ligar/desligar, volume, mudo, canal, Netflix/YouTube/Prime, home,
voltar, pausar/continuar — por voz, com pareamento próprio do Nexa.


## 14. Memória, aprendizado, voz e gatilhos

| Comando | Estado | Observação |
| --- | --- | --- |
| Lembrar / salvar na memória | ✅ | "lembra que…", categorias, tudo local |
| O que você lembra de mim / ontem / continue | ✅ | Aba Memória para ver e apagar |
| Esquecer / desligar a memória | ✅ | Privacidade: interruptor e apagar tudo |
| Aprender comando | ✅ | Botão Ensinar nas não entendidas ou "quando eu disser X, faça Y" |
| Fale devagar/rápido, repita, mude a voz | ✅ | Velocidade e voz guardadas |
| Responda por texto/por voz | ✅ | Liga/desliga a fala |
| Gatilhos fone/Wi-Fi/Bluetooth/app | 🔐 | Aba Rotinas; precisa acessibilidade ligada |
| Abrir site pelo endereço | ✅ | "abre o site exemplo.com" |
| WhatsApp por voz | ✅ | Confirmação falada; abre conversa pronta, envio é toque seu |
| Fechar aplicativo | 🔐 | Sai para a tela inicial; Android não fecha outro app de vez |

## 15. Ações personalizadas (blocos montáveis no APK)

Menu lateral ☰ › ⚡ **Ações**: criar/editar/excluir ação com nome = frase
de voz e passos um por linha no formato `bloco: valor`. Falar o nome
executa; também dá para tocar em Executar, usar como passo de rotina
(passo = nome da ação) e ensinar outra frase para ela. Exportar/importar
como JSON de copiar e colar. Dois exemplos prontos e editáveis:
"hora de focar" e "preparar o celular".

| Bloco | Exemplo | Observação |
| --- | --- | --- |
| Falar | `falar: Hora de focar.` | Voz do Nexa |
| Abrir app | `abrir app: WhatsApp` | Pelo nome, como o comando de voz |
| Abrir site/link | `abrir site: https://exemplo.com` | Só http/https |
| Chamar endereço (GET) | `chamar endereço: https://exemplo.com/status` | Fala a resposta curta (sem HTML, cortada) |
| POST | `post: https://exemplo.com/ligar \| {"on":true}` | Corpo opcional depois do `\|`; sem cabeçalhos/autenticação |
| Esperar | `esperar: 2` | Segundos, até 120 |
| Vibrar | `vibrar` | Opcional: `vibrar: 500` (ms, até 2000) |
| Lanterna | `lanterna: ligar` / `lanterna: desligar` | |
| Volume mídia | `volume mídia: 30` | 0 a 100 |
| Brilho | `brilho: 60` | 0 a 100; 🔐 permissão especial uma vez |
| Comando | `comando: liga a TV` | Qualquer frase que o Nexa já entende |
| Rotina | `rotina: modo cinema` | Espera a rotina terminar |
| Voltar/início/recentes/notificações | `voltar` | 🔐 acessibilidade ligada |
| Tocar em botão (qualquer app) | `tocar: Salvar` | 🔐 pelo nome; rola procurando |
| Digitar | `digitar: texto` / `digitar em busca: texto` | 🔐 campo focado/primeiro ou pelo nome; substitui o conteúdo |
| Rolar até achar / rolar | `rolar até achar: Nome` / `rolar: baixo` | 🔐 sem tocar / uma rolagem |
| Esperar aparecer | `esperar aparecer: Nome \| 15` | 🔐 espera até 15s (padrão 10, máx. 60) |
| Ler da tela p/ variável | `ler tela: variavel` / `ler valor: Total -> total` | 🔐 depois use `{total}` nos blocos |
| Guardar variável / conta | `guardar: nome = valor` / `conta: total = {preco} * 2` | `+ - * / %`, parênteses; número extraído do texto lido |
| Se/então/senão | `se: tela tem X` … `senão` … `fim se` | Condição: tela, bateria, hora, wifi, variável |
| Repetir | `repetir: 3` … `fim repetir` / `repetir até aparecer: Nome` | Teto de voltas/passos, sem laço infinito |

Execução em sequência com progresso; passo que falhar é reportado no
resumo e não cancela os seguintes. Aninhamento ação↔rotina↔comando tem
limite (3 níveis) para não entrar em laço. Só blocos simples e seguros:
nada de código arbitrário/shell, e esquemas como `file:`, `intent:` e
`javascript:` são recusados.


## 16. Palavra de ativação, automações e perguntas (v9)

- ✅ Acordar falando "Nexa"/"ei Nexa"/"ok Nexa" sem tocar (aba
  Acessibilidade, desligado por padrão; detector local e offline
  sherpa-onnx dentro do APK, sensibilidade ajustável — modelo de
  fonemas em inglês pode falhar com sotaque, microfone + CPU
  contínuos ainda gastam bateria e o APK é maior; ver aviso no
  README). O detector só pega a palavra: a faixa abre ouvindo o
  comando. Único caminho de ativação por palavra (sem loop do
  reconhecedor, sem segundo interruptor); abertura da faixa em
  camadas privilegiadas (acessibilidade, sobreposição, tela cheia)
  com concessões de uma vez na aba Acessibilidade — notificação
  tocável só como último recurso silencioso.
- ✅ Automações quando/se/faça: bateria baixa/cheia, carregador,
  tela ligada/desligada, fone, Wi-Fi, Bluetooth e abrir app, com
  condição em texto ("dia de semana e entre 8 e 18") e variáveis
  `{hora}`, `{data}`, `{bateria}`, `{resposta}`, `{wifi}` nos passos.
- ✅ Perguntas sem chave: clima (Open-Meteo), calculadora, conversão
  de unidades, cotação, notícias e tradução.
- ✅ Casa inteligente HTTP local: modelos lâmpada/tomada/Tasmota/
  Shelly/WLED + descoberta mDNS na rede local.
- ✅ Sugestões proativas (só sugestão, nunca executa sozinho).


## 17. YouTube no celular

| Comando | Estado | Observação |
| --- | --- | --- |
| Abrir / buscar / navegar (Shorts, inscrições, histórico, biblioteca, playlists, curtidos, downloads, meu canal) | ✅ | Deep link no app; sem o app, navegador |
| Buscar música/canais/tutoriais/recentes | ✅ | Filtro da busca do YouTube |
| Tocar música/artista/álbum/playlist, relaxante/dormir/estudar | ✅ | Busca no YouTube (sem "no youtube" toca arquivo do aparelho) |
| Reproduzir/pausar/continuar/próximo/anterior/reiniciar | ✅ | Tecla de mídia; "pausa" sozinho continua TV |
| Avançar/voltar 10s/30s | ✅ | Tecla de mídia (~10 s por toque) |
| Volume do vídeo, silenciar/ativar som | ✅ | Fluxo de mídia do celular |
| Tela cheia, legendas, curtir/descurtir, inscrever-se, favoritos, compartilhar, descrição | 🔐 | Acessibilidade toca no botão visível; se não estiver na tela, avisa |
| Velocidade, repetir/aleatório, modo ambiente, primeiro resultado | 🔐 | Depende da tela/menu atual do YouTube |

## 18. IA como reserva (Gemini ou NVIDIA, chave do Fernando)

Uma IA por vez: ele escolhe a ativa no seletor da seção IA e só ela
responde — sem ordem automática e sem a outra entrar se a ativa
falhar.

| Comando | Estado | Observação |
| --- | --- | --- |
| Frase que as regras não entendem | 🔐 | Vai pra IA ativa só com a chave dela colada e interruptor ligado; comando sugerido executa pelo caminho normal |
| “Pergunta pra IA …” | 🔐 | Força a IA ativa mesmo se a frase parecesse comando conhecido |
| “Nexa, pensa …” | 🔐 | Mesmo efeito de forçar a IA ativa |
| Criar a chave Gemini | — | aistudio.google.com/apikey → Create API key → aba Acessibilidade, seção IA → Gemini → colar → Salvar → Testar |
| Criar a chave NVIDIA | — | build.nvidia.com → conta gratuita → modelo com endpoint gratuito → Generate API Key → seção IA → NVIDIA → colar → Salvar → Testar |
| Trocar a IA ativa | — | Seletor Gemini/NVIDIA na seção IA; salvar a chave de um provedor já deixa ele ativo |
| Privacidade | — | Chaves só no aparelho, criptografadas e mascaradas; contexto mínimo; segredo (senha/token/cartão/CPF) não é enviado; planos gratuitos podem ser usados por Google/NVIDIA para melhorar produtos |
| Limite | — | Contador de chamadas do dia da ativa na tela; erro 429 é avisado e as regras locais continuam |

## 19. Autonomia por mapeamento de apps (sem IA)

Motor genérico de passos no serviço de acessibilidade: abrir o app,
esperar a tela, achar elemento por texto/descrição/id (pt/en), tocar,
digitar, rolar até achar e voltar — cada passo com timeout e
verificação. Se não achar, para e fala o que faltou. Progresso na
tela e notificação com botão Cancelar; por voz, "cancela a
automação". Onde há caminho oficial (intent), ele abre já preenchido
e a acessibilidade só confirma/salva. A IA não participa; só é
chamada uma vez se o caminho falhar E a chave da ativa estiver ligada.

| App | Tarefa | Exemplo | Como faz |
| --- | --- | --- | --- |
| Google Agenda | Criar evento | "cria um evento dentista amanhã às 15 na agenda" | 🔐 Intent de inserir preenchido + toque em Salvar |
| Google Agenda | Hoje/semana | "abre hoje na google agenda" / "abre a semana na google agenda" | 🔐 Toque por rótulo |
| Google Agenda | Buscar evento | "busca evento dentista na agenda" | 🔐 Pesquisar + digitar + abrir resultado |
| Relógio | Criar alarme/timer | "cria alarme para as 7 no relógio" / "timer de 10 minutos no relógio" | ✅ Intent oficial do Relógio do Google |
| Relógio | Abrir alarmes | "abre os alarmes no relógio" | 🔐 Intent + aba Alarmes |
| Relógio | Cronômetro | "inicia/pausa/zera o cronômetro" | 🔐 Aba Cronômetro + botão por rótulo |
| Google Keep | Criar nota | "anota no keep comprar leite" | 🔐 Compartilhar texto p/ Keep + voltar salva |
| Google Keep | Lista de compras | "cria uma lista de compras no keep com leite e ovos" | 🔐 Itens em linhas + caixas de seleção se houver |
| Google Keep | Buscar/fixar nota | "busca nota compras no keep" / "fixa a nota compras no keep" | 🔐 Pesquisar + digitar (+ abrir + Fixar) |
| YouTube | Buscar e tocar | "busca gusttavo lima no youtube e toca o primeiro resultado" | 🔐 Deep link de busca + toque no 1º resultado |
| Qualquer app | Gravar caminho | "grava um caminho chamado teste" → tocar → "para de gravar o caminho" | 🔐 Guarda só rótulos/ids dos toques; "executa o caminho teste" repete |

Limites honestos: se o app mudar o visual ou o botão não tiver nome
acessível, a tarefa para e avisa (não finge). Caminho gravado é de um
app só, só cliques (texto digitado não é gravado) e no máximo 40
toques. Sem acessibilidade, o Nexa abre o app preenchido e diz o
toque que falta.

## 20. Assistente padrão do Android

O Nexa se declara candidato a app de assistência digital
(VoiceInteractionService + sessão + RecognitionService que delega
ao reconhecedor do sistema). Escolhido como padrão, o gesto/botão
de assistente do aparelho abre a mesma faixa já ouvindo, inclusive
com a tela bloqueada; `ACTION_ASSIST` também cai na faixa.

| Tarefa | Exemplo | Como faz |
| --- | --- | --- |
| Escolher o Nexa como assistente | "abre o assistente padrão" / botão na aba Acessibilidade | 🔐 Abre a tela do sistema (pedido de papel no Android 10+, Apps padrão/entrada de voz nos anteriores); quem escolhe é o Fernando |
| Forçar padrão sem escolher | — | ⛔ O Android não permite sem root; nenhum app se impõe |
| Acordar pelo gesto/botão do sistema | deslizar do canto / segurar botão (fabricante define) | 🔐 Só depois de escolhido como padrão; abre a faixa já ouvindo |
| Sem ser padrão | bolinha, palavra "Nexa", segurar volume, widget, tile | ✅ Continuam iguais, mesma faixa |

Estado na aba Acessibilidade, seção "Assistente padrão do
Android": ✅ Sim ou ⚪ Não (com o assistente atual, quando o
sistema informa). Reconhecimento de voz continua sendo o do
sistema (delegação, sem ASR próprio e sem laço consigo mesmo).

## 21. Controle de tela em qualquer app (sem IA)

Motor no serviço de acessibilidade sobre a janela do aplicativo de
baixo (a faixa do Nexa não entra na leitura). Lê rótulos só no
momento do comando e não guarda conteúdo.

| Tarefa | Exemplo | Como faz |
| --- | --- | --- |
| Rolar | "rola pra baixo/cima" | 🔐 Arrastar grande (70% da tela) no maior nó rolável; confere se mudou e escala o gesto |
| Rolar até o fim/topo | "rola até o fim" / "rola até o topo" | 🔐 Repete até o conteúdo parar de mudar (teto de passos) |
| Auto rolagem | "auto rolagem" / "rola sozinho" | 🔐 Intervalos ajustáveis; para no fim (avisa) ou com "para de rolar"; botão na notificação |
| Velocidade da auto rolagem | "rola mais rápido/devagar" | 🔐 5 níveis; com ela ligada, "mais rápido/devagar/para" sozinhos também valem (sem ela, são a voz) |
| Tocar em botão pelo nome | "toca em parar" | 🔐 Botão visível com nome acessível, em qualquer app |
| Tocar item por número | "toca no item 3" / "escolhe o terceiro item" | 🔐 Ordem visual dos itens visíveis e tocáveis |
| Digitar no campo focado | "digita bom dia" | 🔐 Acrescenta ao campo focado, texto como falado |
| Apagar/selecionar/copiar/colar | "apaga o texto", "seleciona tudo", "copia o texto selecionado", "cola o texto" | 🔐 Ações do campo focado |
| Ler a tela | "lê a tela" | 🔐 Só sob pedido; fala o texto visível resumido, sem guardar |
| Rotação | "trava/destrava a rotação", "gira a tela" | 🔐 Settings.System; concessão "alterar configurações" |
| Menu de energia | "abre o menu de energia" | 🔐 Ação global; desligar/reiniciar direto ⛔ sem root |

Limites honestos: botão sem nome acessível/fora da vista não é
achado e ele avisa; número do item segue a ordem visual dos
tocáveis; feed infinito só para com "para de rolar"; app que
bloqueia acessibilidade não é controlado.

## 22. Criar sem depender (blocos de tela, lógica, editor visual)

Nas ⚡ Ações, o **editor visual de blocos** monta a ação tocando:
**＋ Bloco** → escolher → preencher o campo; ↑ ↓ reordena, ✏️ edita,
🗑 apaga. Ele escreve as mesmas linhas do editor de texto, que
continua como alternativa. Condições do `se:`: `tela tem X`,
`tela não tem X`, `bateria acima de 50`, `bateria carregando`,
`hora entre 8 e 18`, `hora depois das 18`, `wifi Casa`, `sem wifi`,
`{total} > 50`, `nome contém texto`, `nome vazio`. Variável só vive
durante a ação. Exemplo completo no README ("Criar sem depender").

Caminho gravado editável: aba **Acessibilidade → Caminhos gravados →
Editar passos** — listar passos, trocar nome do botão/texto
digitado, inserir espera/digitação/voltar e a condição "se aparecer
X, toca; senão, volta", apagar e reordenar, sem gravar de novo.
🔐 Tudo isso usa a acessibilidade ligada e nenhum ponto usa IA.
