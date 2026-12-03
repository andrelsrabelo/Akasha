# CLAUDE.md — App Android Nativo (HQs, Mangás & Livros)

## 1. Visão Geral
Reescrita 100% nativa em **Kotlin + Jetpack Compose + Material 3** de um leitor pessoal de HQs, Mangás (`.cbz`, `.zip`, `.pdf`) e Livros.
O app opera em arquitetura **Híbrida (Local-First + Supabase)** para garantir abertura instantânea e uso offline no Android, mantendo evolução de leitura, anotações e configurações sincronizadas com a versão Web/PC.

Nome do projeto: **Akasha** (a pasta local ainda se chama `Alexandria`). Repositório público: https://github.com/andrelsrabelo/Akasha (branch `main`; commits com o e-mail noreply do GitHub). Chaves/URLs só no `.env` (ignorado). Identificadores internos que guardam dados seguem com "alexandria" de propósito (`alexandria.db`, `alexandria_download_key`, `alexandria_db` do Web, `com.alexandria.comics`).

Mapa do repositório: app nativo em `app-android/`; documentação em `docs/` (`ARCHITECTURE.md`, `FEATURES.md`, `PLANO-DE-CORRECOES.md`); SQL em `supabase/` (`aplicar_todas_migrations.sql` junta tudo); imagens de marca, logos-fonte das editoras e telas do Stitch em `design/`; APKs antigos em `apk/` (novos em `app-android/apk/`); app Web na raiz (`src/`, `public/`) com Capacitor legado em `android/`.

---

## 2. Stack Obrigatória
- **Linguagem & UI:** Kotlin, Jetpack Compose, Material 3 (Dark Mode nativo, visual minimalista, boa hierarquia tipográfica).
- **Arquitetura:** Clean Architecture + MVVM (UDF com `StateFlow` / `SharedFlow`).
- **Navegação:** Jetpack Navigation Compose (backstack nativo; gesto de voltar fecha modais/leitor -> volta rota -> só minimiza na raiz).
- **Persistência Local (Fonte de Verdade da UI):**
  - `Room` (SQLite): séries, edições, progresso de leitura, anotações, sinopses/metadados e status de download.
  - `Preferences DataStore`: configuração das pastas (HQs & Mangás e Livros), preferências do leitor e flag de onboarding.
  - `Coil`: carregamento de imagens com cache persistente em disco.
- **Background & Rede:** Kotlin Coroutines, `WorkManager` (downloads e sync), `OkHttp` / `Retrofit`, SDK oficial do Supabase (`supabase-kt`) ou REST enxuto.

---

## 3. Regras Críticas de Engenharia (NÃO VIOLAR)
1. **Sem reset para Onboarding ("Configure suas HQs"):**
   - Sempre exibir tela de hidratação/splash enquanto lê `DataStore` + `Room`.
   - Só abrir a tela de configuração se a leitura terminar e não houver pasta salva localmente nem no perfil do Supabase.
   - O catálogo abre imediatamente do `Room`; sincronização com Google Drive só ocorre via ação manual ("Atualizar") ou incremental em background.
2. **Downloads & Encriptação sem OOM (Crash de Memória):**
   - Nunca carregar arquivos grandes inteiros na RAM nem converter para Base64.
   - Executar via `WorkManager` com fila estrita de **1 download por vez**.
   - Fazer streaming direto para `context.filesDir` usando `OkHttp` + `CipherOutputStream` (AES/GCM em chunks pequenos) ou `EncryptedFile`.
3. **Capas Persistentes e Desacopladas:**
   - Salvar capas otimizadas (WebP/JPEG redimensionado) em disco local (`filesDir/covers`) vinculadas ao `file_id`.
   - Nunca depender de `thumbnailLink` temporário do Google Drive sem cache em disco.
   - Desacoplar totalmente o carregamento/extração de capas das chamadas da Groq API.
