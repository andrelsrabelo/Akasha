# Plano de Correções, Resiliência e Evolução — Akasha

> Documento consolidador das correções críticas identificadas na auditoria técnica (Android + Web + Supabase), melhorias de importação/fila do Google Drive e novas funcionalidades de interface e leitura.

## Sumário

1. [Correções Críticas de Sincronização (Supabase ↔ Web ↔ Android)](#1-correções-críticas-de-sincronização-supabase--web--android)
2. [Motor de Fila e Resiliência na Importação do Google Drive](#2-motor-de-fila-e-resiliência-na-importação-do-google-drive)
3. [Nova Aba: Séries de Livros (Agrupamento e Ordem de Leitura)](#3-nova-aba-séries-de-livros-agrupamento-e-ordem-de-leitura)
4. [Modo de Visualização em Grade para Livros](#4-modo-de-visualização-em-grade-para-livros)
5. [Gestos de Pinça para Tamanho da Fonte no Leitor de E-books](#5-gestos-de-pinça-para-tamanho-da-fonte-no-leitor-de-e-books)
6. [Aperfeiçoamento na Busca de Capas de Livros (Foco em PT-BR)](#6-aperfeiçoamento-na-busca-de-capas-de-livros-foco-em-pt-br)
7. [Dicionário Contextual e Tradução via Groq no Leitor de E-books](#7-dicionário-contextual-e-tradução-via-groq-no-leitor-de-e-books)
8. [Segurança, Higiene de Repositório e Polimento Técnico](#8-segurança-higiene-de-repositório-e-polimento-técnico)
9. [Checklist de Execução e Validação](#9-checklist-de-execução-e-validação)

## 1. Correções Críticas de Sincronização (Supabase ↔ Web ↔ Android)

### 1.1 Unificação do Schema do Banco Ativo e das Pastas de Livros

**Problema atual:**

1. Na tabela `user_settings`, o app Web (`syncService.ts`) e o banco ativo utilizam colunas prefixadas com `ebooks_*` (`ebooks_source_type`, `ebooks_gdrive_folder_url`, `ebooks_gdrive_root_folder_id`, `ebooks_local_directory_uri`), enquanto o Android (`SettingsRepository.kt` + migration `20261130_user_settings_books_folder.sql`) grava e lê em `books_*`.
2. Nas tabelas `reading_progress`, `user_collection` e `series_metadata`, o banco ativo ainda opera com colunas antigas (`comic_file_id`, `series_folder_id`), enquanto tanto o Android (`SyncRepository.kt`) quanto o `schema.sql` atual enviam `item_key` e `series_slug`. Como o `SyncRepository` engole exceções via `runCatching`, os dados falham silenciosamente.

**Ações de correção:**

* **Padronizar `user_settings` no banco e nos clientes:**
  * Adotar `ebooks_*` como fonte única canônica no Supabase (criar migration de transição que copie `books_*` → `ebooks_*`, remova `books_*` duplicadas e atualize `SettingsRepository.kt` para ler/gravar exclusivamente `ebooks_*`).
* **Migrar schema de produção para `item_key` e `series_slug`:**
  * Aplicar as migrations pendentes em produção garantindo colunas canônicas:
    * `reading_progress`: `(user_id, item_key)` como chave única, mantendo `client_updated_at` explícito enviado pelo cliente.
    * `user_collection`: `(user_id, series_slug)` como chave única, incluindo suporte a tipo de módulo (`module`: `'comics' | 'books'`).
    * `series_metadata`: `series_slug` como chave única, alinhando os campos gerados pela IA entre Web e Android.
* **Observabilidade de falhas de sync:**
  * Substituir o silenciamento total de `runCatching` no `SyncRepository.kt` por log estruturado de erro + estado visível discreto na tela de Perfil/Configurações (ex.: *"Última sincronização: há 5 min"* ou *"Falha ao sincronizar progresso — tentar agora"*).

### 1.2 Correção do *Last-Write-Wins* (LWW) e Ordem `Pull-Before-Push`

**Problema atual:**

1. O Android executa `pushProgress` antes de `pullProgress` usando `.upsert()` direto no PostgREST.
2. O trigger `handle_updated_at()` no PostgreSQL sobrescreve `updated_at` com `now()` no momento da requisição, fazendo com que um aparelho que ficou offline sobrescreva leituras mais recentes feitas no PC.

**Ações de correção:**

* **Inverter a ordem de sincronização (`Pull → Merge → Push`):**
  1. **Pull:** Buscar registros remotos com `updated_at > last_sync_at` (ou todos os registros do usuário na primeira sincronização).
  2. **Merge local determinístico:** Comparar `local.client_updated_at` vs. `remote.client_updated_at`:
     * Se `remote.client_updated_at > local.client_updated_at`: atualizar o banco local (Room/IndexedDB) e **não** reenviar esse item no push.
     * Se `local.client_updated_at > remote.client_updated_at`: manter local e marcar item como `dirty = true` para envio.
     * **Regra de desempate para progresso de leitura:** Em caso de diferença mínima de relógio ($\le 60\text{s}$), priorizar o maior percentual/página lida (`progress_percent` / `current_page`), exceto se o usuário acionou explicitamente **"Resetar leitura"** (que grava um evento `reset_at` com timestamp autoritativo).
  3. **Push:** Enviar apenas os registros com `dirty = true` e limpar a flag somente após confirmação `2xx` do servidor.
* **Ajustar trigger no Supabase (`handle_updated_at`):**
  * Preservar `NEW.client_updated_at` enviado pelo cliente (apenas preenchendo com `now()` caso venha nulo) e usar RPC/função SQL `upsert_reading_progress_lww(...)` com cláusula `WHERE excluded.client_updated_at > reading_progress.client_updated_at` para garantir atomicidade mesmo em concorrência real.
* **Aplicar o mesmo padrão LWW em:**
  * `reading_progress`
  * `reading_annotations` (destaques e notas)
  * `user_collection` (favoritos, usando tombstone `deleted_at` em vez de `DELETE` imediato para sincronizar remoções offline)
  * `reading_history` e `reading_days` (somando tempo ativo por `device_id + day` para não duplicar nem sobrescrever sessões de aparelhos diferentes).

## 2. Motor de Fila e Resiliência na Importação do Google Drive

**Objetivo:** Evitar bloqueios temporários de rede (`403` / `429`) em bibliotecas grandes, eliminar travamentos na abertura inicial e dar transparência ao usuário sobre o progresso de indexação e capas.

### 2.1 Arquitetura da Fila Persistente (`sync_queue` no Room)

Criar tabela local `drive_task_queue` para gerenciar tarefas em segundo plano de forma persistente:

* **Campos:** `id`, `task_type` (`SCAN_FOLDER`, `EXTRACT_COVER`, `FETCH_BOOK_COVER`, `FETCH_AI_METADATA`), `target_id` (`seriesSlug` ou `itemKey`), `priority` (`INT`), `status` (`PENDING`, `RUNNING`, `DONE`, `RETRY_WAIT`, `RATE_LIMITED`, `FAILED`), `attempt_count`, `next_run_at`, `last_error`, `created_at`.
* **Níveis de prioridade:**
  * `P0 (Imediata)`: Série ou livro aberto pelo usuário neste momento, itens em *Continuar lendo* e *Destaque da semana*.
  * `P1 (Visível)`: Primeiros 20 cards visíveis na tela atual de *Séries* ou *Livros*.
  * `P2 (Background)`: Restante da biblioteca em ordem alfabética/recente.

### 2.2 Política de Concorrência, *Backoff* e Circuito de Proteção

* **Concorrência controlada:**
  * Operações no Google Drive (`DriveRangeOrigin`): máximo de **1 a 2 workers simultâneos** com intervalo mínimo (`jitter` de `250ms–600ms`) entre requisições.
  * Operações em APIs externas de livros/IA: máximo de **2 workers simultâneos** respeitando fila dedicada.
* **Backoff exponencial com *jitter*:**
  * Em `429` ou `403` de limite de taxa: reagendar item com espera crescente (`15s → 45s → 2min → 5min → 15min` + variação aleatória de até 20%).
* **Disjuntor (*Circuit Breaker*) para bloqueio do Google Drive:**
  * Se ocorrerem **3 falhas consecutivas** de bloqueio de rede/rate limit no Drive, transicionar a fila para estado `PAUSED_RATE_LIMIT` por um período de resfriamento (ex.: 15 minutos) sem desperdiçar bateria nem tentativas.

### 2.3 Experiência Visual na Interface

* **Liberação instantânea da estante:** Assim que a árvore de pastas e nomes de arquivos for mapeada, exibir os cards imediatamente (com placeholder tipográfico limpo) enquanto as capas chegam em segundo plano.
* **Banner/pill discreto de status:**
  * Exibir na parte superior/inferior da biblioteca apenas quando ativo:
    * *"Organizando biblioteca: 42/180 capas"* (com botão **Pausar**).
    * *"Google Drive limitou temporariamente as requisições. Retomando em 12 min"* (com botão **Tentar agora**).
* **Filtro para arquivos avulsos:**
  * Manter arquivos soltos na raiz acessíveis, mas oferecer agrupamento/filtro **"Avulsos"** na aba de Séries para não poluir bibliotecas com dezenas de arquivos não organizados em pastas.

## 3. Nova Aba: Séries de Livros (Agrupamento e Ordem de Leitura)

**Contexto:** Hoje o módulo **HQs & Mangás** organiza naturalmente por séries/edições, mas o módulo **Livros** trata os e-books majoritariamente de forma avulsa, sem uma aba dedicada para acompanhar sagas, trilogias e séries literárias na ordem correta de leitura.

### 3.1 Navegação do Módulo Livros

Atualizar a barra de navegação inferior do módulo **Livros** para incluir a aba **Séries**:

* `Início` · **`Séries`** · `Livros` (todos) · `Explorar` · `Coleção` (ou `Leitor`).

### 3.2 Como os Livros Serão Agrupados em Séries

Combinar **3 fontes de agrupamento** em ordem de prioridade:

1. **Estrutura de pastas (explícita):**
   * `Autor > Série > Livros` ou `Série > Livros` detectados automaticamente no scan do Drive ou pasta local.
2. **Metadados embutidos no arquivo (EPUB/OPF e MOBI):**
   * Ler tags padrão de série no `content.opf`:
     * EPUB 3: `<meta property="belongs-to-collection">Nome da Série</meta>` e `<meta property="group-position">1</meta>`.
     * EPUB 2 / Calibre: `<meta name="calibre:series" content="..."/>` e `<meta name="calibre:series_index" content="..."/>`.
3. **Detecção inteligente + IA (Groq) / Edição manual:**
   * Identificar padrões comuns no nome do arquivo/título (ex.: *"Fundação 01 - Fundação"*, *"Duna - Livro 2 - Messias de Duna"*, *"[Trilogia Sprawl #1] Neuromancer"*).
   * Enriquecer via prompt da IA (como já previsto no `metadataAiService.ts` do Web) retornando `series_name` e `series_index` (`Float`, suportando contos intermediários como `1.5`, `2.5`).
   * Permitir ao usuário **editar manualmente** nome da série e número de ordem de qualquer livro na tela de detalhes.

### 3.3 Tela de Detalhes da Série de Livros

* **Cabeçalho da série:** Capa da série (padrão: capa do Livro #1 ou capa escolhida), nome da série, autor(es), total de livros, progresso geral da série (ex.: `3 de 7 lidos · 43%`) e sinopse da saga.
* **Lista ordenada de leitura:**
  * Ordenada estritamente por `series_index` ascendente (ex.: `#1`, `#2`, `#2.5`, `#3`), com fallback natural por ano/nome de arquivo.
  * Cada item exibe: mini-capa, número na série (`Livro 1`), título limpo, status (`Não iniciado`, `Lendo · 64%`, `Concluído ✓`), badge `Offline` e botão rápido de download.
* **Ação principal:** Botão **"Continuar Livro 2 (64%)"** ou **"Começar Livro 1"**, avançando automaticamente para o próximo volume da ordem ao concluir o atual.
* **Sincronização:** Persistir `series_name` e `series_index` no banco local e no Supabase (`book_series_overrides` / `series_metadata`) para manter o mesmo agrupamento no Web e no Android.

## 4. Modo de Visualização em Grade para Livros

**Contexto:** Facilitar a navegação visual da estante de e-books com foco nas capas, mantendo opção de alternar com a lista detalhada.

### 4.1 Especificação Visual e de Interação

* **Seletor de visualização no topo da aba `Livros` (e `Coleção`):**
  * Alternância rápida com 1 toque entre **Grade** (padrão recomendado) e **Lista**, salvando a preferência no `SettingsRepository`.
* **Layout dos cards na Grade:**
  * Grid responsivo: **3 colunas** em smartphones em retrato (ajustando automaticamente para 4–5 colunas em tablets ou paisagem).
  * Proporção fixa de capa de livro (`2:3`, bordas arredondadas de `8dp`–`12dp`, sombra sutil e fallback elegante com título/autor quando ainda sem capa).
  * **Título do livro abaixo da capa:** máximo de 2 linhas com reticências (`TextOverflow.Ellipsis`), acompanhado opcionalmente de subtítulo discreto (autor ou `#ordem` quando dentro de uma série).
* **Indicadores visuais limpos no card:**
  * Barra fina de progresso na base da capa (quando em andamento).
  * Selo discreto no canto superior para **Offline** (ícone de download concluído) e **Lido** (check verde).
  * Indicador de volume (ex.: `#2`) quando visualizado dentro de uma série.

## 5. Gestos de Pinça para Tamanho da Fonte no Leitor de E-books

**Contexto:** Permitir ajustar o tamanho da fonte diretamente na área de leitura com gesto natural de pinça (*pinch-to-zoom*), sem precisar abrir o painel de configurações tipográficas a todo momento.

### 5.1 Comportamento Técnico (WebView + `reader.js` + `BookReaderViewModel`)

* **Interceptação do gesto de dois dedos (`touchstart` / `touchmove` / `touchend`):**
  * Detectar quando `event.touches.length === 2` no `reader.js` (e desabilitar o zoom nativo de viewport do WebView via `setSupportZoom(false)` para evitar conflito com escala de bitmap).
  * Calcular a distância euclidiana inicial $d_0$ entre os dois dedos e a distância atual $d_t$, obtendo a razão $r = d_t / d_0$.
* **Mapeamento suave e previsível:**
  * Converter $r$ em variação incremental sobre o `fontSizePercent` atual (faixa suportada: `60%` a `250%`), com degraus de `5%` e leve amortecimento para não saltar de `100%` para `220%` num movimento curto.
  * **Feedback visual em tempo real (HUD flutuante):** Durante a pinça, exibir um indicador central translúcido no topo/centro da tela mostrando o percentual atual (ex.: **`115%`**) com barra mínima.
* **Recálculo e preservação da posição de leitura:**
  * Ao soltar os dedos (`touchend`), aplicar o novo tamanho de fonte definitivo, recalcular a paginação por colunas CSS (ou altura de rolagem) e **restaurar a âncora exata do parágrafo/caractere** que estava no topo da tela antes do gesto, evitando que o leitor perca a página.
  * Comunicar o novo valor via `@JavascriptInterface` (`AndroidBridge.onFontSizeChanged(newPercent)`) para persistir no `BookReaderViewModel` e manter o slider do painel de aparência sincronizado.
  * **Proteção contra conflito de gestos:** Enquanto houver 2 dedos na tela, bloquear disparo acidental de virada de página por toque lateral ou seleção de texto.

## 6. Aperfeiçoamento na Busca de Capas de Livros (Foco em PT-BR)

**Problema atual:** A busca automática e manual de capas falha em vários títulos publicados no Brasil, mesmo quando existem edições nacionais disponíveis, por problemas na limpeza do nome do arquivo, falta de filtro de idioma/região e ordem pouco eficiente das fontes.

### 6.1 Pipeline de Normalização e Extração de Metadados do Arquivo

Antes de consultar qualquer API externa, extrair e limpar os dados nesta ordem:

1. **Metadados internos do próprio arquivo (prioridade máxima):**
   * Ler `dc:title`, `dc:creator`, `dc:language` e `dc:identifier` (ISBN-10 / ISBN-13) diretamente do OPF do EPUB ou cabeçalho do MOBI/AZW3.
   * Se houver **ISBN válido** no arquivo, usá-lo como primeira consulta exata antes de buscar por texto.
2. **Limpeza agressiva do nome do arquivo (quando faltar metadado interno):**
   * Remover extensão (`.epub`, `.mobi`, `.azw3`, `.pdf`).
   * Remover tags entre colchetes/parênteses como `[PT-BR]`, `(Português)`, `(v1.0)`, `(retail)`, `(z-lib)`, `(Anna's Archive)`, anos isolados `(2021)`, nomes de editoras soltos no fim e prefixos numéricos de ordem (`01 - `, `Livro 1 - `).
   * Separar corretamente `Título` e `Autor` quando no formato `Autor - Título` ou `Título - Autor`.

### 6.2 Estratégia de Busca em Cascata com Prioridade PT-BR

Para cada livro, executar consultas estruturadas em múltiplas fontes em paralelo/cascata, ranqueando resultados em português no topo:

1. **Consulta 1 — Exata por ISBN (se disponível no OPF):**
   * Google Books API (`isbn:{ISBN}`) + Open Library Covers (`https://covers.openlibrary.org/b/isbn/{ISBN}-L.jpg`).
2. **Consulta 2 — Título + Autor com restrição regional/idioma Brasil (`PT-BR`):**
   * **Google Books API:** usar parâmetros explícitos `q=intitle:"{titulo}"+inauthor:"{autor}"&langRestrict=pt&country=BR&printType=books&maxResults=10` (e fallback sem aspas caso retorne zero).
   * **Apple Books (iTunes Search API):** consultar endpoint brasileiro `https://itunes.apple.com/search?term={titulo}+{autor}&country=br&media=ebook&entity=ebook&limit=10` — excelente acervo de capas nacionais em alta resolução (`600x600bb` / `1000x1000bb`).
   * **Open Library Search API:** consultar `https://openlibrary.org/search.json?title={titulo}&author={autor}&language=por&limit=10`.
3. **Consulta 3 — Fallback ampliado (sem restrição de idioma / título original):**
   * Caso as consultas em português retornem menos de 2 resultados válidos, repetir a busca sem `langRestrict=pt` (mantendo `country=BR` na Apple Books e depois global) para encontrar edições internacionais ou títulos não traduzidos.

### 6.3 Sistema de Ranqueamento (*Scoring*) das Capas Encontradas

Pontuar cada candidato retornado antes de escolher a capa automática ou exibir na grade manual:

* `+50 pts`: Idioma do metadado igual a `pt` / `pt-BR` / `por`.
* `+35 pts`: Correspondência de ISBN com o arquivo.
* `+30 pts`: Similaridade alta (Levenshtein / tokens normalizados sem acento) com título e autor limpos.
* `+20 pts`: Resolução alta disponível (ex.: Apple Books `600x600+`, Google Books `extraLarge`/`large`/`medium`, Open Library `-L`).
* `-40 pts`: Imagens genéricas de placeholder (*"image not available"*, dimensões `< 150px` ou proporção quadrada/inválida de ícone).
* **Seleção automática:** Escolher a capa de maior pontuação acima de um limiar mínimo; se nenhuma atingir o limiar, usar a **capa embutida no próprio EPUB/MOBI** (primeira imagem/página) em vez de aplicar uma capa errada.

### 6.4 Melhorias no Pop-up Manual de Escolha de Capa

* Exibir um selo discreto de idioma/fonte em cada miniatura (`PT-BR · Apple`, `PT-BR · Google`, `EN · OpenLibrary`, `Arquivo`).
* Pré-preencher a barra de busca com o **título e autor já limpos** (e não o nome bruto do arquivo).
* Botões de filtro rápido de um toque no modal: **`Todos`** · **`Português (PT-BR)`** · **`Maior resolução`**.

## 7. Dicionário Contextual e Tradução via Groq no Leitor de E-books

**Contexto:** Substituir o endpoint público não oficial do Google (sujeito a bloqueios intermitentes e definições genéricas fora de contexto) pela **API da Groq** já integrada ao projeto (`GroqClient.kt`), aproveitando o parágrafo ao redor do trecho selecionado para oferecer explicações e traduções literárias precisas.

### 7.1 Fluxo de Consulta Contextual (WebView → `BookReaderViewModel` → `GroqClient`)

1. **Extração do contexto no `reader.js`:**
   * Ao selecionar uma palavra ou trecho e acionar **Significado** ou **Traduzir**, capturar não apenas o texto selecionado (`selectedText`, limitado a ~500 caracteres), mas também a frase/parágrafo imediato onde ele ocorre (`contextSnippet`, ~250 caracteres antes e depois).
2. **Seleção de modelo ultrarrápido e prompt JSON estruturado:**
   * Utilizar modelo de baixa latência da Groq (`llama-3.1-8b-instant` com `temperature = 0.2` e `max_tokens = 250`) para garantir resposta abaixo de `1s` durante a leitura.
   * Solicitar resposta estritamente em JSON:
     ```json
     {
       "termo": "palavra ou expressão",
       "classe_gramatical": "substantivo / verbo / expressão",
       "significado": "definição clara em português aplicada ao contexto do trecho",
       "traducao": "tradução natural para o idioma alvo respeitando o tom do texto",
       "observacao": "nota breve opcional sobre gíria, termo técnico ou nuance"
     }
     ```
   * **Economia de tokens:** Uma única chamada retorna tanto o significado contextual quanto a tradução, evitando duas requisições separadas se o usuário alternar entre as abas **Significado** e **Traduzir** no painel flutuante.

### 7.2 Prioridade na Fila e Proteção de Cota

* **Prioridade `P0` (Fura-fila imediato):**
  * Consultas vindas do leitor aberto têm prioridade máxima sobre qualquer geração em lote de sinopses/metadados da biblioteca, pausando momentaneamente workers de fundo enquanto a requisição interativa estiver ativa.
* **Cache local persistente (`reader_ai_cache` no Room):**
  * Tabela indexada por `cache_key = sha256(normalize(selectedText) + "|" + normalize(contextSnippet) + "|" + targetLang)`.
  * Antes de chamar a Groq, consultar o cache local: se existir, exibir instantaneamente (inclusive **offline**) sem gastar cota.
  * Limitar o tamanho do cache (ex.: últimas `1.000` consultas com política LRU) e manter a integração com **"Salvar como nota"** (que grava o resultado diretamente nos destaques sincronizados do livro).
* **Fallback e tratamento de erros:**
  * Em caso de `429` (limite de requisições da Groq) ou ausência de internet sem cache, exibir mensagem amigável no painel com botão **"Tentar novamente"** e manter o atalho externo **"Abrir no Google / Google Tradutor"**.

## 8. Segurança, Higiene de Repositório e Polimento Técnico

1. **Higiene do `.gitignore` e binários:**
   * Adicionar `*.apk`, `*.aab`, `app-android/apk/` e `app-android/build/` ao `.gitignore` da raiz para evitar commit acidental de binários compilados.
2. **Proteção de chaves de API:**
   * Para uso pessoal, manter `local.properties` fora do controle de versão (garantindo que não seja rastreado).
   * Caso haja qualquer distribuição do APK para terceiros no futuro, mover chamadas da **Groq API** e **Google Books API** para **Supabase Edge Functions** autenticadas pelo JWT do usuário, removendo segredos do `BuildConfig`.
3. **Nitidez em zoom alto nas HQs (Páginas Duplas):**
   * No `PageLoader.kt` / `PageSource.kt`, quando o usuário aplicar zoom $> 2.0\times$ em páginas largas (*spreads* duplos), recarregar a página atual com fator de escala maior (`2x` da largura da tela) sob demanda e descartar ao sair da página, mantendo baixo uso de RAM e textos nítidos.
4. **Paridade de experiência com o Web:**
   * Portar o mapa de logos das principais editoras (`publisherLogos`) e a leitura opcional de `ComicInfo.xml` nos arquivos CBZ/CBR para enriquecer automaticamente série, número da edição, roteirista e sinopse sem gastar cota da IA.
   * Adicionar verificação de `must_change_password` após o login para manter paridade de segurança com a versão Web.

## 9. Checklist de Execução e Validação

* [ ] **Fase 1 — Banco e Sync (Prioridade Máxima):**
  * [ ] Unificar colunas `ebooks_*` em `user_settings` entre Supabase, Web e `SettingsRepository.kt`.
  * [ ] Alinhar schema ativo das tabelas `reading_progress`, `user_collection` e `series_metadata` (`item_key`, `series_slug`, `client_updated_at`).
  * [ ] Implementar `Pull → Merge (LWW) → Push` no `SyncRepository.kt` e testar cenário offline no celular vs. leitura avançada no PC.
* [ ] **Fase 2 — Fila do Google Drive e Busca de Capas PT-BR:**
  * [ ] Criar `drive_task_queue` no Room com prioridades (`P0`/`P1`/`P2`), concorrência máxima de 2 workers, *backoff* exponencial e banner discreto de status.
  * [ ] Implementar extração de ISBN/metadados OPF, limpeza de nomes de arquivo e busca priorizada em `PT-BR` (Google Books `langRestrict=pt` + Apple Books `country=br` + Open Library `language=por`) com sistema de pontuação.
* [ ] **Fase 3 — Interface de Livros e Leitor:**
  * [ ] Adicionar aba **Séries** no módulo Livros com agrupamento por pasta/OPF/IA e ordenação por `series_index`.
  * [ ] Implementar alternância **Grade / Lista** na biblioteca de livros com capas `2:3` e título abaixo.
  * [ ] Implementar gesto de **pinça para tamanho da fonte** no `reader.js` + `BookReaderViewModel` com HUD percentual e preservação de posição.
  * [ ] Migrar **Significado e Tradução** do leitor de e-books para a **Groq** com extração de contexto do parágrafo, cache local (`reader_ai_cache`) e prioridade `P0`.
* [ ] **Fase 4 — Testes e Segurança:**
  * [ ] Atualizar `.gitignore` bloqueando `*.apk` e pastas de build.
  * [ ] Adicionar testes unitários para resolução de conflitos LWW, parser de séries/OPF e ranqueamento de capas PT-BR.