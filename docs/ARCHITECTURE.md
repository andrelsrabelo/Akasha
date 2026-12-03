# ARCHITECTURE.md — Arquitetura do Akasha (Android nativo)

Documento de referência técnica do app Android nativo (`app-android/`, pacote `com.app.leitor`;
nome exibido no aparelho: **Akasha**, definido em `res/values/strings.xml`).
Descreve **como o código está organizado hoje**: pastas, responsabilidades de cada arquivo, ligações
entre eles, fluxos principais e onde mora cada funcionalidade.

> Conceito e lista de funcionalidades do ponto de vista de quem usa: [`FEATURES.md`](FEATURES.md).
> Regras de engenharia e roadmap de fases: [`CLAUDE.md`](CLAUDE.md).

---

## 1. Visão geral

O Akasha é um leitor pessoal de **HQs & Mangás** e **Livros** com arquitetura
**Local-First + Supabase**:

| Camada | Papel |
|---|---|
| **Room + DataStore** (no aparelho) | Fonte de verdade da UI. Tudo abre na hora e funciona offline. |
| **Supabase** (nuvem) | Fonte de verdade entre aparelhos (Android ↔ Web/PC): login, pastas, metadados/sinopses, progresso, anotações, coleção. |
| **Google Drive / pasta local (SAF)** | Onde ficam os arquivos pesados (CBZ, CBR, PDF, EPUB, MOBI…). Nunca são copiados em claro para o armazenamento permanente. |
| **Groq** (IA) | Gera sinopses/metadados só quando não existem no Room nem no Supabase. |
| **Apple Books / Google Books / Open Library** | Busca de capas na internet. |
| **Google Tradutor (endpoint público)** | Significado e tradução de trechos no leitor de livros. |

Padrão: **Clean-ish Architecture + MVVM com fluxo unidirecional** (`StateFlow` nos ViewModels,
Compose observando com `collectAsStateWithLifecycle`). Injeção de dependências com **Hilt**.

---

## 2. Repositório

```text
Alexandria/
├── app-android/            ← APP ANDROID NATIVO (este documento)
├── supabase/
│   ├── migrations/                    ← SQL por etapa (compartilhado com o app Web)
│   ├── aplicar_todas_migrations.sql   ← todas as migrations num script só (idempotente)
│   └── schema.sql                     ← schema original do app Web (as migrations completam)
├── docs/                   ← ARCHITECTURE.md (este), FEATURES.md, PLANO-DE-CORRECOES.md
├── design/
│   ├── marca/              ← ícone e logo do app (fundo claro/escuro)
│   ├── editoras/           ← logos originais das editoras (os do app ficam em app-android/…/assets/publishers)
│   └── stitch/             ← telas de referência do redesign (Stitch)
├── src/, public/, index.html, vite.config.ts, package.json   ← app Web/PC original (React + Vite)
├── android/, capacitor.config.ts                              ← empacotamento Capacitor do app Web (legado)
├── dist/                   ← build do app Web (não colocar APKs aqui)
├── apk/                    ← APKs antigos (Akasha-debug/release, Alexandria-capacitor); os novos ficam em app-android/apk/
├── .env                    ← chaves (lidas também pelo Gradle do app nativo)
└── CLAUDE.md · README.md
```

O app Web (`src/`) é a versão original; o nativo compartilha com ele as **tabelas do Supabase**,
o **slug das séries** (`normalizeSeriesSlug`) e a **chave dos itens** (`file_id` do Drive ou
`local:{slug}:{arquivo}`), então progresso e coleção valem nos dois.

---

## 3. Build, chaves e assinatura

```text
app-android/
├── settings.gradle.kts, build.gradle.kts, gradle.properties
├── gradle/libs.versions.toml     ← versões (Compose BOM, Room, Hilt, supabase-kt, OkHttp, Coil 3,
│                                   commons-compress, MuPDF fitz 1.28, junrar, DjVuLibre, WorkManager)
├── app/build.gradle.kts          ← lê o ../.env e o local.properties e gera BuildConfig
├── app/proguard-rules.pro        ← regras do R8 (release com minify + shrinkResources)
├── app/schemas/…/{1..9}.json     ← schemas exportados do Room (migrações)
├── keystore/, keystore.properties ← assinatura do release (fora do versionamento)
└── apk/                          ← APKs gerados para teste (cópia do release)
```

**`BuildConfig` gerado a partir do `.env`** (aceita com ou sem prefixo `VITE_`):