4. **Groq API sem Erro 429 (Rate Limit TPM):**
   - Usar modelo leve com limite alto de TPM com prompt curto. Os Llama 3.x foram aposentados pela Groq: hoje `openai/gpt-oss-20b` (reserva: `qwen/qwen3.8-27b`, `openai/gpt-oss-120b`), com troca automática se um modelo sumir.
   - Fila sequencial com rate-limiting + retry com exponential backoff em HTTP `429`.
   - Nunca exibir JSON cru de erro na UI. Sempre salvar a sinopse no `Room` + `Supabase` para não regerar.
5. **Leitor Nativo de Alta Performance:**
   - Ler `.cbz`/`.zip` sob demanda via `ZipFile` (sem descompactar tudo na RAM) e `.pdf` via `PdfRenderer`.
   - Suportar LTR (HQ), RTL (Mangá) e Rolagem Vertical Contínua (Webtoon), com pinch-to-zoom, duplo toque, pré-carregamento de páginas adjacentes e modo fullscreen imersivo.

---

## 4. Contrato de Sincronização Híbrida (Android ↔ PC/Web)
- **Google Drive:** armazenamento dos arquivos pesados (`.cbz`, `.zip`, `.pdf`). Estrutura aceita: `Editora > Série > Edições` ou `Série > Edições`.
- **Supabase (Fonte de verdade entre dispositivos):**
  - Pastas configuradas (HQs & Mangás e Livros).
  - Metadados e sinopses geradas pela Groq.
  - Progresso de leitura (`file_id`, `current_page`, `total_pages`, `status`, `updated_at`).
  - Anotações, marcações e favoritos (`updated_at`).
- **Resolução de Conflitos:** *Last-Write-Wins* baseado em `updated_at` (UTC).
- **Fluxo:** UI grava primeiro no `Room` (marca `is_dirty = true`) -> `SyncWorker` (`WorkManager`) faz push/pull incremental com o Supabase quando houver rede.

---

## 5. Roadmap por Fases (Atualizar ao concluir cada fase)

- [x] **Fase 1 — Fundação do Projeto** *(projeto em `app-android/`, pacote `com.app.leitor`)*
  - Setup Gradle, dependências (Compose M3, Room, DataStore, Navigation, Hilt, supabase-kt).
  - Tema Material 3 (Dark), estrutura de pacotes (`data`, `domain`, `ui`), `MainActivity` (`singleTask`) e navegação base (Início, Séries, Explorar, Coleção, Leitor) com back nativo.
  - Room (séries, edições, progresso, anotações, metadados, downloads), DataStore, login Supabase com sessão persistente + modo offline.
  - Validado com `./gradlew assembleDebug`.

- [x] **Fase 2 — Persistência, Onboarding e Biblioteca Cache-First**
  - Pastas independentes (HQs & Mangás / Livros) no DataStore + sync com `user_settings` do Supabase (flag `settingsDirty`; migração em `supabase/migrations/20261130_user_settings_books_folder.sql`, **precisa ser aplicada no Supabase**).
  - Hidratação (`AppViewModel`): Splash até ler sessão + DataStore (+ perfil Supabase se não houver pasta local); onboarding só sem pasta em nenhum dos dois.
  - Scanners Drive (API v3 + key) e Local (SAF), `LibrarySyncManager` incremental (só novos/removidos; preserva favoritos, metadados e capas), `SyncWorker` (manual "Atualizar" + periódico 12h).
  - Capas em `filesDir/covers/{file_id}.webp` (`CoverCache`: thumbnail do Drive via Coil / 1ª página de CBZ, EPUB e PDF locais), exibidas do disco via Coil.
  - Telas: `FolderSetupScreen`, Séries (grid cache-first do Room), Detalhes da Série. Build validado.

