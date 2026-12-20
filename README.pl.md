# Jak działa Watify

Przewodnik po całym systemie: jak części ze sobą rozmawiają, gdzie jest każda funkcja i jak to sprawdzać. English version: [README.md](README.md#how-watify-works). Szczegółowa dokumentacja (po angielsku) jest w [`docs/`](docs/README.md); ten plik do niej linkuje. Numery decyzji typu D-023 wskazują na [`docs/adr/`](docs/adr/) i [dziennik decyzji](docs/decisions-log.md). Zasady pracy w repo: [AGENTS.md](AGENTS.md).

[Zrzuty ekranu](#zrzuty-ekranu) · [Całość](#całość) · [Jak części rozmawiają](#jak-części-rozmawiają) · [Upload i konwersja](#upload-i-konwersja) · [Kolejka zadań](#kolejka-zadań) · [Analiza audio](#analiza-audio-essentia) · [Baza danych](#baza-danych) · [Backend](#backend) · [Web](#web) · [Android](#android) · [CI/CD i testy](#cicd-i-testy) · [Gdzie jest każda funkcja](#gdzie-jest-każda-funkcja) · [Biblioteki](#biblioteki)

## Zrzuty ekranu

![Aplikacja webowa Watify: wyniki wyszukiwania z gatunkiem, stylem, BPM, odtworzeniami i polubieniami, menu boczne z playlistami i odtwarzacz na dole z przebiegiem fali, prędkością i głośnością](docs/images/screenshots/web-search-player.png)

*Web, polski interfejs: wyniki wyszukiwania z gatunkiem, stylem i BPM z analizy oraz odtwarzacz z przebiegiem fali utworu.*

## Całość

Watify to niekomercyjna aplikacja do udostępniania i słuchania muzyki dla mniej niż 1000 użytkowników (D-001). Dwóch klientów, jedno API, jeden worker, jeden Postgres i jeden bucket.

![Mapa systemu Watify: web SPA i aplikacja Android wołają proxy Pages Function na Cloudflare, które przekazuje do API FastAPI na Fly.io; API korzysta z Postgresa na Neon i budzi workera; klienci wysyłają do R2 i odtwarzają z R2 po podpisanych linkach; GitHub Actions wdraża wszystko](docs/images/architecture.pl.svg)

- **Każde żądanie klienta** idzie: klient → Pages Function → API → Postgres.
- **Bajty audio** nigdy nie przechodzą przez API: klienci wysyłają do R2 i odtwarzają z R2 bezpośrednio, po krótko ważnych podpisanych linkach.
- **Powolna praca** (transkodowanie, analiza, rekomendacje, sprzątanie) idzie: API → wiersz zadania w Postgresie → worker, którego API budzi tylko wtedy, gdy jest praca.

| Część | Technologia | Gdzie działa (teraz darmowe plany) | Konfiguracja |
|---|---|---|---|
| Web SPA | React 19, Vite 8, TanStack Router + Query, Tailwind 4, Zustand | Cloudflare Pages | [`web/wrangler.toml`](web/wrangler.toml) |
| Proxy API | Pages Function [`web/functions/api/[[path]].ts`](web/functions/api/%5B%5Bpath%5D%5D.ts) | Cloudflare Pages | `API_ORIGIN`, `PROXY_SHARED_SECRET` |
| Android | Kotlin 2.4, Compose M3, Media3, WorkManager, Retrofit | Podpisany APK w R2, pobierany z `/download` (D-096) | [`android/app/build.gradle.kts`](android/app/build.gradle.kts) |
| API | Python 3.14, FastAPI, SQLAlchemy 2 async, psycopg 3 | Fly.io `watify-api`, fra, 512 MB, usypia w bezczynności | [`infra/fly.api.toml`](infra/fly.api.toml) |
| Worker | Ten sam kod Pythona + ffmpeg + modele Essentii, Procrastinate | Fly.io `watify-worker`, 1 GB, tylko Flycast, kończy pracę w bezczynności | [`infra/fly.worker.toml`](infra/fly.worker.toml) |
| Baza | PostgreSQL 18 + `vector`, `pg_trgm`, `unaccent`, `citext` | Neon Free (1 GB) | `DATABASE_URL`, `DATABASE_URL_UNPOOLED` |
| Storage | API S3 (boto3) | Cloudflare R2 `watify-media` (10 GB); lokalnie i w CI SeaweedFS | [`infra/r2-cors.json`](infra/r2-cors.json), [`infra/r2-lifecycle.json`](infra/r2-lifecycle.json) |
| E-mail | SMTP | Gmail SMTP na zamkniętą betę (D-036); lokalnie mailer konsolowy | `MAIL_BACKEND`, `SMTP_*` |
| Błędy | Sentry | API, worker, web (Android jeszcze bez SDK) | `SENTRY_DSN` |

Zasady, które kształtują kod:

- **Jeden kontrakt.** [`backend/openapi.json`](backend/openapi.json) jest eksportowany z FastAPI; klient webowy (`web/src/api/generated/`) i androidowy (`android/api/`) są z niego generowane i nigdy nie edytowane ręcznie. CI pada, gdy któryś się rozjedzie.
- **Przenośność (D-006).** Konfiguracja tylko ze zmiennych środowiskowych, storage tylko przez API S3, kolejka w Postgresie, żadnych SDK dostawców. Przeprowadzka na jeden VPS ([instrukcja](docs/operations/vps-migration.md)) ma zająć pół dnia.
- **Bezpieczne treści (D-009, D-029).** Wszystko, co publikują użytkownicy, ma zgłaszanie, blokowanie, moderację i akceptację regulaminu; jeden helper widoczności ([`backend/src/watify/visibility.py`](backend/src/watify/visibility.py)) filtruje każdy odczyt.
- **Granica licencji (D-005, D-103).** Essentia (AGPL) i jej modele (CC BY-NC-SA) są importowane tylko w `backend/src/watify/analysis/`, za interfejsem `Analyzer`.

## Jak części rozmawiają

**Proxy w tej samej domenie (D-023).** Obaj klienci wołają `https://<domena-pages>/api/…`. Pages Function obcina `/api`, przekazuje do `API_ORIGIN`, przepuszcza ciasteczka, nigdy nie podąża za przekierowaniami (więc audio przez nią nie płynie), zamienia ray id Cloudflare na `X-Request-ID` i wysyła IP klienta jako `X-Client-IP` podpisane `X-Proxy-Secret`, żeby limity zapytań w API mogły mu ufać. W developmencie to samo robi serwer Vite na `localhost:8000` ([`web/vite.config.ts`](web/vite.config.ts)).

**Logowanie (D-022).**

| | Web | Android |
|---|---|---|
| Access token | JWT, 15 min, tylko w pamięci | Ten sam JWT |
| Refresh token | Ciasteczko `HttpOnly; Secure; SameSite=Strict` na `/api/auth` | W treści JSON (`X-Client: android`), w DataStore szyfrowanym kluczem z Android Keystore |
| Doklejanie i odświeżanie | [`web/src/api/client.ts`](web/src/api/client.ts) dokleja bearer, odświeża przed wygaśnięciem, ponawia GET raz po 401; [`web/src/lib/session.ts`](web/src/lib/session.ts) współdzieli jedno ciche odświeżenie | `core/network/AuthInterceptor.kt` dokleja bearer; `core/network/TokenRefresher.kt` odświeża po 401 pod mutexem |
| Google | Authorization code + PKCE: `/auth/google/start` → `/auth/google/callback` | ID token z Credential Managera → `POST /auth/google/token` |

Na serwerze hasła są hashowane argon2id (pwdlib), JWT podpisuje PyJWT z rotacją kluczy (`JWT_SIGNING_KEYS` + `JWT_ACTIVE_KID`), a refresh tokeny rotują w rodzinach: ponowne użycie starego unieważnia całą rodzinę. Tożsamość Google łączy się z kontem tylko, gdy skrzynką zarządza Google (D-101).

**Odtwarzanie (D-018).**

```mermaid
sequenceDiagram
  autonumber
  participant P as Odtwarzacz (element audio / ExoPlayer)
  participant API as API
  participant R2 as R2
  P->>API: GET /tracks/{id}/stream (Bearer)
  API->>API: sprawdzenie widoczności (opublikowany, dozwolony, bez blokady, nieusunięty)
  API-->>P: JSON {url, expires_at}: podpisany GET, 1 godzina
  P->>R2: GET stream.m4a z Range
  R2-->>P: 206 Partial Content (kolejne Range przy przewijaniu)
  P->>API: POST /listens (start, potem end z listened_ms)
```

URL wraca jako JSON, a nie przekierowanie, bo element `<audio>` nie wyśle nagłówka bearer, a przekierowanie wykonane przez proxy pociągnęłoby audio przez nie. Web wysyła zdarzenia odsłuchu przy `pagehide` fetch-em z keepalive (D-046); Android zapisuje je w DataStore i wysyła przez WorkManager.

**Rekomendacje.** *Podobne* (`GET /tracks/{id}/similar`, [`recs/similar.py`](backend/src/watify/recs/similar.py)): filtrowane wyszukiwanie najbliższych sąsiadów HNSW na 1280-wymiarowym embeddingu Discogs-EffNet, MMR dla różnorodności, najwyżej dwa utwory na autora (D-050). *Dla ciebie* (`GET /me/recommendations`, [`recs/for_you.py`](backend/src/watify/recs/for_you.py)): wektor gustu z polubień (waga 3), dosłuchań (1) i pominięć (−0,5), połowiony co 30 dni, zmieszany z uploadami obserwowanych, popularnymi utworami z gatunków z onboardingu i sąsiadami ostatnich polubień; wyświetlenia są logowane, a kliknięcia śledzone przez `source` odsłuchu (D-058, D-061).

**Wyszukiwanie** (`GET /search`, [`search/service.py`](backend/src/watify/search/service.py)): suma pełnotekstowego wyszukiwania Postgresa po `tracks.search_document`, trigramowego dopasowania literówek w tytułach bez akcentów i w nazwach artystów, warstwowy ranking, filtry po efektywnym gatunku, BPM i tonacji, użytkownicy na pierwszej stronie (D-020, D-049); klienci szukają w trakcie pisania (D-098). Szczegóły: [docs/architecture/search.md](docs/architecture/search.md).

## Upload i konwersja

Audio jest konwertowane w dwóch miejscach: **opcjonalnie w przeglądarce** (bezstratnie, żeby wysłać mniej) i **zawsze na serwerze** (do formatu strumienia). Android niczego nie konwertuje.

```mermaid
sequenceDiagram
  autonumber
  participant C as Klient (web / Android)
  participant API as API
  participant DB as Postgres
  participant R2 as R2
  participant WK as Worker
  C->>API: POST /tracks/multipart (web) lub POST /tracks (Android)
  API->>DB: insert track (draft) + zadanie finish_upload (opóźnione)
  API-->>C: podpisane URL-e PUT, 15 min
  C->>R2: PUT pliku (web: części po 8 MiB, z wznawianiem)
  C->>API: PATCH /tracks/{id} (szczegóły), potem POST /tracks/{id}/complete
  API->>R2: HEAD (najwyżej 200 MB)
  API->>DB: status uploaded + zadanie process_track, jedna transakcja
  API->>WK: POST /wake (po commicie)
  WK->>R2: GET oryginału
  WK->>WK: ffprobe, głośność, gain + limiter do -14 LUFS, AAC, peaki, okładki WebP
  WK->>R2: PUT stream.m4a, peaks.json, cover-512.webp, cover-256.webp
  WK->>DB: status ready (albo published) + zadanie analyze_track
  WK->>WK: Essentia na oryginale: BPM, tonacja, gatunek, style, embedding
  WK->>DB: track_analysis, embedding, dokument wyszukiwania
  C->>API: GET /tracks/{id} (odpytuje, aż analysis_status = done)
```

**1. W kliencie**

| | Web ([`web/src/upload/`](web/src/upload/)) | Android (`android/app/src/main/java/app/watify/data/upload/`) |
|---|---|---|
| Sprawdzenia przy wyborze | Typ audio, niepusty, 200 MB, 20 min ([`validate.ts`](web/src/upload/validate.ts)) | Typ audio, niepusty, 200 MB (`ui/upload/UploadValidation.kt`) |
| Konwersja | 16- i 24-bitowy PCM WAV lub AIFF → **FLAC** w Web Workerze ([`prepare.worker.ts`](web/src/upload/prepare.worker.ts), własny enkoder w [`flac/`](web/src/upload/flac/)); próbki i częstotliwość bez zmian (D-090). Pliki skompresowane idą bez zmian; gdy kodowanie się nie uda, idzie oryginał | Brak: plik idzie bajt w bajt |
| Okładka z pliku | Czytana z pliku ([`embedded-cover.ts`](web/src/upload/embedded-cover.ts), D-093) | Czytana z pliku (`EmbeddedCovers.kt`) |
| Wysyłka | `POST /tracks/multipart`, części po 8 MiB, dwa pliki naraz, działa przy zmianie stron ([`manager.ts`](web/src/upload/manager.ts), D-077, D-080), wznawianie z lokalnej kopii ([`saved-uploads.ts`](web/src/upload/saved-uploads.ts), D-078) | `POST /tracks`, jeden podpisany PUT (`OkHttpStoragePut.kt`), jako praca pierwszoplanowa WorkManagera, która przeżywa zamknięcie aplikacji |

**Limit 200 MB dotyczy tego, co jest wysyłane, czyli wyniku konwersji w przeglądarce.** Dla WAV lub AIFF, które przeglądarka umie zakodować, rozmiar nie jest sprawdzany przy wyborze; enkoder przerywa, gdy FLAC przekroczy 200 MB, a wynik jest sprawdzany ponownie przed utworzeniem szkicu. Gdy kodowanie jest niedostępne, sprawdzany jest oryginalny WAV. Dlatego 300-megabajtowy 24-bitowy WAV zwykle przejdzie na webie (jako FLAC 150–200 MB), a na Androidzie zostanie odrzucony. Serwer sprawdza ponownie: plan części jest ograniczony do `MAX_UPLOAD_BYTES` (200 MiB, [`domain/tracks.py`](backend/src/watify/domain/tracks.py)), a `complete` robi `HEAD` na obiekcie.

**2. W API** ([`api/routers/uploads.py`](backend/src/watify/api/routers/uploads.py) → [`tracks/service.py`](backend/src/watify/tracks/service.py), [`tracks/parts.py`](backend/src/watify/tracks/parts.py)): `complete` sprawdza rozmiar, zmienia status `draft → uploaded`, w tej samej transakcji wstawia `process_track` i po commicie budzi workera. Jeśli klient zniknie po wysłaniu pliku, opóźnione zadanie `tracks.finish_upload` ([`tracks/arrival.py`](backend/src/watify/tracks/arrival.py)) znajdzie plik i samo dokończy upload (D-074, D-082).

**3. W workerze: właściwa konwersja** ([`tracks/processing.py`](backend/src/watify/tracks/processing.py), [`tracks/transcode.py`](backend/src/watify/tracks/transcode.py), [`tracks/covers.py`](backend/src/watify/tracks/covers.py), szczegóły w [docs/architecture/audio-pipeline.md](docs/architecture/audio-pipeline.md)):

1. Pobiera oryginał; status `processing`.
2. `ffprobe`: ścieżka audio i najwyżej 20 minut, inaczej `rejected` i oryginał jest usuwany.
3. Jeden dekod ffmpeg mierzy głośność (`ebur128`) i jednocześnie czyta przebieg fali (D-081).
4. Jedno wzmocnienie do −14 LUFS plus limiter, kodowanie do **AAC-LC 48 kHz stereo `.m4a`** z `+faststart`: 160 kbps dla źródeł bezstratnych i stratnych od 160 kbps, 128 kbps dla słabszych stratnych (D-072, D-090).
5. 1000 peaków przebiegu (numpy), przeskalowanych tym samym wzmocnieniem; okładki do WebP 512 i 256 (Pillow).
6. Wysyła `stream.m4a`, `peaks.json`, `cover-512.webp`, `cover-256.webp`; status `ready` (albo `published` przy `publish_when_ready`) i w tej samej transakcji kolejkuje `analyze_track`.

Oryginał jest tymczasowy: znika godzinę po udanej analizie albo 7 dni po porażce. `stream.m4a` zostaje do odtwarzania i ponownej analizy.

Stany utworu (`TrackStatus` i `ALLOWED` w [`domain/tracks.py`](backend/src/watify/domain/tracks.py), zapisywane tylko przez `tracks.service.change_status`): `draft → uploaded → processing → ready → published`, z bocznymi wyjściami `rejected`, `failed`, `held_for_review`, `removed`. Analiza to osobne zadanie (D-051): utwór gra i da się go opublikować, zanim pojawi się gatunek i BPM, a nieudana analiza nie zmienia jego statusu.

**Mapa kodu uploadu**

| Żądanie | Web: skąd wychodzi | Android: skąd wychodzi | Handler w `api/routers/uploads.py` |
|---|---|---|---|
| `POST /tracks/multipart` | `manager.ts` → `createDraft` (wołane przez `ensureDraft`) | – | `create_multipart_track` |
| `POST /tracks` | `manager.ts` → `createDraft` bez multipart | `Uploader.kt` → `createDraft` | `create_track` |
| `POST /tracks/{id}/upload-parts` | `transfer.ts` → `listUploadParts` | – | `sign_parts` |
| `POST /tracks/{id}/renew-upload` | `transfer.ts` → `renew` | `Uploader.kt` → `renew` | `renew_upload` |
| `PUT` do R2 | `put.ts` → `putFile` (XMLHttpRequest, dla postępu), sterowany przez `transfer.ts` → `sendMultipart` | `OkHttpStoragePut.kt`, sterowany przez `Uploader.kt` → `send` | żaden: prosto do R2 |
| `PATCH /tracks/{id}` | `manager.ts` → `updateTrack` | szczegóły idą w `createDraft` | `update_track` |
| `POST /tracks/{id}/complete` | `manager.ts` → `completeTrackUpload` | `Uploader.kt` → `complete`, potem `awaitReady` odpytuje | `complete_upload` |

Funkcje SDK (`createMultipartTrack`, `completeTrackUpload`…) są wygenerowane w `web/src/api/generated/sdk.gen.ts`, a kotlinowe w `android/api/src/main/kotlin/app/watify/api/apis/UploadsApi.kt`. Żeby podejrzeć upload: DevTools → Network, filtr `tracks`, i wybierz plik na `/upload`.

## Kolejka zadań

Kolejka to **Procrastinate w tym samym Postgresie** (D-015, D-035): bez Redisa i brokera. Kod: [`backend/src/watify/queue.py`](backend/src/watify/queue.py) i [`backend/src/watify/worker.py`](backend/src/watify/worker.py). Tabele tworzy migracja `0003`: `procrastinate_jobs` (wiersz na zadanie: `task_name`, `args` w JSON, `status`, `priority`, `scheduled_at`, `attempts`, `queueing_lock`), `procrastinate_events`, `procrastinate_workers`. Stany: `todo → doing → succeeded | failed` (oraz `cancelled`, `aborted`).

**Wstawienie (`queue.enqueue`).** Zadanie jest wstawiane na połączeniu wywołującego, w savepoincie jego transakcji:

- *Atomowo*: nowy status utworu i jego zadanie zapisują się razem albo wcale.
- *Bez duplikatów*: `idempotency_key` zamienia się w `queueing_lock` Procrastinate (`"<rodzaj>:<klucz>"`); póki jedno takie zadanie czeka w `todo`, drugie się nie doda. Klucze: id utworu dla `process_track`, `analyze_track`, `finish_upload`; id użytkownika dla `refresh_taste` i `delete_account`; wersja analizatora dla `backfill_analysis`; `"cron"` dla zadań okresowych.
- *Z opóźnieniem*: `delay` ustawia `scheduled_at` (używa tego `finish_upload`).

**Budzenie (`queue.enqueue_and_wake`).** Hook SQLAlchemy `after_commit` wysyła `POST {WORKER_WAKE_URL}/wake`, gdy zatwierdzi się zewnętrzna transakcja (rollback go kasuje). Jeden commit = jeden wake, w tle. Timeout 2 s; przy `503` albo błędzie połączenia ponawia po 0,5, 1 i 2 s (na Fly samo żądanie uruchamia zatrzymaną maszynę). Jeśli wszystko zawiedzie, nic nie przepada: zadanie czeka na następny wake albo codzienny cron. `refresh_taste` budzi workera tylko, gdy zapisany gust jest starszy niż 15 minut.

**Wykonanie.** `python -m watify.worker` uruchamia worker Procrastinate (`concurrency=1`, LISTEN/NOTIFY na `DATABASE_URL_UNPOOLED`, bo pooler Neona tego nie przepuszcza, plus odpytywanie co 5 s) i mały serwer HTTP (`POST /wake`, `GET /healthz`). Zadania są blokowane przez `SKIP LOCKED`; najpierw najwyższy priorytet, potem najstarsze:

| Priorytet | Zadania | Dlaczego |
|---|---|---|
| 10 | `tracks.finish_upload` | Krótkie sprawdzenie, czy plik doszedł; nie może czekać za przetwarzaniem |
| 1 | `tracks.process_cover` | Okładka zmieniona po uploadzie |
| 0 | `tracks.process_track`, usuwanie kont, cron, `recs.refresh_taste` | Ktoś czeka, aż utwór zagra |
| −10 | `tracks.analyze_track` | Utwór już gra (D-051, D-081) |
| −20 | `tracks.backfill_analysis` | Masowa ponowna analiza |

**Ponawianie (`queue.Backoff`).** `min(300 s, baza × 2ⁿ) × losowo(0,8–1,2)`; domyślnie baza 5 s i 3 ponowienia (najwyżej cztery uruchomienia); `analyze_track` ma bazę 30 s (30 → 60 → 120 s). Po ostatnim zadanie jest `failed`; `process_track` ustawia wtedy utworowi `failed`, a nieudana analiza zapisuje `track_analysis_failures`. Każde zadanie musi być idempotentne.

**Martwe workery.** Procrastinate zapisuje heartbeat co 10 s; na starcie i co 30 s worker przywraca do kolejki zadania `doing`, których worker zamilkł.

**Wyłączanie w bezczynności.** Z `WORKER_EXIT_WHEN_IDLE_SECONDS` worker kończy pracę, gdy przez tyle czasu nic nie robił i nie dostał wake, nic się nie wykonuje i żadne `todo` nie przypada w ciągu 600 s. Najpierw przestaje przyjmować wake (`/wake` odpowiada 503), sprawdza kolejkę jeszcze raz i dopiero wtedy wychodzi. Zadanie dodane w tej chwili dostaje nieudany wake, API ponawia, a Fly uruchamia nową maszynę. Bez tej zmiennej (VPS) worker działa cały czas.

**Zadania okresowe.** [`cron.yml`](.github/workflows/cron.yml) codziennie o 03:17 UTC woła `POST /internal/cron` z `X-Cron-Secret`; API kolejkuje `queue.PERIODIC_JOBS` i budzi workera: czyszczenie zakończonych zadań (7 dni; `failed` zostają), usuwanie starych draftów (24 h), ponowne kolejkowanie utworów `uploaded` i bez analizy, usuwanie wygasłych oryginałów, nocne agregaty odsłuchów i statystyk, ponowne usuwanie kont, zdejmowanie zawieszeń (raz na dobę), czyszczenie dowodów i usuniętych utworów po 90 dniach, przeliczenie wszystkich gustów.

| Zadanie | Kod | Co robi |
|---|---|---|
| `tracks.finish_upload` | `tracks/jobs.py`, `tracks/arrival.py` | Kończy upload, którego klient zniknął |
| `tracks.process_track` | `tracks/jobs.py`, `processing.py`, `transcode.py`, `covers.py` | ffprobe, głośność, AAC, peaki, okładki → `ready` |
| `tracks.analyze_track` | `tracks/analyze.py`, `analysis/` | BPM, tonacja, gatunek i style, embedding, dokument wyszukiwania |
| `tracks.process_cover` | `tracks/jobs.py`, `covers.py` | Skaluje okładkę zmienioną po uploadzie |
| `tracks.backfill_analysis` | `tracks/backfill.py` | Ponowna analiza nową wersją analizatora (D-060) |
| `recs.refresh_taste`, `recs.nightly` | `recs/jobs.py`, `recs/taste.py` | Wektory gustu |
| `listens.nightly` | `engagement/jobs.py` | Zamyka otwarte odsłuchy, agreguje `listen_daily`, `track_stats` |
| `accounts.*` | `accounts/deletion.py`, `accounts/suspensions.py` | Usuwanie kont, czyszczenie dowodów, zawieszenia |
| `search.reindex_*` | `search_index.py` | Przebudowa dokumentów wyszukiwania |

## Analiza audio (Essentia)

[`backend/src/watify/analysis/essentia_analyzer.py`](backend/src/watify/analysis/essentia_analyzer.py) to jedyne miejsce z importem Essentii. Analiza działa na **oryginale**, nie na strumieniu AAC. Utwory do 90 s są analizowane w całości, dłuższe w trzech oknach po 30 s rozłożonych po utworze, co ogranicza czas CPU. Każde okno jest raz dekodowane do 44,1 kHz mono.

| Model / algorytm | Wejście | Wyjście | Do czego |
|---|---|---|---|
| **Discogs-EffNet** (`discogs-effnet-bs64-1.pb`, sieć) | audio 16 kHz, łatki ~2 s | wektor 1280 liczb na łatkę | Średnia to embedding utworu (`halfvec(1280)`, HNSW): „Podobne” i „Dla ciebie” |
| **Genre Discogs400** (`genre_discogs400-discogs-effnet-1.pb` + etykiety `.json`, głowica) | embeddingi z EffNet | wynik dla każdego z 400 stylów Discogs (`Electronic---Techno`) | Średnie wyniki, 3 najlepsze style; gatunek główny (jeden z 15) to gatunek stylu nr 1: przeglądanie, filtry, onboarding |
| **TempoCNN** (`deepsquare-k16-3.pb`, sieć) | audio 11 025 Hz, łatki ~12 s | globalne BPM + prawdopodobieństwa | Druga opinia o tempie |
| RhythmExtractor2013 (`multifeature`, klasyczny DSP) | 44,1 kHz | BPM + pewność | Pierwsza opinia o tempie |
| KeyExtractor (klasyczny DSP) | 44,1 kHz | tonacja, skala, siła | Filtr tonacji |
| LoudnessEBUR128 (klasyczny DSP) | 44,1 kHz | LUFS | Zapisywane z analizą |

Łączenie ([`analysis/base.py`](backend/src/watify/analysis/base.py)): **BPM** (`combine_tempo`) bierze medianę z okien dla każdego estymatora; jeśli zgadzają się w 4 %, wygrywa dokładniejsza wartość RhythmExtractora z pełną pewnością; jeśli jeden daje dwa razy więcej, zostaje TempoCNN, ustawiana jest `octave_flag`, a pewność spada o połowę (właściciel może podwoić lub połowić przez `track_overrides`); w innym wypadku wygrywa pewniejszy, z ćwiartką pewności. **Tonacja** (`pick_key`): para z największą sumą siły. **Style** (`top_styles`): trzy najlepsze. Wyniki trafiają do `track_analysis` i `track_embeddings_discogs_effnet` z kluczem (utwór, wersja analizatora), a dokument wyszukiwania jest odświeżany.

Modele pobiera `python -m watify.analysis.models` z essentia.upf.edu i sprawdza z przypiętymi SHA-256 ([`analysis/models.py`](backend/src/watify/analysis/models.py)); obraz workera ma je w środku. `ACTIVE_ANALYZER_VERSION` i rejestr ([`analysis/registry.py`](backend/src/watify/analysis/registry.py)) wybierają analizator; testy używają `tests/fake_analyzer.py` tam, gdzie nie ma kół Essentii (Windows). Wagi są na CC BY-NC-SA 4.0: tylko użytek niekomercyjny (D-005).

## Baza danych

Jedna baza PostgreSQL 18: Neon Free na produkcji, `pgvector/pgvector:pg18` w CI i Compose, osobista gałąź Neona lokalnie ([lokalny development](docs/operations/local-dev.md)). Dostęp przez SQLAlchemy 2 async na psycopg 3 ([`db.py`](backend/src/watify/db.py)). Schemat zmienia się tylko ręcznie pisanymi migracjami Alembic w [`backend/src/watify/migrations/versions/`](backend/src/watify/migrations/versions/), zgodnymi wstecz przez jedno wydanie (najpierw rozszerz, potem zwęź); `release_command` API na Fly uruchamia `alembic upgrade head` przy każdym wdrożeniu. Pełny opis tabel: [docs/architecture/data-model.md](docs/architecture/data-model.md).

| Grupa | Tabele | Uwagi |
|---|---|---|
| Konta | `users`, `auth_identities`, `refresh_tokens`, `email_tokens`, `terms_versions`, `terms_acceptances` | E-mail jako `citext`; refresh tokeny jako hashe w rodzinach |
| Utwory | `tracks`, `track_files`, `multipart_uploads`, `discarded_uploads` | `tracks.id` to też prefiks w storage `tracks/{id}/` |
| Analiza | `track_analysis`, `track_analysis_failures`, `track_embeddings_discogs_effnet`, `track_overrides` | `halfvec(1280)` z indeksem HNSW (cosinus) |
| Społeczność | `likes`, `playlists`, `playlist_tracks`, `follows`, `comments`, `blocks` | Pozycje na playliście ciągłe, w jednej zablokowanej transakcji |
| Zachowanie | `listen_events`, `listen_daily`, `track_stats`, `user_taste`, `rec_impressions`, `onboarding_genres` | Odsłuchy są anonimizowane po usunięciu konta |
| Moderacja | `reports`, `moderation_actions`, `strikes`, `banned_identities`, `audit_log` | `banned_identities` trzyma tylko hash e-maila |
| Kolejka | `procrastinate_jobs`, `procrastinate_events`, `procrastinate_periodic_defers`, `procrastinate_workers` | Schemat Procrastinate, skopiowany do migracji 0003 |

Konwencje (D-033): publiczne id to `uuid` z domyślnym `uuidv7()` (wbudowane w PostgreSQL 18; dlatego obraz w CI to `pg18`, ta sama wersja co Neon); kolumny statusu to `text` z check constraint, nigdy enumy; każdy klucz obcy ma jawne `ON DELETE`, żeby po usunięciu użytkownika nie został wiersz z jego id. `tests/integration/test_migrations.py` porównuje zmigrowaną bazę z `data-model.md`, więc dokument nie może się rozjechać.

Układ storage (prywatny bucket, tylko przez [`storage.py`](backend/src/watify/storage.py); podpisane URL-e nie trafiają do logów): na utwór `original` (tymczasowy), `stream.m4a`, `peaks.json`, `cover-512.webp`, `cover-256.webp`; do tego awatary, szyfrowane kopie zapasowe i `app/android/` (APK i manifest wersji).

**W skrócie:** API zapisuje jednym commitem „co się stało” i „co trzeba zrobić”; worker czyta „co trzeba zrobić” z tej samej bazy, robi ciężką pracę i zapisuje wynik; klienci czytają wynik przez API.

## Backend

[`backend/`](backend/README.md): Python 3.14 z uv. `watify.api.create_app()` tworzy ustawienia, silnik bazy, podpisywacz JWT, limiter, klienta Google, mailer i klienta storage, instaluje obsługę problem+json i middleware kontekstu żądania, i montuje po jednym routerze na domenę.

```
backend/src/watify/
├─ api/            create_app, middleware, pagination (keyset Page[T]), problems (RFC 9457)
│  └─ routers/     auth, google_auth, users, tracks, uploads, search, browse, recs, comments, playlists,
│                  engagement, follows, legal, moderation, admin, admin_users, internal (cron), app_release, health
├─ domain/         czyste reguły bez I/O: stany utworu, matematyka recs, odsłuchy, moderacja (próg pokrycia 80 %)
├─ accounts/       rejestracja, logowanie, weryfikacja, hasła, tokeny, google, profil, eksport, usuwanie, role,
│                  zawieszenia, limity, treści e-maili w pięciu językach
├─ tracks/         service (zmiany stanu), parts, arrival, processing, transcode, covers, analyze, backfill,
│                  editing, overrides, deletion, stats, jobs
├─ analysis/       protokół Analyzer, rejestr, EssentiaAnalyzer, pobieranie i przypinanie modeli
├─ recs/           for_you, similar, taste, impressions, evaluate (offline hit-rate), jobs
├─ search/, search_index.py, engagement/, playlists/, comments/, follows/, moderation/, legal/
├─ visibility.py   jeden warunek widoczności dla każdego odczytu
├─ queue.py        aplikacja Procrastinate, @task, enqueue_and_wake, zadania okresowe
├─ worker.py       python -m watify.worker
├─ storage.py  mail.py  settings.py (tylko env)  logs.py (JSON structlog)  sentry.py  db.py
├─ seed.py  admin.py (CLI)  app_release.py  export_openapi.py
└─ migrations/     env Alembic + wersje
```

| Router | Endpointy |
|---|---|
| auth, google_auth | `/auth/register`, `/verify`, `/login`, `/refresh`, `/logout`, `/password/forgot`, `/password/reset`, `/email/confirm`, `/terms`, `/google`, `/google/start`, `/google/callback`, `/google/token` |
| users | `GET/PATCH/DELETE /me`, `/me/avatar`, `/me/email`, `/me/password`, `/me/export`, `/account-deletion` |
| uploads | `POST /tracks`, `/tracks/multipart`, `/tracks/{id}/complete`, `/upload-parts`, `/renew-upload`, `/cover`, `/cover/complete`, `PATCH`/`DELETE /tracks/{id}` |
| tracks | `GET /tracks/{id}`, `/stream`, `/publish`, `/overrides`, `/me/tracks`, `/me/upload-quota` |
| browse, search | `/genres`, `/bpm-buckets`, `GET /tracks`, `/users/{id}/tracks`, `/search` |
| recs | `/me/recommendations`, `/me/onboarding-genres`, `/tracks/{id}/similar` |
| engagement | `PUT/DELETE /tracks/{id}/like`, `POST /listens`, `/me/likes`, `/me/history` |
| playlists | CRUD `/playlists`, `/tracks`, `/reorder`, `/me/playlists`, `/users/{id}/playlists` |
| follows, comments | `/users/{id}`, `/follow`, `/followers`, `/following`, `/me/feed`; `/tracks/{id}/comments`, `/comments/{id}` |
| moderation, admin | `/reports`, `/me/reports`, `/users/{id}/block`, `/me/blocks`; `/admin/moderation`, `/admin/moderation/{id}/actions`, `/admin/users`, `/admin/users/{id}/role`, `/admin/analysis/backfill` |
| legal, app, health, internal | `/legal/{doc}`, `/me/terms`; `/app/android`, `/app/android/apk`; `/healthz`, `/readyz`; `/internal/cron` |

Każdy błąd to `application/problem+json`; listy używają kursorów keyset; każda odpowiedź ma `X-Release` (SHA commita) i id żądania; rejestracja (10/IP/godz.), weryfikacja (20/IP/godz.) i komentarze mają limity w pamięci. Katalog i konwencje: [docs/api/overview.md](docs/api/overview.md). API uruchomisz przez `uv run uvicorn --factory watify.api:create_app --reload`, a dokumentację endpointów zobaczysz na `http://localhost:8000/docs`.

## Web

[`web/`](web/README.md): React 19 + TypeScript strict, Vite 8, pnpm 12. Routing z plików przez TanStack Router ([`src/routes/`](web/src/routes/), generowany `routeTree.gen.ts`), stan serwera przez TanStack Query ([`lib/queries.ts`](web/src/lib/queries.ts)), stan odtwarzacza przez Zustand, Tailwind 4 z komponentami w stylu shadcn na Radix ([`components/ui/`](web/src/components/ui/)).

| Folder | Co zawiera |
|---|---|
| `src/routes/` | Plik na stronę: `index` (półki), `search`, `browse`, `library`, `likes`, `history`, `upload`, `uploads`, `tracks.$trackId`, `users.$userId`, `playlists.$playlistId`, `settings`, `login`, `register`, `verify-email`, `forgot-password`, `reset-password`, `account-deletion`, `legal.$doc`, `download`, `admin.*`, `__root` (layout, menu boczne, odtwarzacz) |
| `src/player/` | Jeden trwały `HTMLAudioElement` sterowany przez `controller.ts`; kolejka i stan w `store.ts`; `Waveform.tsx` z `peaks.json`; prędkość 0,5×–2×; zdarzenia odsłuchu w `listens.ts` |
| `src/upload/` | `manager.ts` (uploady między stronami), `transfer.ts` + `put.ts` (PUT-y części), `saved-uploads.ts` (wznawianie), `prepare.worker.ts` + `flac/` (enkoder FLAC), `embedded-cover.ts`, `validate.ts` |
| `src/api/` | `client.ts` konfiguruje wygenerowanego klienta (baza `/api`, bearer, odśwież i ponów); `generated/` nigdy nie jest edytowany |
| `src/lib/` | Sesja, zapytania, parsowanie problemów, motyw, parametry wyszukiwania, Google, pobieranie Androida |
| `src/i18n/` | i18next z pięcioma plikami językowymi; `scripts/check-i18n.mjs` działa w lint |
| `src/safety/`, `src/admin/` | Okna zgłoszeń i blokad; narzędzia moderatora i admina (tylko web, D-094) |
| `functions/api/[[path]].ts` | Proxy Pages Function |
| `e2e/` | Testy Playwright |

## Android

[`android/`](android/README.md): Kotlin 2.4, Compose Material 3, jedna aktywność, Navigation Compose. Application id `app.watify`, minSdk 26, target SDK 37. Dwa moduły Gradle: `:app` i `:api` (wygenerowany klient Retrofit). Zależności są łączone ręcznie w `AppContainer.kt` (D-068). Co aplikacja ma robić wobec API, reguła po regule: [docs/mobile/android-contract.md](docs/mobile/android-contract.md).

```
android/
├─ api/src/main/kotlin/app/watify/api/   WYGENEROWANE z openapi.json (apis/UploadsApi.kt, TracksApi.kt…, models/)
├─ app/src/main/java/app/watify/
│  ├─ WatifyApp.kt       Application: tworzy AppContainer
│  ├─ MainActivity.kt    jedyna aktywność: Compose, deep linki
│  ├─ AppContainer.kt    ręczne DI: tworzy i łączy wszystko (zacznij tu, gdy nie wiesz, skąd coś jest)
│  ├─ core/              sieć (OkHttp, interceptory, TokenRefresher), sesja (DataStore szyfrowany
│  │                     Keystore), błędy (problem+json → tekst), ustawienia
│  ├─ data/              repozytorium na obszar: account, tracks, upload, listens, history, home,
│  │                     playlists, profile, safety, social, users, legal, update
│  ├─ player/            WatifyPlaybackService (Media3), PlaybackEngine, TrackPreloader, AudioCache, queue/
│  └─ ui/                ekrany Compose + ViewModele per obszar, navigation/, theme/
├─ app/src/main/res/     values (EN), values-pl/-de/-fr/-es, values-night
├─ app/src/test/         testy JVM w lustrzanej strukturze, plus fakes/ i live/ (na działającym API)
├─ app/src/screenshotTest/  zrzuty podglądów Compose
├─ maestro/              przepływy E2E: login, playback, upload, discovery, safety
└─ scripts/              version-from-tag.sh, release.py, check-literals.sh
```

Każda funkcja idzie tą samą drogą: `ui/<obszar>/XxxScreen.kt` → `XxxViewModel.kt` → `data/<obszar>/DefaultXxxRepository.kt` → `api/apis/XxxApi.kt` (Retrofit) → OkHttp z interceptorami z `core/network/` → `/api`.

| Obszar | Gdzie (pod `app/src/main/java/app/watify/`) |
|---|---|
| Start i nawigacja | `WatifyApp.onCreate`, `AppContainer`, `MainActivity.onCreate`; trasy w `ui/navigation/Routes.kt` (`HomeRoute`, `TrackRoute(id)`, `UploadRoute`…), który ekran otwiera która trasa: `ui/navigation/WatifyNavHost.kt` |
| Sieć i sesja | `core/network/Network.kt` (OkHttp + Retrofit, `WatifyApi`), `AuthInterceptor.kt` (bearer; `ClientHeaderInterceptor` wysyła `X-Client: android`; `TermsInterceptor`), `TokenRefresher.accessAfter`, `core/session/DataStoreSessionStore.kt` + `KeystoreTokenCipher.kt` |
| Konta | `data/account/DefaultAccountRepository.kt`, `ui/account/` |
| Upload | `ui/upload/UploadViewModel` (`onAudioPicked`, `submit`) → `data/upload/Uploads.kt` (`start`) → `UploadWorker.doWork` → `Uploader.run`: `createDraft`, `renew`, `send`, `complete`, `awaitReady` |
| Odtwarzanie | `player/WatifyPlaybackService.kt` (ExoPlayer w `MediaSessionService`), `PlaybackEngine.kt`, `TrackPreloader.kt`, `MediaControllerMusicPlayer.connect`, `ui/player/` (mini odtwarzacz, przesuwanie między utworami) |
| Odsłuchy | `data/listens/Listens.kt`: `ListenRecorder`, `ListenSender.flush`, `ListenWorker` |
| Aktualizacje (D-096) | `data/update/`, `ui/update/`: aplikacja sprawdza `/app/android` i proponuje nowy APK |

**Jak sprawdzać pracę na Androidzie** (komendy w [android/README.md](android/README.md)):

1. Testy bez urządzenia, w `android/`: `./gradlew :app:testDebugUnitTest` (jeden obszar: `--tests 'app.watify.data.upload.*'`); to samo co CI: `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug`. Testy są w lustrzanych ścieżkach (`UploaderTest.kt` dla `Uploader.kt`); raport: `app/build/reports/tests/testDebugUnitTest/index.html`.
2. Na telefonie lub emulatorze z lokalnym stackiem: `docker compose up --wait` w katalogu głównym, `adb reverse tcp:8000 tcp:8000 && adb reverse tcp:8333 tcp:8333`, `./gradlew :app:installDebug`. Build debug łączy się z `http://localhost:8000/`; inny serwer: `-Pwatify.apiUrl=https://…/api/`. Maile są w `docker compose logs api`.
3. Ruch sieciowy: aplikacja nie loguje HTTP, więc użyj Android Studio → App Inspection → **Network Inspector** albo patrz na `docker compose logs -f api`.
4. Praca w tle (uploady, odsłuchy): App Inspection → **Background Task Inspector** pokazuje zadania WorkManagera i ponowienia.
5. Logi: `adb logcat --pid=$(adb shell pidof app.watify)`. Debugger: otwórz `android/` w Android Studio, postaw breakpoint (np. w `Uploader.run`) i uruchom przez Debug.
6. Na prawdziwym API i end to end: testy `app.watify.live` (osobny projekt Compose na portach 8001/8334) i przepływy Maestro; oba opisane w [android/README.md](android/README.md).
7. Po zmianie API: `./gradlew :api:generateApiClient` jako osobna komenda, potem commit wyniku; CI pada, jeśli wygenerowany klient się różni.

## CI/CD i testy

Bez Dockera na maszynach developerów (D-031): GitHub Actions uruchamia wszystko, co potrzebuje Postgresa, S3 albo budowania obrazów, i wdraża to, co się zmieniło, po zielonym pushu na `main`. Konfiguracja i sekrety: [docs/operations/ci-cd.md](docs/operations/ci-cd.md); strategia: [docs/testing/strategy.md](docs/testing/strategy.md).

**[`ci.yml`](.github/workflows/ci.yml)**: przy każdym pushu na dowolną gałąź i co tydzień (poniedziałek 02:17 UTC).

| Job | Kiedy | Co robi |
|---|---|---|
| `prepare` | Zawsze | `.github/scripts/ci-decide.sh` ustala, które części się zmieniły (testowany przez `test-decide.sh`); *zweryfikowany merge* na `main` pomija części już zielone na gałęzi (D-057). Skany: **gitleaks** (sekrety w commitach), **Semgrep** (`p/python`, `p/typescript`, `p/react`; każde znalezisko to porażka), **Trivy** (podatności HIGH/CRITICAL z poprawką w lockfile’ach), **oasdiff** (łamiące zmiany API względem `main`) |
| `backend` | Zmiana w backendzie | Serwis Postgres `pgvector:pg18` + SeaweedFS + ffmpeg + modele Essentii (sprawdzone SHA, w cache). `ruff` lint i format, `pyright` strict, `export_openapi --check`, migracje w górę → w dół → w górę, seed dwa razy (idempotentny), **testy jednostkowe** z progiem pokrycia 80 % na `watify.domain`, **testy integracyjne** (pominięty = porażka: `WATIFY_REQUIRE_INTEGRATION=1`) i **benchmarki** na 10 000 utworach (wyszukiwanie p95 < 200 ms, podobne p95 < 100 ms), gdy zmienia się search, recs lub seed, i co tydzień |
| `web` | Zmiana w webie | `pnpm lint` (ESLint, klucze i18n, asset links) + Prettier, `typecheck`, `check:api` (wygenerowany klient zgodny z kontraktem), Vitest, build |
| `web-e2e` | Zmiana w webie lub backendzie | Natywnie uruchamia prawdziwe API i workera na Postgresie i SeaweedFS; sprawdzenie WAV → FLAC w obie strony; **Playwright** w Chromium; **Schemathesis** fuzzuje każdą operację (50 przykładów, seed 41, faza stanowa podąża za utworzonymi id) i pada na każdym 5xx |
| `images` | Zmiana Dockerfile’i, locków lub compose; co tydzień | Buduje obraz API (sprawdza, że `/healthz` zwraca commit w `X-Release`) i workera, podnosi stack Compose, seed dwa razy, wysyła plik aż do `ready` i analizy ([`infra/compose/smoke.py`](infra/compose/smoke.py)) |
| `android` | Zmiana w Androidzie | Sprawdzenie literałów tekstowych, testy skryptów wydania, wygenerowany klient zgodny z `openapi.json`, potem `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug` |
| `ci-gate` | Zawsze | Zielony tylko, gdy każdy zlecony job przeszedł, a każdy inny został pominięty: **jedyny check, na który się patrzy**. Prywatne repo na darmowym planie nie ma ochrony gałęzi, więc merge tylko przy zielonym `ci-gate` (D-032, D-040) |

Co obejmują testy:

- **Backend unit** (`backend/tests/unit/`, bez usług): maszyna stanów i reguły uploadu, parsowanie transkodera i kubełki peaków, łączenie tempa i wybór tonacji, ponawianie zadań, budzenie i decyzja o wyjściu workera, MMR i limit na autora, wagi gustu, tokeny, hasła, limity, weryfikacja tokenu Google, warunki widoczności jako SQL, filtr komentarzy, budowanie zapytania wyszukiwania, SQL migracji offline vs `data-model.md`, czystość `domain`, teksty prawne, manifest wydania Androida, ustawienia, logi, problem+json, paginacja.
- **Backend integracyjne** (`backend/tests/integration/`, prawdziwy Postgres + S3 + ffmpeg + Essentia): uploady, wznawianie multipart, uploady kończone przez serwer, edycja, usuwanie; prawdziwy transkoder (−14 LUFS ± 1, AAC, 1000 peaków, `/stream` z Range); analiza jako osobne zadanie; **analizator na nagraniach CC0** (BPM ± 2 albo z flagą oktawy, oczekiwany gatunek); backfill; auth z rotacją i wykrywaniem ponownego użycia refresh tokenów; Google z fałszywym Google; profil, usuwanie konta i eksport; playlisty, komentarze, obserwowanie, polubienia i odsłuchy, przeglądanie, wyszukiwanie, rekomendacje i ocena offline (hit-rate@10 bije popularność na 500 syntetycznych słuchaczach); moderacja i widoczność; schemat vs `data-model.md`; kolejka end to end; storage; seed.
- **Web unit** (`web/src/**/*.test.ts(x)`, Vitest w jsdom): store i kontroler odtwarzacza, kolejka, prędkość, odsłuchy, menedżer uploadu i wznawianie, enkoder FLAC, walidacja, okładki z pliku, komponenty, odświeżanie sesji.
- **Web E2E** (`web/e2e/`, Playwright): rejestracja i weryfikacja z linku z maila; upload z okładką, publikacja i analiza; wysyłka od wyboru pliku, kilka plików i limit, wznowienie draftu, wylogowanie przerywa transfer; okładki z pliku; Moje uploady; odtwarzacz między stronami i kolejka; przewijanie przebiegiem; historia; wyszukaj → filtr BPM → polub → playlista → obserwuj → feed; kolejność, udostępnianie i prywatność playlisty; zmiana hasła; zgłoszenie, moderacja i blokada; usuwanie konta; przekierowania `/download` dla Androida; menu na telefonie.
- **Android unit** (`android/app/src/test/`, JUnit, Turbine, MockWebServer, ręczne fake’i): odświeżanie tokenu, wywołania API i błędy, każde repozytorium, uploader i PUT do storage, silnik odtwarzania, kolejka, preloader i śledzenie odsłuchów, każdy ViewModel, kontrast kolorów (WCAG AA).
- **Poza CI**: przepływy Maestro (`android/maestro/`) i testy `live` Androida (ręcznie, przed wydaniami), testy zrzutów Compose, test obciążeniowy k6 ([`load.yml`](.github/workflows/load.yml), ręcznie).

**Pozostałe workflowy**

| Workflow | Wyzwalacz | Co robi |
|---|---|---|
| [`deploy.yml`](.github/workflows/deploy.yml) | Zakończone CI na `main`; albo ręcznie z SHA (rollback) | `preflight` sprawdza sekrety i co jest na produkcji; `api` ustawia sekrety i robi `flyctl deploy` (release command migruje); `worker` wdraża aplikację tylko z Flycast; `web` buduje i robi `wrangler pages deploy`; `smoke` sprawdza, że `/api/healthz` na Pages zwraca nowy commit. Wdrażane są tylko zmienione części (`deploy-decide.sh`) |
| [`cron.yml`](.github/workflows/cron.yml) | Codziennie 03:17 UTC | `POST /internal/cron` |
| [`android-release.yml`](.github/workflows/android-release.yml) | Tag `android-vX.Y.Z` | Bramki (format taga, sekrety, commit na `main`, zielony `ci-gate`, wersja wyższa niż opublikowana), podpisany APK, sprawdzenie `apksigner`, upload do R2, manifest na końcu ([docs/operations/android-release.md](docs/operations/android-release.md)) |
| [`load.yml`](.github/workflows/load.yml) | Ręcznie | k6 na API uruchomionym w jobie (D-064) |

## Gdzie jest każda funkcja

Ścieżki backendu są pod `backend/src/watify/`, webu pod `web/src/`, Androida pod `android/app/src/main/java/app/watify/`.

| Funkcja | Backend | Web | Android |
|---|---|---|---|
| Konta e-mail i hasło | `accounts/service.py`, `passwords.py`, `tokens.py`, `ratelimit.py`, `api/routers/auth.py`, `mail.py` | `routes/login`, `register`, `verify-email`, `forgot-password`, `reset-password`, `lib/session.ts` | `ui/account/`, `data/account/`, `core/session/` |
| Logowanie Google | `accounts/google.py`, `api/routers/google_auth.py` | `auth/GoogleButton.tsx`, `GoogleReturn.tsx`, `lib/google.ts` | `data/account/GoogleIdTokens.kt` |
| Profil, eksport, usuwanie | `accounts/profile.py`, `export.py`, `deletion.py`, `api/routers/users.py` | `routes/settings.tsx`, `account/` | `ui/settings/`, `data/profile/` |
| Upload | `api/routers/uploads.py`, `tracks/service.py`, `parts.py`, `arrival.py`, `editing.py`, `storage.py` | `upload/manager.ts`, `transfer.ts`, `put.ts`, `prepare.worker.ts`, `flac/`, `routes/upload.tsx`, `uploads.tsx` | `data/upload/`, `ui/upload/` |
| Przetwarzanie | `tracks/jobs.py`, `processing.py`, `transcode.py`, `covers.py` | – | – |
| Analiza i poprawki | `analysis/`, `tracks/analyze.py`, `backfill.py`, `overrides.py` | `components/analysis-note.tsx`, `upload/corrections.tsx` | `ui/track/TrackEditDialogs.kt` |
| Odtwarzanie | `api/routers/tracks.py` (`/stream`), `storage.py` | `player/controller.ts`, `store.ts`, `Player.tsx`, `Waveform.tsx` | `player/`, `ui/player/` |
| Polubienia, odsłuchy, historia | `engagement/service.py`, `api/routers/engagement.py` | `player/listens.ts`, `lib/track-likes.ts`, `routes/likes.tsx`, `history.tsx` | `data/listens/`, `data/history/`, `ui/social/LikeButton.kt`, `ui/history/` |
| Wyszukiwanie | `search/service.py`, `search_index.py`, `api/routers/search.py` | `search/SearchPage.tsx`, `components/SearchBox.tsx`, `SearchForm.tsx`, `filters.tsx` | `ui/search/` |
| Przeglądanie wg gatunku i BPM | `api/routers/browse.py` | `routes/browse.tsx`, `lib/bpm-range.ts` | `ui/browse/` |
| Rekomendacje | `recs/`, `domain/recs.py`, `api/routers/recs.py` | `components/Shelf.tsx`, `routes/index.tsx`, `account/Personalisation.tsx` | `ui/home/`, `data/home/` |
| Playlisty | `playlists/service.py`, `api/routers/playlists.py` | `playlists/`, `routes/playlists.$playlistId.tsx` | `ui/playlists/`, `data/playlists/` |
| Obserwowanie i feed | `follows/service.py`, `api/routers/follows.py` | `lib/follow.ts`, `routes/users.$userId.tsx` | `ui/profile/`, `data/users/` |
| Komentarze | `comments/service.py`, `api/routers/comments.py` | `components/Comments.tsx` | `ui/social/CommentsSection.kt` |
| Zgłoszenia, blokady, moderacja | `moderation/`, `visibility.py`, `api/routers/moderation.py`, `admin.py`, `admin_users.py`, `admin.py` (CLI) | `safety/`, `admin/`, `routes/admin.*` | `ui/safety/ReportDialog.kt`, `ui/settings/MyReportsScreen.kt` |
| Regulamin i teksty prawne | `legal/`, `api/routers/legal.py` | `routes/legal.$doc.tsx`, `components/TermsPrompt.tsx` | `ui/legal/`, `ui/account/TermsDialog.kt` |
| Pobieranie i aktualizacja Androida | `app_release.py`, `api/routers/app_release.py` | `download/DownloadPage.tsx`, `lib/android-download.ts` | `data/update/`, `ui/update/` |
| Języki | `accounts/email_texts.py`, `locales.py` | `i18n/locales/*.json` | `res/values-*/strings.xml` |
| Zadania okresowe | `api/routers/internal.py`, `queue.py` | – | – |

## Biblioteki

| Backend (uv, [`pyproject.toml`](backend/pyproject.toml)) | Web (pnpm, [`package.json`](web/package.json)) | Android ([`libs.versions.toml`](android/gradle/libs.versions.toml)) |
|---|---|---|
| fastapi, uvicorn | react, react-dom 19 | Kotlin 2.4, AGP 9.5, Compose BOM + Material 3 |
| pydantic-settings | @tanstack/react-router (+ router-plugin) | AndroidX core, appcompat, activity-compose, lifecycle |
| sqlalchemy[asyncio] 2, psycopg 3 | @tanstack/react-query | navigation-compose |
| alembic | zustand | Media3: exoplayer, session, datasource-okhttp, database |
| procrastinate 3.12 | tailwindcss 4, @tailwindcss/vite, clsx, tailwind-merge, class-variance-authority | WorkManager |
| boto3 | @radix-ui/react-slot, react-label | Retrofit 3, OkHttp 5, kotlinx-serialization |
| pwdlib[argon2], pyjwt[crypto] | i18next, react-i18next, detektor języka | DataStore preferences |
| httpx2, email-validator | @sentry/react | Coil 3 |
| numpy, pillow | Fonty: Figtree, Bricolage Grotesque | Credential Manager + googleid |
| structlog, sentry-sdk[fastapi] | Build: vite 8, typescript 6, @hey-api/openapi-ts | reorderable |
| essentia-tensorflow (grupa `analysis`, Linux x86_64 i macOS) | Jakość: eslint 10, typescript-eslint, prettier | kotlinx-coroutines, desugar_jdk_libs |
| Systemowo: ffmpeg / ffprobe w obrazie workera | Testy: vitest, Testing Library, jsdom, @playwright/test | openapi-generator (plugin Gradle) |
| Dev: pytest, pytest-cov, ruff, pyright, boto3-stubs | Wdrożenie: wrangler | Testy: JUnit 4, Turbine, MockWebServer, coroutines-test, testy zrzutów, Maestro |