| Campo | Variável no `.env` | Uso |
|---|---|---|
| `SUPABASE_URL`, `SUPABASE_ANON_KEY` | `SUPABASE_URL` / `VITE_SUPABASE_URL`… | `AppModule.provideSupabase` |
| `GDRIVE_API_KEY` | `GDRIVE_API_KEY` / `VITE_GDRIVE_API_KEY` | `DriveApi` (listar e baixar) |
| `GROQ_API_KEY` | `GROQ_API_KEY` / `VITE_GROQ_API_KEY` | `GroqClient` |
| `GOOGLE_BOOKS_API_KEY` | `GOOGLE_BOOKS_API_KEY` | `OnlineCoverSearch` (sem ela a cota anônima do Google Books estoura) |

Comandos: `./gradlew assembleDebug` · `./gradlew assembleRelease` (assina com `keystore.properties`;
sem ele, usa a chave de debug) · testes JVM: `./gradlew testDebugUnitTest`.
ABIs empacotadas: `arm64-v8a` e `armeabi-v7a` (MuPDF/DjVu trazem libs nativas).

---

## 4. Estrutura de pastas do código (`app/src/main`)

```text
app/src/main/
├── AndroidManifest.xml                 ← MainActivity singleTask + configChanges; WorkManager manual; serviço foreground dataSync
├── assets/reader/reader.js             ← motor do leitor de livros que roda dentro do WebView
├── res/                                ← ícones, tema XML (Theme.Akasha), values-night
└── java/com/app/leitor/
    ├── LeitorApp.kt                    ← Application (Hilt + WorkManager); agenda sync 12h e retoma downloads
    ├── MainActivity.kt                 ← única Activity; edge-to-edge; AkashaTheme { AppRoot() }
    ├── di/
    │   └── AppModule.kt                ← Room (+ MIGRATION_1_2), OkHttp, DAOs, SupabaseClient (Auth + Postgrest)
    ├── domain/model/
    │   ├── AuthState.kt                ← Loading | Unauthenticated | Authenticated(email, offline)
    │   └── LibraryScan.kt              ← ScannedFile, TreeNode, formatos suportados, normalizeSeriesSlug,
    │                                     buildLocalItemKey, extractDriveFolderId, NaturalOrder, walkLibraryTree
    ├── data/
    │   ├── local/
    │   │   ├── datastore/
    │   │   │   ├── AppPreferences.kt   ← DataStore "app_prefs": pastas, módulo ativo, modo de leitura (HQ),
    │   │   │   │                         brilho, Wi‑Fi only, cursores de sync, BookPrefs (JSON)
    │   │   │   └── BookPrefs.kt        ← modelo das preferências do leitor de livros (fontes, temas, presets…)
    │   │   ├── db/
    │   │   │   ├── AppDatabase.kt      ← Room v2 + MIGRATION_1_2
    │   │   │   ├── dao/Daos.kt         ← SeriesDao, EditionDao, ProgressDao, AnnotationDao, MetadataDao,
    │   │   │   │                         DownloadDao + projeções (RecentRead, SeriesOverview, DownloadItem…)
    │   │   │   └── entity/Entities.kt  ← SeriesEntity, EditionEntity, ReadingProgressEntity, AnnotationEntity,
    │   │   │                             SeriesMetadataEntity, DownloadEntity, LibraryKind, AnnotationKind
    │   │   └── storage/
    │   │       ├── ChunkedEncryptedStorage.kt ← downloads offline em partes AES-GCM + EncryptedChunkChannel
    │   │       ├── CoverCache.kt              ← capas em filesDir/covers (WebP 480px): web, URL, 1ª página
    │   │       └── LocalFolderSource.kt       ← varredura de pasta local via SAF
    │   ├── reader/
    │   │   ├── PageSource.kt           ← interface PageSource + Zip/Rar/MuPdf/Djvu PageSource, decodeSampled
    │   │   ├── PageSourceFactory.kt    ← ReaderOrigin (File/Pfd/Encrypted), Formats, escolha do motor, openDocument
    │   │   ├── PageLoader.kt           ← LRU de bitmaps por bytes + prefetch (n+1, n+2, n-1)
    │   │   ├── ReaderFileProvider.kt   ← resolve a origem dos bytes: offline cripto > SAF > Drive (cache)
    │   │   └── epub/                   ← LEITOR DE LIVROS (texto refluível)
    │   │       ├── ReflowBook.kt       ← base: índice de texto, progresso, busca, títulos de capítulo
    │   │       ├── EpubBook.kt         ← EPUB: container/OPF/spine/sumário (nav + NCX), BookLocator, utilitários
    │   │       ├── MuPdfBook.kt        ← MOBI/AZW3/PRC/FB2 convertidos em HTML via MuPDF (cache em disco)
    │   │       ├── BookServer.kt       ← "servidor" https://book.local para o WebView (capítulos, assets, fontes)
    │   │       └── FontManager.kt      ← fontes do Google Fonts/OpenDyslexic baixadas sob demanda
    │   ├── remote/
    │   │   ├── drive/DriveApi.kt       ← Drive v3 por API key: validar pasta, listar, baixar, ler trecho (Range)
    │   │   ├── drive/DriveRangeOrigin.kt ← ReaderOrigin remoto por HTTP Range (capas sem baixar o arquivo)
    │   │   ├── groq/GroqClient.kt      ← GroqClient (modelos com troca automática) + GroqQueue (fila/backoff)
    │   │   ├── covers/OnlineCoverSearch.kt ← Apple Books + Google Books + Open Library
    │   │   └── lookup/LookupRepository.kt  ← significado/tradução (Google) + URLs de fallback
    │   ├── repository/
    │   │   ├── AuthRepository.kt       ← login/logout Supabase, estado offline
    │   │   ├── SettingsRepository.kt   ← pastas ↔ user_settings (Supabase)
    │   │   ├── SyncRepository.kt       ← progresso, anotações e coleção ↔ Supabase (push/pull LWW)
    │   │   ├── HistorySync.kt          ← calendário (reading_history, reading_days) ↔ Supabase (push/pull LWW)
    │   │   ├── ReadingHistoryRepository.kt ← tempo de leitura, leituras (início/fim), "Resetar leitura"
    │   │   ├── MetadataRepository.kt   ← cascata Room → Supabase → Groq de sinopses/metadados
    │   │   ├── CoverRepository.kt      ← backfill de capas, busca online, seletor manual, 1ª página
    │   │   └── DownloadRepository.kt   ← fila de downloads (Room), uso de disco, limpar cache
    │   └── sync/
    │       └── LibrarySyncManager.kt   ← sync incremental da biblioteca (Drive/SAF → Room) + capas
    ├── workers/
    │   ├── SyncWorker.kt               ← SyncWorker (biblioteca), ReadingSyncWorker (leitura), SyncScheduler
    │   └── DownloadWorker.kt           ← consome a fila: 1 download por vez, streaming cifrado, foreground
    └── ui/
        ├── AppRoot.kt                  ← escolhe a tela raiz pelo RootState
        ├── AppViewModel.kt             ← hidratação: sessão + DataStore (+ Supabase) → RootState
        ├── theme/Theme.kt              ← AkashaTheme (Material 3 escuro)
        ├── components/
        │   ├── Components.kt           ← shimmer, SkeletonBox/Grid/Rows, EmptyState
        │   └── DesignKit.kt            ← CardSurface, Pill, SectionHeader, StackTopBar, IconTile, PublisherMonogram
        ├── navigation/MainScreen.kt    ← NavHost + barra inferior + transições
        └── screens/
            ├── splash/                 ← OpeningSplash (animação da marca) · SplashScreen (hidratação)
            ├── login/                  ← LoginScreen + LoginViewModel
            ├── module/ModuleSelectScreen.kt ← escolha HQs & Mangás × Livros
            ├── folders/                ← FolderSetupScreen + FolderSetupViewModel (Drive por link ou pasta local)
            ├── home/                   ← HomeScreen + HomeViewModel (Início)
            ├── series/                 ← SeriesScreen (grade), SeriesDetailScreen, SeriesViewModel(s), CoverPickerSheet
            ├── explore/ExploreScreen.kt ← editoras e página da editora (VM no mesmo arquivo)
            ├── collection/CollectionScreen.kt ← favoritos (VM no mesmo arquivo)
            ├── calendar/                ← ReadingCalendarScreen + ReadingCalendarViewModel (calendário de leituras)
            ├── downloads/DownloadsScreen.kt   ← fila, salvos e armazenamento (VM no mesmo arquivo)
            ├── profile/ProfileScreen.kt       ← perfil, pastas, capas, metadados, preferências (VM no mesmo arquivo)
            ├── Placeholder.kt
            └── reader/
                ├── ReaderTabScreen.kt  ← aba "Leitor" (continuar lendo)
                ├── ReaderScreen.kt     ← leitor de PÁGINAS (HQ/PDF/DJVU) + despacho para o leitor de livros
                ├── ReaderPages.kt      ← PagerReader (LTR/RTL), WebtoonReader, ZoomablePage
                ├── ReaderViewModel.kt  ← abre PageSource, progresso por página, marcadores/notas por página
                └── book/               ← LEITOR DE LIVROS
                    ├── BookReaderScreen.kt   ← tela, controles, rodapé, imersivo/brilho/orientação
                    ├── BookReaderViewModel.kt ← estado do livro, ponte JS, progresso, anotações, busca, consulta
                    ├── BookWebView.kt        ← WebView + menu de seleção (Destacar/Nota/Significado/Traduzir) + teclas
                    ├── BookSettingsSheet.kt  ← ajustes: Texto, Tema, Layout, Controles
                    └── BookPanels.kt         ← sumário/marcadores/destaques, busca, nota, destaque, dicionário
```