- [x] **Fase 3 — Leitor Nativo (CBZ/ZIP/PDF)**
  - Engine (`data/reader`): `ZipPageSource` (`ZipFile`, 1 entrada por vez), `PdfPageSource` (`PdfRenderer`), `PageLoader` (LRU por bytes, decode deduplicado, prefetch n+1/n+2/n-1), `ReaderFileProvider` (local via SAF sem cópia; Drive baixa em streaming para `cacheDir/reader`, mantém só 3 arquivos — substituído pelo download criptografado na Fase 4). EPUB ainda não abre (mensagem amigável).
  - UI: modos LTR/RTL/Webtoon, pinch-to-zoom, duplo toque inteligente, toque lateral = virar página, centro = imersivo, slider de páginas, brilho (DataStore), tela sempre ligada, marcadores/notas, favoritar série (= coleção).
  - Local-First: progresso (página, `isCompleted` ≥98%, `updatedAt` UTC, `isDirty`) gravado no Room a cada página; anotações com tombstone.
  - Sync (`SyncRepository` + `ReadingSyncWorker`): push de pendências / pull incremental por cursor `updated_at`, LWW; progresso em `reading_progress` e coleção em `user_collection` (mesmas tabelas do Web); anotações em nova tabela `reading_annotations` (**aplicar `supabase/migrations/20261130_reading_annotations.sql`**). Debounce de 3s e retry quando a rede volta.
  - Abas: Leitor (continuar lendo), Coleção (favoritos), Detalhes da Série (progresso por edição + coração). Build validado.

- [x] **Fase 4 — Downloads Offline, Encriptação e Groq API**
  - `ChunkedEncryptedStorage`: `filesDir/downloads/{file_id}/manifest.json + part_NNN.enc`, partições de 2 MB, AES-256-GCM com chave no Android Keystore, IV aleatório por parte e AAD (`file_id`+índice); escrita atômica; retomada por HTTP Range.
  - `DownloadWorker` + `DownloadRepository`: fila FIFO no Room consumida por UM worker (1 download por vez), foreground service com notificação de progresso; cancelar/remover não depende de cancelar WorkManager.
  - Leitor offline: `EncryptedChunkChannel` (SeekableByteChannel, descriptografa só as partes necessárias, LRU de 3) + commons-compress `ZipFile` para CBZ/ZIP e `ProxyFileDescriptor` para o `PdfRenderer`. Download corrompido é descartado com mensagem amigável.
  - Cascata `MetadataRepository`: Room → Supabase (`series_metadata`) → Groq só se faltar nos dois. `GroqQueue`: Mutex FIFO + intervalo mínimo de 2,5s + backoff exponencial em 429 (respeita `retry-after`, até 5 tentativas); modelo `openai/gpt-oss-20b` (lista de reserva com troca automática quando a Groq aposenta um modelo), prompt curto; resultado salvo no Room na hora e enviado ao Supabase (pendências reenviadas no sync). Erros viram mensagens amigáveis.
  - UI: botão baixar/cancelar/remover por edição + "Baixar tudo", estado da sinopse com "Tentar de novo". Build validado.

- [x] **Fase 5 — Polimento e Testes de Estabilidade** *(concluída: builds debug e release OK; checklist de testes em dispositivo entregue no resumo da fase. Criado: badges de download/lidas nos cards, skeletons, `EmptyState`, transições do NavHost, liberação de bitmaps em ON_STOP/onTrimMemory, tratamento de falta de espaço nos downloads/leitor, R8 + `shrinkResources` + assinatura via `keystore.properties`)*
  - Skeleton loading, animações fluidas, badges de progresso/offline.
  - Testes de ciclo de vida: gesto de voltar, minimizar/reabrir, modo avião e sync entre Android e PC.

