# Planejamento — Refatoração do Nexa

**Objetivo:** quebrar as classes gigantes (`MainActivity.kt`, `CommandParser.kt`, `NexaAccessibilityService.kt`) em classes pequenas, coesas e testáveis, seguindo Single Responsibility Principle e Clean Architecture, sem alterar o comportamento externo do app.

**Princípios:**
- Um commit = uma mudança lógica pequena e verificável.
- Cada etapa gera um PR separado, revisável e mergiável independentemente.
- Testes existentes (`CommandParserTest.kt`) devem continuar passando (regressão zero).
- Não remover funcionalidade; apenas reorganizar código.

---

## Fase 1 — CommandParser.kt (134 KB)

O parser é o coração do Nexa: converte frase em português para objetos `NexaCommand`. Tem bons testes, o que facilita refatorar com segurança.

### Sub-etapas

| # | Tarefa | O que cria/modifica |
|---|--------|---------------------|
| 1.1 | Extrair `normalize()` para `TextNormalizer.kt` | `TextNormalizer.kt` com `normalize(raw: String): String` |
| 1.2 | Extrair detecção de prefixos opcionais para `CommandPrefixes.kt` | `CommandPrefixes.kt` com lógica de "nexa, ", "por favor, ", etc. |
| 1.3 | Extrair comandos de TV para `TvCommandParser.kt` | `TvCommandParser.kt` com `TvPower`, `TvVolume`, `TvChannel`, `TvOpenApp`, etc. |
| 1.4 | Extrair comandos de app celular para `AppCommandParser.kt` | `AppCommandParser.kt` com `OpenApp`, `CallContact`, `SetAlarm`, `SetTimer`, etc. |
| 1.5 | Extrair comandos de mídia/local para `MediaCommandParser.kt` | `MediaCommandParser.kt` com `PlayMusic`, `MediaControl`, `Flashlight`, `BatteryInfo`, etc. |
| 1.6 | Extrair rotinas e agendamento para `RoutineCommandParser.kt` | `RoutineCommandParser.kt` com `RunRoutine`, `ScheduleRoutine` |
| 1.7 | Extrair memória contextual para `MemoryCommandParser.kt` | `MemoryCommandParser.kt` com `Remember`, `RecallMemory`, `ForgetMemory` |
| 1.8 | Extrair IA para `AiCommandParser.kt` | `AiCommandParser.kt` com `AskAi` |
| 1.9 | Extrair YouTube para `YoutubeCommandParser.kt` | `YoutubeCommandParser.kt` com `YoutubeAction` |
| 1.10 | Extrair automação de apps (Agenda/Relógio/Keep) para `AppAutomationParser.kt` | `AppAutomationParser.kt` com `AppAutomation` |
| 1.11 | Extrair controle de tela para `ScreenControlParser.kt` | `ScreenControlParser.kt` com `ScreenControl` |
| 1.12 | Extrair ação personalizada para `CustomActionParser.kt` | `CustomActionParser.kt` com `NexaActionBlocks` |
| 1.13 | Reescrever `CommandParser.kt` como orquestrador delegando para os parsers acima | `CommandParser.kt` enxuto, apenas `parse(raw: String): NexaCommand` |
| 1.14 | Executar `CommandParserTest.kt` e garantir 100% de regressão zero | Testes verdes |

### Critério de aceite Fase 1
- `CommandParser.kt` tem menos de 300 linhas.
- Cada parser extraído tem responsabilidade única.
- `CommandParserTest.kt` passa integralmente no CI.

---

## Fase 2 — MainActivity.kt (109 KB)

MainActivity faz de tudo: UI programática, SpeechRecognizer, TTS, executor de comandos, gerenciamento de TV, etc.

### Sub-etapas

| # | Tarefa | O que cria/modifica |
|---|--------|---------------------|
| 2.1 | Extrair UI para `NexaHomeUi.kt` (já existe parcialmente) e `NexaStripActivity.kt` | UI já separada, mas manter consistência |
| 2.2 | Extrair TTS para `NexaTtsManager.kt` | Inicialização, `falar()`, `parar()` |
| 2.3 | Extrair reconhecimento de voz para `NexaSpeechRecognizer.kt` | `SpeechRecognizer`, `RecognitionListener`, callback de resultado |
| 2.4 | Extrair executor de comandos para `NexaCommandExecutor.kt` | Recebe `NexaCommand` e executa ação no Android |
| 2.5 | Extrair controle de TV para `NexaTvController.kt` | `TvClient`, `TvProtocol`, descoberta mDNS |
| 2.6 | Extrair gerenciamento de rota/fragmentos para `NexaNavigator.kt` | Navegação entre telas |
| 2.7 | Reescrever `MainActivity.kt` como Activity fina que delega para os componentes acima | Activity apenas conecta UI <-> componentes |
| 2.8 | Compilar e rodar testes no CI | Build verde |

### Critério de aceite Fase 2
- `MainActivity.kt` com menos de 500 linhas.
- Cada componente extraído testável isoladamente.
- Build do CI verde.

---

## Fase 3 — NexaAccessibilityService.kt (109 KB)

### Sub-etapas

| # | Tarefa |
|---|--------|
| 3.1 | Extrair configuração do serviço para `NexaAccessibilityConfig.kt` |
| 3.2 | Extrair leitura de rótulos de tela para `NexaScreenReader.kt` |
| 3.3 | Extrair ações globais (voltar, home, bloquear) para `NexaGlobalActions.kt` |
| 3.4 | Simplificar `NexaAccessibilityService.kt` como serviço fino |

---

## Fase 4 — Outros arquivos grandes

- `NexaAutomations.kt` (73 KB): gatilhos e condições
- `NexaCustomActions.kt` (69 KB): ações personalizadas
- `NexaWakeWord.kt` (62 KB): palavra de ativação
- `NexaMusic.kt` (34 KB): player de música local

---

## Como executar

Cada sub-etapa acima vira:
1. Branch `refactor/command-parser-text-normalizer` etc.
2. Commit atômico com Conventional Commits.
3. Push e PR com descrição do que mudou e por quê.
4. CI deve ficar verde antes de mesclar.

---

## Arquivo deste plano

Este arquivo (`PLANEJAMENTO.md`) fica na raiz do repositório e é atualizado conforme o progresso.