Testes (`app/src/test/java/com/app/leitor/`):

| Arquivo | O que verifica |
|---|---|
| `RangeCoverCostOfflineTest.kt` | Capa de CBZ grande por HTTP Range simulado custa ≤ 6 requisições (antes ~1 por página). |
| `DriveCoverProbeTest.kt`, `OnlineCoverProbeTest.kt` | Testes manuais com rede real (só rodam com variáveis de ambiente). **Usar com moderação**: muitas requisições ao Drive fazem o Google bloquear o IP. |

---

## 5. Camadas e dependências

```text
             ┌──────────────────────────── UI (Compose) ────────────────────────────┐
             │  AppRoot · MainScreen · *Screen  ──observa──▶  *ViewModel (Hilt)      │
             └──────────────────────────────────┬───────────────────────────────────┘
                                                │ chama
             ┌──────────────────────── Repositórios / gerenciadores ─────────────────┐
             │ AuthRepository · SettingsRepository · SyncRepository · MetadataRepo  │
             │ CoverRepository · DownloadRepository · LibrarySyncManager            │
             │ ReaderFileProvider · FontManager · LookupRepository                  │
             └───────┬───────────────────────┬────────────────────────┬────────────┘
                     │                       │                        │
      ┌──────────────▼─────────┐  ┌──────────▼──────────┐  ┌──────────▼───────────────┐
      │ Local                  │  │ Remoto              │  │ Motores de leitura       │
      │ Room (DAOs)            │  │ SupabaseClient      │  │ PageSourceFactory        │
      │ AppPreferences         │  │ DriveApi            │  │  (Zip/Rar/MuPdf/Djvu)    │
      │ ChunkedEncryptedStorage│  │ GroqClient/Queue    │  │ EpubBook / MuPdfBook     │
      │ CoverCache             │  │ OnlineCoverSearch   │  │ BookServer + reader.js   │
      │ LocalFolderSource      │  │ DriveRangeOrigin    │  │                          │
      └────────────────────────┘  └─────────────────────┘  └──────────────────────────┘
                     ▲
      Workers (WorkManager): SyncWorker · ReadingSyncWorker · DownloadWorker  (agendados pelo SyncScheduler)
```