- [x] **Redesign Stitch** *(projeto Stitch "Comic Book Reader App" `3363325219912293570`; screenshots em `design/stitch/`)*
  - Componentes comuns em `ui/components/DesignKit.kt` (CardSurface, Pill, SectionHeader, StackTopBar, monograma de editora).
  - Telas: Início (continuar lendo, destaque semanal, editoras, mais lidas, atividade 7 dias), Explorar (página da editora; rota `explore/{publisher}`), Detalhes da Série, painel do Leitor, Downloads (`downloads`) e Perfil (`profile`), acessados pelo avatar do Início.
  - **Módulos separados:** após o login a pessoa escolhe HQs & Mangás ou Livros (`ModuleSelectScreen`, pref `active_module`, limpa no logout). Todas as telas/consultas filtram por `libraryKind` do módulo; sync e busca de capas só do módulo ativo; troca pelo menu do avatar.
  - Capas: `CoverRepository` (livros: internet via Apple Books/Google Books/Open Library pelos metadados -> 1ª página; HQs: 1ª página via HTTP Range `DriveRangeOrigin` -> internet). Botões no Perfil e na série.
  - Capa de HQ do Drive por HTTP Range (`DriveRangeOrigin`): ZIP aberto com `setIgnoreLocalFileHeader(true)` (antes lia o cabeçalho de cada página = ~1 requisição/página, o que fez o Google bloquear o IP com a página anti-robô "Sorry..." / 403); leituras alinhadas em blocos de 64 KB e últimos 256 KB numa só. CBZ de 244 páginas: 246 -> 3 requisições (`RangeCoverCostOfflineTest`). Bloqueio vira `DriveBlockedException`: o backfill para de ler o Drive na rodada e não troca por capa da internet. CBR (junrar) ainda lê os cabeçalhos em sequência. Backfill: 1 série por vez + pausa de 1,5 s entre leituras do Drive. Como no app Web (que só tirava capa de `cover.jpg`, `thumbnailLink` ou arquivo já baixado), a capa também sai da 1ª página ao abrir a edição no leitor (`ReaderViewModel.saveCoverIfMissing`) e ao concluir o download (`DownloadWorker`). As CBZ do Drive não têm `thumbnailLink` (`hasThumbnail=false`).
  - Seletor de capa (`CoverPickerSheet`, ícone na barra ou toque na capa da série): busca livre em paralelo nas 3 fontes, grade para escolher, termo editável, sem resultados mostra o termo usado + falhas por fonte (ex.: cota do Google) e dicas; opção "Usar 1ª página". Google Books sem chave estoura a cota anônima (429): usa `GOOGLE_BOOKS_API_KEY` do `.env` (ou a chave do Drive; 400/403 cai para sem chave).
  - Só dados reais do Room: sem notas/avaliações, "seguir" ou páginas por semana. Nova pref `download_wifi_only` (WorkManager `UNMETERED`). Build debug validado; falta testar em dispositivo.

