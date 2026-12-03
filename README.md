# Akasha — Leitor de HQs, Mangás & Livros

Leitor pessoal com dois apps que compartilham o mesmo Supabase (progresso, coleção, anotações, metadados):

| Pasta | App | Stack |
|---|---|---|
| `app-android/` | **App Android nativo** (principal) | Kotlin, Jetpack Compose, Room, WorkManager, supabase-kt |
| `src/`, `public/`, `android/` | App Web/PC original (+ empacotamento Capacitor, legado) | React 19, TypeScript, Vite, Dexie |

## Onde está cada coisa

- `docs/ARCHITECTURE.md` — pastas, arquivos e fluxos do app nativo.
- `docs/FEATURES.md` — funcionalidades do ponto de vista de quem usa.
- `docs/PLANO-DE-CORRECOES.md` — plano de correções e evolução (fases 1–4).
- `CLAUDE.md` — regras do projeto e roadmap com o que já foi feito.
- `supabase/` — SQL do banco (veja abaixo).
- `design/` — marca do app, logos originais das editoras e telas de referência.
- `apk/` — APKs antigos; os novos ficam em `app-android/apk/`.

## Configuração

1. Copie `.env.example` para `.env` e preencha as chaves (Supabase, Google Drive, Groq, Google Books).
   O Gradle do app nativo também lê este `.env`.
2. Banco: rode `supabase/schema.sql` (projeto novo) e depois `supabase/aplicar_todas_migrations.sql`
   no SQL Editor do Supabase. O segundo é idempotente e pode ser rodado de novo.

## App Android nativo

```bash
cd app-android
./gradlew assembleDebug        # APK de teste
./gradlew testDebugUnitTest    # testes unitários
```

Release assinado: `keystore.properties` + `keystore/` em `app-android/` (fora do versionamento).

## App Web

```bash
npm install
npm run dev
```

Empacotar o Web como APK (legado, Capacitor): `npm run cap:sync` e `npm run cap:android`.