Regras de dependência:

- **UI só fala com ViewModels**; ViewModels falam com repositórios, DAOs e `AppPreferences`.
- **Toda escrita de usuário vai primeiro ao Room/DataStore** (marcando `isDirty`/`settingsDirty`) e
  depois o `SyncScheduler` agenda o envio ao Supabase.
- **Nenhum componente de capa chama a Groq** (capas e metadados são desacoplados).
- Os motores de leitura recebem uma **`ReaderOrigin`** (canal com acesso aleatório) e não sabem se os bytes
  vêm do Drive, do SAF ou das partes criptografadas.

---

## 6. Inicialização e navegação

### 6.1 Hidratação (`AppViewModel` → `AppRoot`)

```text
MainActivity → AkashaTheme → AppRoot
  OpeningSplash (animação, 1x por processo)
  AppViewModel.state (RootState):
    Hydrating ............ SplashScreen         (lendo sessão do supabase-kt + DataStore)
    SignedOut ............ LoginScreen
    ChooseModule ......... ModuleSelectScreen   (HQs & Mangás × Livros; sem rede)
    NeedsOnboarding ...... FolderSetupScreen    (só se não há pasta no DataStore NEM no user_settings)
    SignedIn(module) ..... MainScreen           (key(module): trocar de módulo recria a navegação)
```

Pasta salva localmente ⇒ entra direto, sem rede. Aparelho novo ⇒ consulta `user_settings` no
Supabase (timeout 6 s) antes de pedir a pasta. Ao entrar: `syncReadingNow()` (e `syncNow()` se houver
pasta pendente de envio).

### 6.2 Rotas (`ui/navigation/MainScreen.kt`)

| Rota | Tela | Observação |
|---|---|---|
| `home` | `HomeScreen` | aba Início |
| `series` · `series/{slug}` | `SeriesScreen` · `SeriesDetailScreen` | aba Séries / detalhes |
| `explore` · `explore/{publisher}` | `ExploreScreen` | aba Explorar / página da editora |
| `collection` | `CollectionScreen` | aba Coleção (favoritos) |
| `reader` | `ReaderTabScreen` | aba Leitor (continuar lendo) |
| `read/{fileId}` | `ReaderScreen` → (`BookReaderScreen` se livro refluível) | esconde a barra inferior |
| `profile` · `downloads` · `folders` | `ProfileScreen` · `DownloadsScreen` · `FolderSetupScreen` | empilhadas (acesso pelo avatar) |
| `calendar` | `ReadingCalendarScreen` | empilhada (menu do avatar, card "Últimos 7 dias" do Início, Perfil) |