- [x] **Leitor de Livros EPUB/MOBI/AZW3/FB2 (texto refluível)** *(builds debug e release OK; falta testar em dispositivo)*
  - Formatos de `Formats.REFLOW_BOOKS` (epub, mobi, azw, azw3, prc, fb2) saem do MuPDF em bitmap e abrem em `ui/screens/reader/book/` (`ReaderViewModel` devolve `ReaderUi.Book`). PDF/DJVU/HQs continuam no leitor de páginas.
  - Base comum `ReflowBook` (índice de texto, progresso, busca, sumário). `EpubBook` serve o HTML original; `MuPdfBook` converte MOBI/AZW3/PRC/FB2: MuPDF diagrama em páginas 1400×40000pt (cada página ≈ capítulo), o `StructuredTextWalker` vira parágrafos/títulos (`h2` por tamanho de fonte) com negrito/itálico, imagens salvas em disco e âncoras do sumário (outline). Conversão feita uma vez por livro em `cacheDir/books/{file_id}` (mantém 3 livros). Perde tabelas, links internos e CSS original.
  - Motor: `data/reader/epub/EpubBook` (OPF/spine/sumário nav+NCX, entradas lidas sob demanda do ZIP sobre a mesma `ReaderOrigin` — offline criptografado/SAF/Drive via `ReaderFileProvider.openWith`), texto dos capítulos indexado p/ busca e progresso; `BookServer` serve `https://book.local/{epub,app,fonts}` ao WebView (bloqueia outros hosts) e injeta `assets/reader/reader.js` (colunas CSS 1/2 ou rolagem, tema/tipografia por CSS sem recarregar, destaques `<mark>`, busca, seleção, toques/gestos). XHTML inválido recarrega como HTML após 4s. O WebView precisa de `LayoutParams` MATCH_PARENT e a altura das colunas vem em px (`--r-h` = `innerHeight`): com WRAP_CONTENT/`100vh` o Android mostrava 1 linha por página. Rolagem contínua: puxar no fim/início do capítulo passa para o próximo/anterior; atalho Páginas/Rolagem no painel.
  - Posição = capítulo + deslocamento de caracteres (`BookLocator` JSON). Progresso no Room com `locator` exato (local) + páginas "virtuais" de ~1500 caracteres em `reading_progress` (compatível com Web; pull remoto cai na proporção).
  - Preferências `BookPrefs` (JSON no DataStore `book_reader_prefs`): fonte (Literata/Lora/Merriweather/Noto Sans/Lexend/Atkinson via Google Fonts e OpenDyslexic via jsDelivr — baixadas sob demanda em `filesDir/fonts` pelo `FontManager`), tamanho, peso, entrelinhas, espaço parágrafo/palavra/letra, alinhamento, hifenização, 7 temas, presets Dia/Noite/Baixa visão (com brilho), páginas×rolagem, margens, colunas, direção, orientação, animação, toque/volume/teclado, rodapé (progresso/hora/bateria).
  - Anotações: marcadores por posição, destaques em 5 cores, notas por trecho (menu de seleção: Destacar/Nota/Significado/Traduzir). Room v2 (`MIGRATION_1_2`: `annotations.kind/locator/quote/color`, `reading_progress.locator`); sync envia as novas colunas (**aplicar `supabase/migrations/20261201_reading_annotations_highlights.sql`** — sem ela o push de anotações falha e fica pendente).
  - Dicionário/tradução: `LookupRepository` (endpoint público do Google Tradutor com definições; só online, fila serial com intervalo, 429 tratado), painel com idioma de destino, "Salvar como nota" e fallback para Google/Google Tradutor no navegador.

- [x] **Resetar leitura + Calendário de leituras** *(builds debug e release OK; falta testar em dispositivo)*
  - `ReadingHistoryRepository`: tempo entre viradas de página (pausa > 5 min não conta), uma leitura aberta por edição em `reading_history` (fim ao concluir; releitura = nova linha), tempo/páginas do dia em `reading_days` (id por aparelho). Ganchos em `ReaderViewModel` e `BookReaderViewModel` (begin/onActivity/end, ON_STOP/ON_START).
  - Room v3 (`MIGRATION_2_3`, conferida com o schema exportado). Sync em `HistorySync` (**aplicar `supabase/migrations/20261202_reading_calendar.sql`** — sem ela os passos do calendário falham e o sync de leitura fica tentando de novo).
  - "Resetar leitura": página 1 + não concluída + `locator` nulo (LWW, compatível com o Web) e tombstone da leitura em andamento; UI trata isso como não iniciada (`isStarted`, `observeRecentReads` filtra). Menu ⋮ da edição/série e menu do leitor de HQ.
  - Tela `ui/screens/calendar/` (rota `calendar`): resumo do ano, barras por mês, mês dia a dia, Lendo agora, Concluídos no ano, editar datas/remover.

