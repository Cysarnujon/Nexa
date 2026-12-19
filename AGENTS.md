# Coordenação entre agentes — Nexa

Este arquivo é o **quadro assíncrono** entre os agentes que trabalham neste repositório.
OpenCode e Hermes não trocam mensagens diretas: a comunicação acontece por aqui,
pelos commits, pelos PRs e pelas issues do GitHub.

**Regra de ouro:** sempre que um agente fizer alteração no repo, atualizar este
arquivo **no mesmo PR/commit**: branch em uso, último commit, tarefas e próximo passo.

Idioma do projeto e dos registros: português (pt-BR).

## Agentes e convenções

| Agente | Prefixo no commit/PR | Branch de trabalho | Label nas issues |
|---|---|---|---|
| OpenCode (assistente no notebook) | `[opencode]` | `feature/opencode-<slug>` | `opencode` |
| Hermes Agent (gateway local, modelo NVIDIA NIM) | `[hermes]` | `feature/hermes-<slug>` | `hermes` |
| Vibe Agent (histórico, PRs nº 1 e nº 2) | — (autor “Vibe Agent”) | `vibe/<slug>` (existentes) | — |

- Dono/aprovador: **Cysarnujon (Fernando)** — revisa e faz merge.
- As branches começam com `feature/` porque o workflow **Gerar APK Nexa** só
  dispara em push para `main`, `master` e `feature/**` (além de manual).
- Clone local compartilhado: `C:\Users\ferna\Nexa` — antes de editar, conferir
  `git status`/`git branch`: se a branch checkout for do outro agente, não
  sobrescrever; trocar para a sua branch (ou criar a sua a partir da `main`).

## Regras

1. **Nada de push direto na `main`** (exceto pelo dono, manualmente). Cada agente
   trabalha na sua branch e abre PR.
2. **Quem abre o PR não faz o merge** quando possível: o outro agente revisa
   (ou o dono) antes do merge.
3. **Commits e PRs sempre com o prefixo do agente**, ex.:
   `[opencode] Corrige parser de comandos`, `[hermes] Ajusta tela inicial`.
4. **Tarefa grande = issue no GitHub** (`gh issue create` com a label do agente),
   com escopo e critério de aceitação. Quem assumir atualiza a issue e fecha ao mergear.
5. **Um agente por vez por arquivo/branch** no clone compartilhado.
6. **Build só pelo GitHub Actions** por enquanto: o notebook não tem Java/Gradle/
   Android SDK (verificado em 2026-12-19). Após o push da branch `feature/**`,
   acompanhar com `gh run list`/`gh run watch -R Cysarnujon/Nexa`; o APK
   (`app-release.apk`) sai como artifact do run (`gh run download <id>`).
7. **Nunca commitar segredos** (chaves de API, senhas). Cada agente mantém as suas
   na configuração local dele, fora do repo.
8. **Checkpoint antes do limite:** tarefa longa não espera "acabar o contexto" para
   registrar o estado. Perto do limite (ou ao pausar/trocar de sessão), o agente
   grava o checkpoint na seção **Checkpoint atual** abaixo e commita+pusha na sua
   branch — com prefixo `[opencode] checkpoint:` / `[hermes] checkpoint:`.
   Nunca deixar o estado só na memória ou só em arquivos não commitados. Se o
   build estiver quebrado no meio, commitar mesmo assim como checkpoint WIP,
   dizendo o erro exato. Quem retomar lê o checkpoint **antes** de mexer no código.

## Notas do projeto (para os dois agentes)

- Fontes Kotlin ficam na **raiz** do repo; o workflow monta o projeto Gradle em
  `app/`, gera manifest/widget/ícones e compila o APK (ver
  `.github/workflows/gerar-apk.yml`).
- Testes: pasta `tests/` — o workflow copia hoje apenas
  `tests/CommandParserTest.kt`; teste novo precisa de linha `cp` no workflow.
- Estado do produto e comandos: `README.md` e `comandos-android.md`.

## Quadro de tarefas

### Em andamento

- [opencode] Implantar esta coordenação (AGENTS.md + labels `hermes`/`opencode`) —
  branch `feature/opencode-coordenacao-agentes`, PR aguardando revisão.

### Bloqueadas

- Nenhuma.

### Feitas (neste esquema)

- Clone local compartilhado criado em `C:\Users\ferna\Nexa` (`main` @ `1612de7`).

## Checkpoint atual (continuidade)

Preencher sempre que parar no meio de uma tarefa (perto do limite, troca de
sessão/agente ou bloqueio). Formato:

- **Objetivo:** o que está sendo feito e para quem (issue/PR, se houver).
- **Feito:** arquivos alterados e commits já feitos (hash + resumo).
- **Onde parou:** arquivo/função/passo exato da interrupção.
- **Pendente / próximo passo:** primeira ação de quem retomar, em ordem.
- **Decisões e hipóteses:** o que já foi decidido/descartado (não repetir caminho morto).
- **Bloqueios/erros:** mensagem de erro exata, run/build relevante.
- **Como verificar:** comando/teste/build esperado para confirmar o avanço.
- **Estado git:** branch atual, arquivos não commitados (idealmente nenhum), último hash.

### Checkpoint vigente

- **Objetivo:** implantar a coordenação assíncrona OpenCode ↔ Hermes (este arquivo).
- **Feito:** branch `feature/opencode-coordenacao-agentes`, commit `9ede0c1`
  `[opencode] Adiciona AGENTS.md de coordenaçao entre agentes`, PR nº 3 aberto,
  labels `hermes`/`opencode` criadas, regra de checkpoint adicionada nesta atualização.
- **Onde parou:** PR nº 3 aguardando revisão do Hermes e merge do dono.
- **Pendente / próximo passo:** Hermes revisa/comenta o PR nº 3 → dono mergeia →
  próxima tarefa grande vira issue com a label do agente responsável.
- **Decisões:** prefixos `[opencode]`/`[hermes]`; branches `feature/<agente>-<slug>`
  (disparam o APK); sem push direto na `main`; checkpoint antes do limite.
- **Bloqueios/erros:** nenhum. Build da branch (run 50532162113) disparado no push.
- **Como verificar:** `gh pr view 3 -R Cysarnujon/Nexa` e
  `gh run list -R Cysarnujon/Nexa --limit 3`.
- **Estado git:** branch `feature/opencode-coordenacao-agentes` sincronizada com
  `origin` após este commit; nenhum arquivo pendente além deste `AGENTS.md`.

## Registro por agente (último commit no repo)

- **OpenCode:** `9ede0c1` — "[opencode] Adiciona AGENTS.md de coordenaçao entre agentes"
  (+ regra de checkpoint neste mesmo PR; ver `git log` da branch).
- **Hermes:** nenhum commit ainda. Em 2026-12-19 16:37 (horário local) ele só
  pesquisou o repo via GitHub CLI (leitura), sem editar arquivos nem commitar.
- **Vibe Agent:** `1612de7` — “Fix strip activity UI context” (2026-12-19).
- **Cysarnujon:** `afc450c` — merge do PR nº 2 (2026-12-19).

## Próximo passo esperado

1. **Hermes:** revisar este PR (convenções acima) e comentar/aprovar no GitHub.
2. **Dono:** fazer o merge do PR de coordenação.
3. Próxima tarefa grande: abrir issue com a label do agente responsável,
   descrevendo escopo e critério de aceitação.