Gesto de voltar: fecha folhas/leitor → volta a rota → só minimiza na raiz (`Início`).

---

## 7. Persistência local

### 7.1 Room (`alexandria.db`, versão 3)

| Tabela | Entidade | Conteúdo |
|---|---|---|
| `series` | `SeriesEntity` | slug, título, editora, `libraryKind` (comics/books), capa, coleção, `isDirty` |
| `editions` | `EditionEntity` | `fileId` (Drive id ou `local:…`), `sourceUri` (SAF), série, título, formato, ordem, tamanho, capa |
| `reading_progress` | `ReadingProgressEntity` | página atual/total, concluída, `updatedAt` UTC, `isDirty`, **`locator`** (posição exata no livro, só local) |
| `annotations` | `AnnotationEntity` | página, nota, marcador, tombstone `isDeleted`, `isDirty`, **`kind`/`locator`/`quote`/`color`** (livros) |
| `series_metadata` | `SeriesMetadataEntity` | título limpo, autores, sinopse, período, status, gêneros, `isDirty` |
| `downloads` | `DownloadEntity` | fila FIFO: status, bytes, partes |
| `reading_history` | `ReadingHistoryEntity` | cada leitura de uma edição: início, fim (null = em andamento), tempo ativo; tombstone `isDeleted` |
| `reading_days` | `ReadingDayEntity` | tempo e páginas por dia, edição e aparelho (id = dia + fileId + aparelho) |

Migrações (`AppDatabase.kt`): `MIGRATION_2_3` cria `reading_history` e `reading_days`; `MIGRATION_1_2` adiciona `reading_progress.locator` e
`annotations.kind/locator/quote/color`.

### 7.2 DataStore (`app_prefs`, `AppPreferences.kt`)

Pastas por módulo (`comics_*`, `books_*`: tipo, URL/id do Drive ou URI local), `active_module`,
`reading_mode` (HQ: LTR/RTL/Webtoon), `reader_brightness`, `reader_font_scale` (legado),
`download_wifi_only`, `onboarding_done`, `settings_dirty`, `cursor_{progress,annotations,…}` e
`book_reader_prefs` (JSON de `BookPrefs`).

### 7.3 Arquivos no aparelho

```text
filesDir/
├── covers/{file_id|web_*}.webp        ← capas (CoverCache)
├── downloads/{file_id}/manifest.json  ← downloads offline (ChunkedEncryptedStorage)
│                       part_NNN.enc   ← [IV 12B][AES-256-GCM], 2 MB cada, AAD = file_id + índice
└── fonts/{fonte}/faces.css + arquivos ← fontes do leitor de livros (FontManager)
cacheDir/
├── reader/                            ← cópias temporárias do Drive/SAF para o leitor de páginas (mantém 3)
└── books/{file_id}/c{N}.html, i*.jpg  ← conversões MOBI/AZW3/FB2 (MuPdfBook, mantém 3 livros)
```

Chave AES no **Android Keystore** (`alexandria_download_key`). Nada de arquivo inteiro em RAM nem em claro.

---

## 8. Supabase

| Tabela | Lida/escrita por | Uso |
|---|---|---|
| `user_settings` | `SettingsRepository` | pastas de HQs e Livros (só Drive; pasta local é por aparelho) |
| `reading_progress` | `SyncRepository` | progresso (compartilhado com o Web) |
| `user_collection` | `SyncRepository` | coleção/favoritos (compartilhado com o Web) |
| `reading_annotations` | `SyncRepository` | marcadores, notas e destaques (Android) |
| `series_metadata` | `MetadataRepository` | sinopses/metadados gerados pela Groq |
| `reading_history` · `reading_days` | `HistorySync` | calendário de leituras (Android) |

Migrações em `supabase/migrations/` (aplicar no painel do Supabase):
`20261130_user_settings_books_folder.sql` · `20261130_reading_annotations.sql` ·
`20261201_reading_annotations_highlights.sql` · `20261202_reading_calendar.sql`.

Conflitos: **Last-Write-Wins** por `updated_at` (UTC). Pull incremental com cursor salvo no DataStore.

---

## 9. Fluxos principais

### 9.1 Sincronização da biblioteca
`SyncScheduler.syncNow()` (botão Atualizar) / periódico 12 h → **`SyncWorker`** →
`SettingsRepository.pushIfDirty()` → **`LibrarySyncManager.syncAll()`**:
1. Para o módulo ativo, varre a origem: `DriveApi.scan()` ou `LocalFolderSource.scan()` → `walkLibraryTree()`
   (`Editora > Série > Edições` ou `Série > Edições`; arquivo solto vira série própria).