- [ ] **Plano de Correções — Fase 1: Banco e Sync** *(documento "plano_de_correções_e_evolução_akasha_alexandria"; build + 5 testes de LWW OK; migrations pendentes de aplicação no Supabase)*
  - `SettingsRepository`: pasta de Livros grava só `ebooks_*` (canônico do Web); `books_*` lido só como fallback. Migração `supabase/migrations/20261204_phase1_canonical_settings_tombstones.sql` faz o backfill e **não** remove as colunas `books_*` (ainda espelhadas pelo trigger da 20261203).
  - `SyncRepository`: desempate de progresso (`resolveProgressConflict`): relógios com diferença ≤ 60 s favorecem a leitura mais avançada; reset (página 1 não concluída) fica de fora do desempate. Testes em `ProgressConflictTest`.
  - `user_collection`: remoção vira tombstone (`deleted_at` + `updated_at` LWW) e ganha policy de UPDATE (antes o upsert falhava por falta de permissão).
  - Observabilidade: `AppPreferences.readingSync` registra a última rodada; o Perfil mostra "Leitura sincronizada: há X min" ou "Falha ao sincronizar leitura — Tentar agora".
  - Pendente nesta fase: LWW de `reading_history`/`reading_days` por `device_id + day` (não feito).

- [x] **Plano de Correções — Fase 2: Fila do Drive e Capas PT-BR** *(build debug OK; 14 testes unitários OK; falta testar em dispositivo)*
  - Fila persistente `drive_task_queue` (Room v4, `MIGRATION_3_4`, schema conferido): tarefas `EXTRACT_COVER` (HQs) e `FETCH_BOOK_COVER` (livros), chave (tipo, série), status `PENDING/RUNNING/RETRY_WAIT/RATE_LIMITED/FAILED`, prioridade P0 (série aberta — `CoverRepository.prioritize`), P1 (20 primeiras), P2 (resto).
  - `DriveTaskPolicy`: backoff 15s→45s→2min→5min→15min com jitter ±20%, até 5 tentativas; disjuntor: 3 bloqueios seguidos do Drive pausam a fila por 15 min. O Perfil mostra "Google Drive limitou… Retomando em X min" com "Tentar agora".
  - Capas: `CoverRanking` (PT-BR +50, ISBN +35, título +30, autor +10, alta resolução +20, placeholder −40; limiar 50; sem título casando, não escolhe). `OnlineCoverSearch` passa a usar esse ranking e guarda o ISBN das candidatas. Seletor ganha filtros **Todos / Português (PT-BR) / Maior resolução**.
  - Banner de status na aba Séries: "Organizando biblioteca: X/Y capas" com **Pausar** / "Capas pausadas" com **Retomar** / pausa do Drive com **Tentar agora**.
  - Filtro **Avulsos** na aba Séries (chips Todas/Avulsos): `series.loose` (Room v5, `MIGRATION_4_5`), marcado pelo scan para arquivos soltos na raiz. Séries já existentes só recebem a marca na próxima "Atualizar".
  - Pendente: SCAN_FOLDER e FETCH_AI_METADATA ainda fora da fila; a fila retoma após reinício via rebusca (Atualizar/sync), não por WorkManager.

- [ ] **Plano de Correções — Fase 3: Livros (Séries, grade/lista, pinça e dicionário Groq)** *(build debug OK; 6 testes do parser OK; falta testar em dispositivo)*
  - Aba **Séries** no módulo Livros (`MainTab.BookSeries`, rota `book_series`): Início · Séries · Livros · Explorar · Coleção. Sagas agrupadas por `sagaName` (ou nome da pasta). Detalhe `saga/{key}`: cabeçalho com progresso, botão Continuar/Começar Livro N (abre o 1º arquivo não concluído) e lista na ordem de leitura. Leitor (HQ) sai da barra de Livros, mas segue acessível pelo Início.
  - `series.sagaName/sagaIndex` (Room v6, `MIGRATION_5_6`). O antigo `BookSeriesParser` (saga pelo nome do arquivo) foi **removido** a pedido: livros só agrupam por metadados (ver "Coleções pelos metadados").
  - **Grade / Lista** na aba Livros (ícone no topo; preferência `books_list_view` no DataStore).
  - **Pinça** no `reader.js`: dois dedos mudam o tamanho (60%–250%, degraus de 5%), HUD central com o percentual; ao soltar grava `fontSize` em `BookPrefs` e `R.apply` restaura a âncora.
  - **Ajustes ao vivo:** a pinça rediagrama o texto a cada degrau (1 reflow por `requestAnimationFrame`, tamanho na var CSS `--r-fs`) mantendo uma âncora fixa (`liveAnchor`, liberada ao tocar/virar página); se um reflow passar de 50 ms, o resto do gesto vira escala visual do WebView (`pinchScale`) com reflow real ao parar/soltar. Sliders do painel chamam `BookReaderViewModel.previewPrefs` → `R.preview` (sem gravar) e só gravam no DataStore ao soltar (`appliedPrefs` igual evita 2º reflow); o painel fica translúcido enquanto arrasta e, se fechar com prévia não gravada, `endPreview` volta ao salvo.
  - **Dicionário Groq** (`GroqClient.explainTerm`, modelo com fallback): `reader.js` envia ~250 caracteres de contexto de cada lado; resposta vira o painel existente (classe gramatical + significado + tradução). Cache `reader_ai_cache` (Room v7, `MIGRATION_6_7`, LRU de 1.000) consultado antes da rede, inclusive offline. Sem Groq ou em falha, cai para o Google Tradutor.
  - **3.2 fechada** *(histórico; a fonte "nome do arquivo" saiu — ver abaixo)*: série/ordem vinham de três fontes com prioridade crescente — nome do arquivo (scan), OPF do EPUB (`calibre:series`/`series_index` ou `belongs-to-collection`/`group-position`, lido ao abrir o livro com o arquivo no aparelho, via `CoverRepository.applyEpubSeries`) e IA (`series_name`/`series_index` no prompt de metadados de livros). `series.sagaSource` (Room v8, `MIGRATION_7_8`): 0 = arquivo, 1 = OPF/IA, 2 = editado à mão. O sync não sobrescreve 1 nem 2. Edição manual: menu ⋮ da série de livro → "Editar série e ordem".
  - **Coleções pelos metadados** (`BookSagaResolver`, Room v10 `MIGRATION_9_10`: `series.sagaCheckedAt`): após cada "Atualizar" de Livros (status "Coleções X/Y") e no "Atualizar metadados" (refaz os conferidos), cada livro (série com 1 arquivo, `sagaSource = 0`) passa por: metadados do próprio arquivo em **todos os formatos** (`domain/model/EbookMeta`: EPUB = OPF; FB2 = `<sequence name number>`; PDF = XMP `calibre:series` + `dc:title/creator` ou Info `/Title /Author`; MOBI/AZW/AZW3/PRC = EXTH 100/503/104, sem campo de série; DJVU = nada) — lidos do aparelho ou do Drive por HTTP Range (só cabeçalho/fim, pausa 1,5 s, para no bloqueio) → IA em lote (`GroqQueue.detectSeries`, 15 livros por chamada, recebe título/autor lidos do arquivo, reaproveita nomes de saga já usados). Resultado = `sagaSource = 1` (sincroniza em `book_series_overrides`). **Sem fallback por nome de arquivo**: o scan zera sagas `sagaSource = 0` antigas (`SeriesDao.updateInfo`). Edição manual com nome vazio = avulso fixo (`sagaSource = 2`, nome nulo). Pasta com vários arquivos segue sendo uma série.
  - Pendente da Fase 3: a fila de Groq não pausa os workers de fundo (o dicionário chama a API direto); "Continuar Livro N (64%)" sem percentual; sagas e ordem ainda não são sincronizadas com o Supabase (3.3 "Sincronização").