2. Compara com o Room: insere só novos, remove ausentes (preserva coleção, metadados, capas e progresso).
3. `CoverRepository.backfill(kind)` para séries sem capa.

### 9.2 Sincronização de leitura
Tela grava no Room (`isDirty = true`) → `SyncScheduler.syncReadingSoon()` (debounce 3 s, exige rede,
persiste após reinício) → **`ReadingSyncWorker`** → `SyncRepository.syncAll()`: push/pull de progresso,
anotações e coleção + `MetadataRepository.pushDirty()`. Cada etapa é independente (uma tabela faltando
não bloqueia as outras).

### 9.3 Downloads offline
`DownloadRepository.enqueue()` (Room FIFO) → `SyncScheduler.enqueueDownloads()` (trabalho único
`APPEND_OR_REPLACE`, Wi‑Fi opcional) → **`DownloadWorker`** (foreground com notificação): `DriveApi.openMedia`
→ buffer de 2 MB → `ChunkedEncryptedStorage.writePart` → manifest por último. Retoma por HTTP Range;
sem espaço mantém as partes e marca falha.

### 9.4 Metadados e sinopses
`SeriesDetailViewModel` → `MetadataRepository.ensure(slug)`: **Room → Supabase (`series_metadata`) → Groq**.
`GroqQueue`: 1 pedido por vez, intervalo mínimo 2,5 s, backoff exponencial em 429 (respeita `retry-after`,
até 5 tentativas). `GroqClient` troca de modelo se a Groq aposentar o atual (`openai/gpt-oss-20b` primeiro).
Resultado salvo no Room na hora e enviado ao Supabase. Erros viram mensagens amigáveis (`MetaState`).

### 9.5 Capas
**Automático** (`CoverRepository.backfill`, uma série por vez, pausa de 1,5 s entre leituras do Drive):
- Livros: internet (`OnlineCoverSearch.find`: Apple Books → Google Books → Open Library, pelos
  metadados ou nome da pasta) → 1ª página do arquivo.
- HQs: 1ª imagem do arquivo → internet.
  - Arquivo do Drive: **`DriveRangeOrigin`** lê só trechos (HTTP Range) — ZIP aberto com
    `setIgnoreLocalFileHeader(true)` (só o diretório central), blocos alinhados de 64 KB e últimos 256 KB numa leitura.
  - Se o Google bloquear (`DriveBlockedException`: 429 ou página "Sorry..."), para de ler o Drive na rodada
    e não usa capa da internet no lugar.
- Saída: `CoverCache` grava WebP de 480 px em `filesDir/covers`.

**Sem requisição extra** (como o app Web): ao abrir uma HQ no leitor (`ReaderViewModel.saveCoverIfMissing`) e ao concluir um download (`DownloadWorker`), a 1ª página vira a capa se ainda não houver uma. As CBZ do Drive não têm miniatura (`thumbnailLink`).

**Manual** (`SeriesDetailScreen` → ícone/ toque na capa → `CoverPickerSheet`):
`SeriesDetailViewModel.openCoverPicker()` → `CoverRepository.defaultQuery()` → `OnlineCoverSearch.search()`
(3 fontes em paralelo) → grade para escolher → `applyCandidate()`; ou `useFileCover()` (1ª página).

### 9.6 Leitor de páginas (HQ, mangá, PDF, DJVU)
`ReaderViewModel.open()` → `ReaderFileProvider.open()` escolhe a origem:
1. download offline completo → `EncryptedOrigin` (`EncryptedChunkChannel` descriptografa só as partes lidas);
2. pasta local → `PfdOrigin` (SAF, sem cópia; cópia em streaming se o provedor não permitir acesso aleatório);
3. Drive → baixa em streaming para `cacheDir/reader` (mantém 3).

→ `PageSourceFactory` (detecta pelo conteúdo: ZIP/RAR/PDF) → `ZipPageSource` (commons-compress),
`RarPageSource` (junrar, RAR4), `MuPdfPageSource` (PDF), `DjvuPageSource` → `PageLoader` (LRU + prefetch)
→ `ReaderPages` (`PagerReader` LTR/RTL, `WebtoonReader`, `ZoomablePage` com pinça e duplo toque).
Progresso salvo no Room a cada página; concluída com ≥ 98 %.

### 9.7 Leitor de livros (EPUB, MOBI, AZW/AZW3, PRC, FB2)