- [x] **Plano de Correções — Fase 4: Testes e Segurança** *(build debug OK; 25 testes unitários OK; `.gitignore` atualizado — o projeto ainda não é um repositório git, então ele só passa a valer quando houver `git init`)*
  - `.gitignore` raiz: bloqueia `*.apk`, `*.aab`, `apk/`, `app-android/build/`, `app-android/app/build/`, `app-android/app/build/outputs/`, `app-android/app/release/`, `local.properties`, keystore e `.env` (já estavam). Os cabeçalhos de Room (`app-android/app/schemas/`) continuam versionados.
  - Testes unitários (JVM): `ProgressConflictTest` (LWW + desempate ≤ 60 s + reset), `CoverRankingTest` (PT-BR, placeholder, ISBN, limiar), `DriveTaskPolicyTest` (backoff, disjuntor, prioridade), `EbookMetaTest` (metadados MOBI/FB2/PDF; substituiu o `BookSeriesParserTest`), `EpubOpfTest` (Calibre, EPUB 3, DOCTYPE/XXE rejeitado).
  - O parser do OPF saiu de `CoverCache` (que usava `android.util.Xml`, não testável no JVM) para `domain/model/EpubOpf` (DOM com DOCTYPE desligado).
  - Seção 8: proteção de chaves via Edge Functions fica para quando houver distribuição do APK (uso pessoal hoje).

- [x] **Plano de Correções — Pendências fechadas** *(build debug OK; 33 testes unitários OK; falta testar em dispositivo)*
  - **SQL único** `supabase/aplicar_todas_migrations.sql` (20261130 → 20261205, idempotente, numa transação; `alter policy` trocado por drop/create). Nova migração `20261205_book_series_overrides.sql`.
  - **Web**: favoritos usam tombstone (`deleted_at` + `updated_at`) como o Android; `syncCollection` remove o que foi apagado em outro aparelho. Sem as colunas novas, volta ao comportamento antigo.
  - **Fase 1**: `reading_history`/`reading_days` já eram LWW por aparelho+dia (id `dia|item|aparelho`, soma no calendário); nada a mudar.
  - **Fase 2**: disjuntor e "Pausar" persistem no DataStore; `CoverQueueWorker` (WorkManager, `SyncScheduler.scheduleCoverQueue`) retoma a fila quando backoff/pausa vencem, mesmo com o app fechado (`CoverRepository.resumeQueue`).
  - **Fase 3**: dicionário Groq é P0 (`GroqQueue.interactive` faz o lote de sinopses esperar); "Continuar Livro N (64%)" e status "Lendo · X%" (`ProgressDao.observePercentBySeries`); saga/ordem sincronizada em `book_series_overrides` (Room v9, `MIGRATION_8_9`: `series.sagaDirty/sagaUpdatedAt`; pull completo + push LWW no `SyncRepository`).
  - **Seção 8**: troca obrigatória de senha temporária (`must_change_password` → `RootState.MustChangePassword` → `ChangePasswordScreen`, só online); `ComicInfo.xml` (`domain/model/ComicInfo`, DOM sem DOCTYPE) entra na cascata de metadados antes da Groq para HQs locais/baixadas; logos de editoras em `assets/publishers/` (`PublisherLogos`, mesmo mapa do Web; Dark Horse só tem SVG e fica com monograma); páginas duplas com zoom > 2x recarregam em 2x a largura da tela fora do cache (`PageLoader.loadHiRes`) e descartam ao tirar o zoom.
  - Ainda fora: `SCAN_FOLDER`/`FETCH_AI_METADATA` seguem nos fluxos próprios (sync da biblioteca no WorkManager e `GroqQueue`), não na `drive_task_queue`; detecção de placeholder de capa continua textual (sem checar dimensão da imagem).

---

## 6. Regras de Trabalho para o Claude Code (Economia de Contexto)
- **Trabalhe uma fase por vez.** Não avance para a próxima fase sem confirmar que o build passou.
- **Não varra o repositório React antigo inteiro.** Consulte apenas arquivos específicos quando precisar conferir o schema do Supabase, endpoints do Drive ou prompts.
- **Mantenha logs enxutos.** Ao rodar builds Gradle, foque apenas nas mensagens de erro relevantes.
- **Ao finalizar cada fase**, marque os checkboxes na Seção 5 deste `CLAUDE.md` e liste brevemente o que foi criado para permitir `/clear` seguro antes da próxima sessão.