```text
ReaderViewModel: formato ∈ Formats.REFLOW_BOOKS → ReaderUi.Book → ReaderScreen mostra BookReaderScreen
BookReaderViewModel.open()
  ReaderFileProvider.openWith(edição) { origem →
      EPUB  → EpubBook.open(origem)            (ZIP sob demanda; HTML original do livro)
      outros→ MuPdfBook.open(origem, …)        (MuPDF diagrama em páginas altas; StructuredTextWalker → HTML)
  }
  book.indexText()  → texto puro por capítulo (busca, progresso, páginas virtuais de ~1500 caracteres)
  BookServer(book, FontManager, assets)
BookPage (BookWebView) ⇄ https://book.local/…
  /epub/{capítulo}?v=N  → HTML do capítulo + <script config.js> + <script reader.js> injetados
  /epub/{recurso}       → CSS/imagens do livro          /app/*  → assets/reader/*     /fonts/* → FontManager
  qualquer outro host   → bloqueado (leitura offline e privada)
reader.js (no WebView)
  colunas CSS (1 ou 2) ou rolagem · altura em px (--r-h) · tema/tipografia por CSS sem recarregar
  posições = deslocamento de caracteres do <body> · destaques <mark> · busca sem acento · seleção
  toques/gestos/puxar no fim do capítulo → Android.post(tipo, json) → BookReaderViewModel.onBridge
```

- **Posição**: `BookLocator(capítulo, offset, end)` em JSON. O Room guarda o `locator` exato; o Supabase
  recebe página virtual/total (compatível com o Web). Se o total mudou ou veio do pull, retoma pela proporção.
- **XHTML inválido**: se o capítulo não sinaliza `ready` em 4 s, recarrega servido como `text/html`.
- **WebView**: `LayoutParams` MATCH_PARENT e altura das colunas em px — com `WRAP_CONTENT`/`100vh` o Android
  mostrava uma linha por página.
- **Menu de seleção**: `BookWebView.startActionMode` embrulha o callback do sistema e acrescenta
  Destacar/Nota/Significado/Traduzir; ao tocar, chama `R.selection()` no JS.
- **Teclas**: volume (opcional), setas, Page Up/Down e espaço → `R.turn(±1)`.

### 9.8 Calendário de leituras e "Resetar leitura"
Leitores chamam `ReadingHistoryRepository`: `begin()` ao abrir/voltar ao app, `onActivity(fileId, páginasAvançadas, concluída)` a cada página salva e `end()`/`endAsync()` ao sair ou ir para segundo plano. O tempo entre dois avisos conta como leitura (pausas acima de 5 min não). Cada edição tem no máximo uma leitura aberta em `reading_history`; ao concluir (≥ 98 %), ganha `finishedAt`; virar página depois de concluída abre uma releitura. Tempo/páginas do dia vão para `reading_days` (id por aparelho, então dois aparelhos somam). `ReadingCalendarViewModel` monta estatísticas do ano (concluídos, tempo, dias com leitura, sequência atual/recorde, média de dias por leitura, páginas, mais rápida), barras por mês, mês dia a dia (intensidade = tempo, ponto verde = concluiu) e listas "Lendo agora" / "Concluídos no ano"; datas editáveis e remoção (`updateDates`/`deleteEntry`).

"Resetar leitura" (`resetProgress`): progresso volta a página 1, não concluída, `locator` nulo (LWW no `reading_progress`, compatível com o Web) e a leitura em andamento vira tombstone; concluídas ficam no calendário. A UI trata "página 1 e não concluída" como não iniciada (`ReadingProgressEntity.isStarted`; `observeRecentReads` filtra). Acesso: menu ⋮ da edição e da série em `SeriesDetailScreen` e menu do leitor de HQ.

### 9.9 Dicionário e tradução
Seleção → `BookReaderViewModel.startLookup()` → `LookupRepository.lookup()` (só online; fila serial com
700 ms entre chamadas; 429 → `RateLimited`) → `LookupSheet`. "Salvar como nota" cria um destaque azul com
o texto; fallback abre Google/Google Tradutor no navegador.

---

## 10. Onde está cada funcionalidade

| Funcionalidade | Arquivos principais |
|---|---|
| Login e sessão persistente / modo offline | `AuthRepository`, `AppModule.provideSupabase`, `LoginScreen/ViewModel` |
| Splash, hidratação, sem reset para onboarding | `AppViewModel`, `AppRoot`, `SplashScreen`, `OpeningSplash` |
| Módulos HQs × Livros | `ModuleSelectScreen`, `AppPreferences.activeModule`, filtros `libraryKind` nos DAOs, `HomeViewModel.switchModule` |
| Configurar pastas (Drive/local) | `FolderSetupScreen/ViewModel`, `DriveApi.validateFolder`, `LocalFolderSource`, `SettingsRepository` |
| Varredura e atualização da biblioteca | `LibrarySyncManager`, `SyncWorker`, `LibraryScan.walkLibraryTree` |
| Início (continuar lendo, destaque, editoras, mais lidas, atividade) | `HomeScreen`, `HomeViewModel`, `Daos` (projeções) |
| Séries (grade) e detalhes | `SeriesScreen`, `SeriesDetailScreen`, `SeriesViewModel.kt` |
| Explorar editoras | `ExploreScreen.kt` |
| Coleção (favoritos) | `CollectionScreen.kt`, `SeriesDao.setCollection`, `SyncRepository` (`user_collection`) |
| Sinopses/metadados IA | `MetadataRepository`, `GroqClient.kt` |
| Capas automáticas | `CoverRepository.backfill`, `CoverCache`, `DriveRangeOrigin`, `OnlineCoverSearch.find` |
| Seletor manual de capa | `CoverPickerSheet`, `SeriesDetailViewModel` (`coverPicker`), `CoverRepository.searchCandidates/applyCandidate/useFileCover` |
| Downloads offline cifrados | `DownloadRepository`, `DownloadWorker`, `ChunkedEncryptedStorage`, `DownloadsScreen` |
| Leitor de HQ (LTR/RTL/Webtoon, zoom) | `ReaderScreen`, `ReaderPages`, `ReaderViewModel`, `PageSource*`, `PageLoader` |
| Leitor de livros (abertura e motor) | `BookReaderViewModel`, `EpubBook`, `MuPdfBook`, `ReflowBook`, `BookServer`, `reader.js` |
| Tipografia, temas, presets, layout, controles | `BookPrefs`, `BookSettingsSheet`, `BookReaderViewModel.settingsJson`, `reader.js css()` |
| Fontes baixáveis | `FontManager`, `BookFont` |
| Paginação × rolagem contínua | `reader.js` (`layout`, `R.turn`, puxar no fim), chip no `BookReaderScreen` |
| Destaques, notas, marcadores (livros) | `BookWebView` (menu), `BookReaderViewModel` (`addHighlight`, `toggleBookmark`), `BookPanels` (`ContentsSheet`, `HighlightSheet`), `reader.js R.setHighlights` |
| Busca no livro | `ReflowBook.search`, `SearchSheet`, `reader.js R.find` |
| Sumário | `EpubBook.parseNav/parseNcx`, `MuPdfBook.loadToc`, `ContentsSheet` |
| Significado e tradução | `LookupRepository`, `LookupSheet`, `BookReaderViewModel.startLookup` |
| Brilho, tela ligada, imersivo, orientação | `BookReaderScreen` / `ReaderScreen` (efeitos de janela) |
| Progresso e anotações sincronizados | `SyncRepository`, `ReadingSyncWorker`, `SyncScheduler.syncReadingSoon` |
| Perfil (estatísticas, pastas, capas, metadados, preferências, sair) | `ProfileScreen.kt` |
| Uso de disco e limpar cache | `DownloadRepository.usage/clearCache`, `DownloadsScreen`, `ProfileScreen` |
| Calendário de leituras | `ReadingHistoryRepository`, `HistorySync`, `ReadingCalendarScreen/ViewModel`, `HistoryDao`, `ReadingDayDao` |
| Resetar leitura | `ReadingHistoryRepository.resetProgress`, `SeriesDetailViewModel.resetEdition/resetSeries`, `ReaderViewModel.resetReading` |

---

## 11. Decisões e armadilhas conhecidas

- **OOM**: nunca carregar arquivo inteiro na RAM nem Base64. Imagens decodificadas com downsample;
  entradas de ZIP lidas uma por vez; PDF/MOBI pelo MuPDF sobre canal.
- **Drive e bloqueio anti-robô**: ler muitos trechos pequenos do Drive faz o Google responder 403 com a
  página "Sorry..." para o IP. Manter o número de requisições baixo (ZIP sem ler cabeçalhos locais,
  blocos alinhados) e parar ao detectar `DriveBlockedException`.
- **Google Books sem chave** compartilha cota global e devolve 429 com frequência → usar `GOOGLE_BOOKS_API_KEY`;
  Apple Books é a fonte principal de capas (sem cota).
- **Groq aposenta modelos**: lista de reserva com troca automática em `GroqClient`.
- **WebView do leitor de livros**: precisa de MATCH_PARENT; JS habilitado só com a ponte `post(tipo, json)`;
  outros hosts bloqueados; `textZoom = 100` (o tamanho vem das preferências).
- **CBR** usa junrar (RAR4); RAR5 não é suportado (mensagem pede conversão para CBZ). Capa de CBR do Drive
  ainda lê cabeçalhos em sequência.
- **MOBI/AZW3/FB2** perdem CSS original, tabelas e links internos na conversão; DRM da Amazon não abre.
- **R8**: a ponte `@JavascriptInterface` é mantida pelas regras padrão do Android; DTOs do Supabase/JSON usam
  kotlinx.serialization (regras embutidas).
- **Release**: subir `versionCode` em `app/build.gradle.kts` ao distribuir uma nova versão.
