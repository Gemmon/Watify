receipt: sha256 bfe7e830365e5d5ae9f942c6488ee93fd40559fd94b41813b5d5a3324032837b

# Watify audio analysis options (researched 2026-11-22)

Method note: facts below come from primary pages (PyPI JSON, GitHub, Hugging Face model cards, vendor pages) fetched 2026-11-22 through a summarising fetch tool, so exact wording of licence files was not always visible. Where a page did not state something, it is marked "unconfirmed". I did NOT run any benchmark: every CPU-time figure is unconfirmed unless a source is given. No page I read contained instructions aimed at me.

## Summary
- Commercial-safe stack with clean licences: librosa (ISC) or Beat This! (MIT) for tempo, Chromaprint (MIT code, LGPL 2.1 as a whole) for duplicates, pgvector (PostgreSQL License) for storage. 
- The best-known music tagging stack (Essentia code AGPL-3.0, Essentia models, MAEST, Discogs-EffNet, madmom models) is CC BY-NC-SA 4.0 for weights: NOT commercial-use without a proprietary licence from UPF/MTG (request by mtg-info@upf.edu; terms and price unconfirmed).
- MERT and MuQ weights are CC BY-NC 4.0: no commercial use. LAION-CLAP is CC0 on the repo and the HF page; training data (LAION-Audio-630k, AudioSet) provenance is a residual risk.
- Open, permissive 2026 candidates for embeddings: HeartCLAP (Apache 2.0 repo-wide as of 2026-01-20; the page does not name HeartCLAP weights individually: unconfirmed) and EmbeddingGemma 2 (Apache 2.0, 2026-10-06; general audio, not music-tuned). Neither has music accuracy evidence I could find.
- Genre: no commercial-safe, off-the-shelf music genre head was confirmed. Commercial route = LAION-CLAP zero-shot or train a small classifier head on permissive embeddings with data you are licensed to use, or buy the UPF licence.
- Fingerprinting: Chromaprint is for near-identical audio only (its README says so). AcoustID web service is free for non-commercial use only (commercial sign-up at acoustid.biz). Copyright detection of covers/remixes needs a paid service (ACRCloud has 14-day trial only; Audible Magic not researched: unconfirmed).
- Vectors: pgvector (v0.8.7 referenced by README) is enough up to ~1M tracks if one embedding per track; dedicated DB is not needed at this scale (no clean 1M x 768 benchmark found; run your own).
- Packaging: essentia-tensorflow latest wheels are CPython 3.14 and Linux x86_64 only (no arm64 Linux wheel in the latest release); madmom and aubio have no wheels on PyPI and are stale (2018 / 2019).
- Python-centric team: everything runs natively. TypeScript-centric team: run a small Python (FastAPI) analysis worker or ONNX/ffmpeg-based tools; Chromaprint's fpcalc is a CLI usable from any language.

## 1. BPM / tempo detection (plus key, loudness, duration)

| Option | Code licence | Weights licence | Commercial OK? | Evidence of accuracy | CPU time / 3 min | Packaging | Latest release seen |
|---|---|---|---|---|---|---|---|
| librosa `beat_track` / `tempo` | ISC (PyPI) | none (no ML weights) | Yes | Classic Ellis dynamic-programming tracker; no accuracy figure found on its page (unconfirmed) | unconfirmed (CPU only, no GPU) | pure Python + numpy/numba; 1.0.1 requires Python >=3.12 | 1.0.1, 2026-11-12 |
| Essentia `RhythmExtractor2013` (also key, loudness, duration) | AGPL-3.0 (commercial licence from UPF available) | none for classical algorithms | Only with commercial licence, or if you accept AGPL (network-use copyleft) | doc page not retrievable (404); unconfirmed | unconfirmed; C++ core, CPU | `essentia` wheel latest 2.1b6.dev1438 (2026-05-19), full wheel list unconfirmed; `essentia-tensorflow` latest wheels CPython 3.14 only: macOS arm64/x86_64, Linux x86_64 (~278 MiB) | 2.1b6.dev1438 on PyPI; GitHub "latest release" is v2.0.1 (2014) so PyPI dev builds are the real channel |
| Essentia TempoCNN (Schreiber and Mueller) | AGPL-3.0 runtime; TempoCNN author code at github.com/hendriks73/tempo-cnn (licence unconfirmed) | Essentia-hosted models: CC BY-NC-SA 4.0 | No (NC) without UPF licence | Third-party table (arXiv 2109.01607) lists GiantSteps Acc1 73.0 / Acc2 89.3; slides: 74.2% Acc1 combined over seven sets (secondary sources) | unconfirmed | needs essentia-tensorflow | models page undated |
| Beat This! (CPJKU, ISMIR 2024) | MIT | MIT (README: some training files are copyrighted/limited CC; "assess for your use") | Yes, per README; training-data caveat noted | paper tables not reproduced on README (unconfirmed numbers) | third-party Rust port author: Python reference on Apple M4 CPU 5.1 s for a 4:32 MP3 (indicative only, not official) | PyTorch >=2.0; ffmpeg for non-wav; its DBN option needs madmom | no tagged release seen; PyPI package exists (version/date unconfirmed) |
| madmom | BSD | models/data CC BY-NC-SA 4.0 (commercial: contact G. Widmer) | Code yes, models no | not retrieved (unconfirmed) | unconfirmed | sdist only on PyPI, 0.16.1 (PyPI upload 2018-11-14); Beat This README says PyPI version supports only Python <3.10 and numpy <1.20 | 0.16.1, 2018 (GitHub not archived, no releases listed) |
| aubio | GPL-3.0+ | none | Only if you comply with GPL (copyleft) | unconfirmed | unconfirmed | sdist only for 0.4.9 (2019-02-08) | 0.4.9, 2019 (older than 18 months) |

Key, loudness (LUFS) and duration: librosa has chroma-based key heuristics (no accuracy evidence found). For LUFS the commercial-safe route is ffmpeg `loudnorm`/`ebur128` filters (FFmpeg licence not researched: unconfirmed). Essentia has key/loudness extractors but carries the AGPL question.

Recommendation
- (a) $0 hobby: Essentia (AGPL and CC BY-NC-SA are fine for non-commercial) with RhythmExtractor2013 or TempoCNN; or just librosa for the simplest install.
- (b) Commercial-safe: Beat This! (MIT) for beats then derive BPM from beat intervals (my suggestion, not tested), with librosa `tempo` as cheap fallback and a confidence flag from agreement between the two. 
- Would change if: you buy the UPF commercial licence (then Essentia/TempoCNN are fine) or an own benchmark on your catalogue shows librosa octave errors (half/double tempo) are unacceptable.

## 2. Genre classification (and mood, instrument, danceability tags)

| Option | Code licence | Weights licence | Commercial OK? | Evidence of accuracy | CPU time / 3 min | Packaging | Maintenance |
|---|---|---|---|---|---|---|---|
| Essentia Discogs-EffNet + Genre Discogs400 head (400 styles under 15 genre headings) | AGPL-3.0 | CC BY-NC-SA 4.0 ("proprietary licence upon request") | No without UPF licence | models page shows no metrics (unconfirmed); points to papers | unconfirmed; TensorFlow, CPU-capable; 16 kHz input | essentia-tensorflow wheels: Linux x86_64 only in latest, ~278 MiB | wheel 2026-05-19 |
| Essentia mood/danceability/instrument heads (Approachability, Engagement, Arousal-valence, Danceability, Mood Happy/Sad/Aggressive/Relaxed/Party, MTG-Jamendo mood/instrument, Voice/instrumental) | AGPL-3.0 | CC BY-NC-SA 4.0 (heads on top of embeddings) | No without licence | no metrics on page (unconfirmed) | unconfirmed | same | same |
| MAEST (86.9M params, 400 Discogs styles, 5 s to 30 s variants, 16 kHz) | AGPL-3.0 | CC BY-NC-SA 4.0 per HF card | No without licence | abstract: "best performance among open models in music tagging" (arXiv 2309.16418, 2023-09-28); no numbers retrieved | unconfirmed; README says mel-spectrograms extracted with torchaudio on GPU; GPU not strictly required (unconfirmed) | Python 3.10 / 3.12.9 tested; `trust_remote_code=True` on HF | 122 commits, last date unconfirmed |
| LAION-CLAP zero-shot genre ("This audio is a <genre> song.") | CC0 repo | CC0 (HF page tag; repo empty model card) | Yes by licence text; training-data provenance unconfirmed | GTZAN zero-shot 71% (music_audioset ckpt), 69% (music_speech), 51% (music_speech_audioset), per README | unconfirmed; 48 kHz input; PyTorch | README pins very old torch (1.11) and Python 3.10: install pain | pip laion-clap 1.1.7, 2025-05-04 |
| MERT-v1-330M probe | repo not checked | CC BY-NC 4.0 | No | not retrieved | unconfirmed; 330M params, 24 kHz, `trust_remote_code` | PyTorch + transformers | n/a |
| Own head trained on permissive embeddings (CLAP/HeartCLAP) | yours | yours | Yes if your labelled data is licensed | needs your own evaluation | head is trivial CPU | none | n/a |

Taxonomy: Discogs 400 styles grouped under 15 headings (Blues, Brass & Military, Children's, Classical, Electronic, Folk/World/Country, Funk/Soul, Hip Hop, Jazz, Latin, Non-Music, Pop, Reggae, Rock, Stage & Screen) is the most usable two-level taxonomy found, with `Genre---Style` labels. Using the label list inside a commercial product may need a separate check of Discogs data terms (unconfirmed). MusicBrainz genre list as an alternative: not researched (unconfirmed).

Recommendation
- (a) $0 hobby: Essentia + Discogs-EffNet Genre Discogs400 plus mood/danceability heads. Group by the 15 top-level headings, keep top-3 styles with scores.
- (b) Commercial-safe: either buy the UPF licence (models and Essentia code both), or use CLAP zero-shot over your own short genre list and let users confirm/override tags to build a licensed training set for a later head. Treat CLAP zero-shot accuracy (GTZAN 51-71%) as weak.
- Would change if: UPF quotes an acceptable price/terms (unconfirmed), or you obtain a permissively licensed genre dataset.

## 3. Audio embeddings (sounds-like and recommendations)

| Option | Code licence | Weights licence | Commercial OK? | Dim / size | Evidence | CPU / GPU | Packaging / maintenance |
|---|---|---|---|---|---|---|---|
| Essentia Discogs-EffNet embedding | AGPL-3.0 | CC BY-NC-SA 4.0 | No without licence | dim not on page (unconfirmed) | trained on Discogs style prediction | CPU OK, time unconfirmed | essentia-tensorflow constraints above |
| MAEST layer-7 embedding | AGPL-3.0 | CC BY-NC-SA 4.0 | No without licence | 2304-d (README) | paper claim only | unconfirmed | as above |
| LAION-CLAP (HTSAT-base, music ckpts) | CC0 | CC0 (HF page) | Yes by licence text | dim unconfirmed | GTZAN zero-shot 51-71%; data not released for copyright reasons | unconfirmed; GPU helps | old torch pins; latest pip 1.1.7 (2025-05-04) |
| Microsoft CLAP (msclap) | MIT | not stated on repo page (unconfirmed) | unconfirmed | n/a | n/a | n/a | repo archived/read-only; weights 2022, 2023, clapcap |
| MERT-v1-330M | n/a | CC BY-NC 4.0 | No | 1024-d per layer, 25 layers, 75 Hz frames; 330M params | trained on up to 160k hours, sources not stated | GPU recommended (my judgement; unconfirmed) | `trust_remote_code` |
| MuQ / MuQ-MuLan | MIT | CC BY-NC 4.0; MuQ-MuLan-large repo weights file was reportedly deleted from HF (unconfirmed) | No | ~700M params; 24 kHz | openly released ckpt trained on Million Song Dataset, may underperform the paper | unconfirmed | secondary-source info |
| HeartCLAP (2026) | Apache 2.0 | repo says Apache 2.0 "for this repo and all related model weights" (2026-01-20); HeartCLAP not individually named | Likely yes: unconfirmed | size unconfirmed | no accuracy found | unconfirmed | new, no evidence |
| EmbeddingGemma 2 (Google, 2026-10-06) | Apache 2.0 | Apache 2.0 | Yes | 768-d (128/256/512 via Matryoshka); 740M total, 300M audio encoder; audio up to 5.5 min | general audio (MAEB); not music-specific | unconfirmed | very new |

Recommendation
- (a) $0 hobby: Essentia Discogs-EffNet or MAEST embeddings: good for "sounds-like" among the lot, same install as genre.
- (b) Commercial-safe: start with LAION-CLAP music checkpoint (CC0) for embeddings; evaluate HeartCLAP and EmbeddingGemma 2 on a 200-track listening test before committing. Also add collaborative signals (listen history) early; content embeddings are a cold-start fallback.
- Would change if: licence of UPF models is bought (then Discogs-EffNet), or HeartCLAP weights licence is confirmed and it wins your test.

## 4. Duplicate and copyrighted-upload detection

| Option | Code licence | Data/service terms | Commercial OK? | What it detects | Cost / limits | Packaging | Maintenance |
|---|---|---|---|---|---|---|---|
| Chromaprint + `fpcalc` | MIT own code; "as a whole" LGPL 2.1 because of bundled FFmpeg parts; GPL if built with FFTW (README) | n/a | Yes (comply with LGPL; link/ship notices) | near-identical audio; README: "not a general purpose audio fingerprinting solution", trades robustness for speed | free | prebuilt fpcalc for Linux arm64/x86_64, macOS, Windows x86_64 | v1.6.2, 2026-10-15 |
| AcoustID web service (lookup against MusicBrainz catalogue) | n/a | free for non-commercial only; commercial via acoustid.biz; max 3 requests/s; user key needed for submissions; data licence page 404 (unconfirmed) | Only via commercial plan (price unconfirmed) | identifies known released recordings in the open database | free non-commercial | HTTP API | page undated |
| ACRCloud Copyright Compliance | proprietary | 14-day free trial, pay per recognition, no public prices on page | Yes (paid) | recognises known commercial music; UGC platforms listed as an audience | no permanent free tier | HTTP API | n/a |
| Audible Magic and other rights-holder services | proprietary | not researched | unconfirmed | | | | |
| Own: exact hash + Chromaprint compare + embedding cosine | yours | n/a | Yes | exact/near duplicates only | free | | |

Recommendation
- (a) $0 hobby: fpcalc on upload; store fingerprint; compare with other uploads in your DB (Hamming-style comparison on the fingerprint array); optional AcoustID lookups for personal use.
- (b) Commercial-safe: same internal duplicate check (Chromaprint) plus a paid recognition API (ACRCloud or similar) before publishing, and a takedown process. Internal checks do not detect covers, remixes or pitched/sped-up copies.
- Would change if: legal advice or rights-holder agreements (licences, safe-harbour obligations) require a specific vendor; or AcoustID commercial terms turn out cheap enough (unconfirmed).

## 5. Storing and querying embeddings: pgvector vs dedicated

| Aspect | pgvector (PostgreSQL License; v0.8.7 per README, release date unconfirmed; Python client 0.5.1, 2026-10-09, MIT) | Dedicated (example Qdrant) |
|---|---|---|
| Index | HNSW and IVFFlat; `vector` index limit 2,000 dims, `halfvec` 4,000, `bit` 64,000 | own HNSW, quantisation |
| Raw size per vector | float32: 4 x dims + 8 bytes; halfvec: 2 x dims + 8 | similar |
| 10k tracks (768-d) | ~31 MB raw (computed from README formula); trivial, even exact scan | overkill |
| 100k tracks | ~310 MB raw; HNSW fits in a small instance's RAM | optional |
| 1M tracks | ~3.1 GB raw float32 (halfvec ~1.5 GB) plus HNSW graph overhead (size unconfirmed); fits a 8-16 GB instance; HNSW build time grows (one test: ~11 min at 1.18M x 100-d, unrelated setup) | single node fine; better tail latency in one vendor test at 50M scale |
| Evidence | No neutral 1M x 768 benchmark found; vendor tests conflict (Tiger Data, 50M x 768: Qdrant p50 30.75 ms vs 31.07 ms; Qdrant higher QPS in that test) | same sources, vendor-biased |
| Ops | one database for users, tracks, vectors, filters (genre/BPM filters in SQL) | second system to sync |
| Free / cheap hosting | Neon free: 1 GB/project, pgvector on all plans, Launch about $15/month typical; Supabase free 500 MB (pauses after 1 week idle), Pro from $25/month (pgvector support not stated on pricing page; unconfirmed there) | Qdrant free cluster: 0.5 vCPU, 1 GB RAM, 4 GB disk, no HA; paid usage-based, no dollar price on page |

Budget fit (hosting of DB only; analysis compute is extra): $0 = Neon/Supabase free or local Postgres (stays under 1 GB for roughly 100k tracks of 768-d: ~310 MB raw plus index, tight); about $25 = Supabase Pro or Neon Launch or small VPS Postgres; about $100 = larger managed Postgres or a dedicated VM; a dedicated vector DB is not needed in any of these.

Recommendation
- (a) $0 hobby: Postgres + pgvector, halfvec, HNSW, 256-768 dims. 
- (b) Commercial-safe: same; record `model_id` and `model_version` with every vector.
- Would change if: >5-10M vectors, many per-track vectors (segment-level), strict p99 latency under heavy filtering, or measured recall/build time on your data fails.

## Pipeline sketch
1. Upload: client sends file directly to object storage (signed URL; do not log URL), API row `track(status=uploaded)`.
2. Validate and transcode: ffmpeg to a canonical analysis copy (mono, 16 kHz for Essentia/MAEST, 24 kHz for MERT/MuQ, 48 kHz for CLAP; resample once per model) and a streaming copy (AAC/Opus, HLS). Cap duration/size.
3. Queue a job (Postgres-backed queue or Redis; worker scalable to zero).
4. Analyse in a Python worker: duration, tempo (+confidence), key, LUFS, Chromaprint fingerprint, embedding(s), genre/mood tags. TypeScript teams: keep this worker in Python behind a queue, API stays in TS.
5. Duplicate check: fingerprint equality/near match against DB, then optional external recognition API; set status `published` / `held_for_review`.
6. Store: one `analysis` table keyed (track_id, analyser, model_id, model_version) with JSONB tags and a `vector`/`halfvec` column; HNSW index per model.
7. Re-analysis on model change: new version inserted next to old; backfill job by batch from the stored canonical analysis copy (keep it, or re-transcode); build new HNSW index; switch reads by config flag; drop the old version after comparing recommendation metrics.

## Risks and open questions
- Licensing is the main risk: Essentia code (AGPL), Essentia/MAEST/madmom weights (CC BY-NC-SA), MERT/MuQ (CC BY-NC). A commercial UPF licence's price and terms are unconfirmed. Not legal advice.
- CLAP's CC0 label sits on models trained on data the project says it cannot release for copyright reasons; legal exposure of training data is unassessed.
- No CPU timing per 3-minute track was confirmed for any option; benchmark on the target CPU (including arm64) before sizing.
- Accuracy numbers found are sparse and mostly secondary (TempoCNN, CLAP GTZAN). Run your own evaluation on a labelled sample.
- essentia-tensorflow latest wheels: CPython 3.14 only and no Linux arm64; older releases may differ (unconfirmed). Docker on arm64 may need a source build.
- AcoustID data licence page and Essentia RhythmExtractor doc page returned 404 when fetched; unconfirmed from those.
- Copyright detection duties (notice-and-takedown, rights-holder licensing for streaming) are outside this job.
- Third-party fetch tool summarised pages; some licence statements ("MIT" for Microsoft CLAP, "CC0" for LAION) were read from sidebars, not licence texts.
- Instruction-like text found in sources: none.

## Sources
- https://pypi.org/pypi/librosa/json · librosa 1.0.1, ISC, Python >=3.12, 2026-11-12 · seen 2026-11-22
- https://pypi.org/pypi/essentia-tensorflow/json · AGPL-3.0, wheels CPython 3.14 (macOS, Linux x86_64), 2026-05-19 · 2026-11-22
- https://pypi.org/pypi/essentia/json · essentia AGPL-3.0, 2.1b6.dev1438 · 2026-11-22
- https://api.github.com/repos/MTG/essentia/releases/latest · GitHub latest release v2.0.1 (2014) · 2026-11-22
- https://essentia.upf.edu/licensing_information.html · AGPL code, commercial licence from UPF, models CC BY-NC-SA / proprietary on request · 2026-11-22
- https://essentia.upf.edu/models.html · model families, 16 kHz input, 400 Discogs styles / 15 headings, CC BY-NC-SA · 2026-11-22
- https://raw.githubusercontent.com/MTG/essentia-models/master/LICENSE · CC BY-NC-SA 4.0 text for models · 2026-11-22
- https://pypi.org/pypi/madmom/json · 0.16.1, 2018, BSD + CC BY-NC-SA, sdist only · 2026-11-22
- https://github.com/CPJKU/madmom · BSD code, NC models, commercial: contact Widmer · 2026-11-22
- https://pypi.org/pypi/aubio/json · 0.4.9, 2019-02-08, GPLv3+, no wheels · 2026-11-22
- https://github.com/aubio/aubio · GPLv3, no releases listed · 2026-11-22
- https://github.com/CPJKU/beat_this · MIT code and weights, requirements · 2026-11-22
- https://pypi.org/project/beat-this/ (via search result) · official PyPI package; third-party Rust port timing (indicative) · 2026-11-22
- https://ismir2018.ismir.net/doc/pdfs/141_Paper.pdf and https://arxiv.org/pdf/2109.01607 (via search) · TempoCNN paper; secondary accuracy table · 2026-11-22
- https://github.com/palonso/MAEST · AGPL-3.0 code, 2304-d embedding, Python versions · 2026-11-22
- https://huggingface.co/mtg-upf/discogs-maest-30s-pw-129e · CC BY-NC-SA 4.0 weights, 86.9M params · 2026-11-22
- https://arxiv.org/abs/2309.16418 · MAEST paper, 2023-09-28 · 2026-11-22
- https://github.com/LAION-AI/CLAP · CC0, music checkpoints, GTZAN zero-shot, install pins · 2026-11-22
- https://huggingface.co/lukewys/laion_clap · CC0 tag · 2026-11-22
- https://pypi.org/pypi/laion-clap/json · 1.1.7, 2025-05-04, CC0 · 2026-11-22
- https://github.com/microsoft/CLAP · MIT, archived · 2026-11-22
- https://huggingface.co/m-a-p/MERT-v1-330M · CC BY-NC 4.0, 330M, 24 kHz · 2026-11-22
- https://github.com/tencent-ailab/MuQ and https://huggingface.co/OpenMuQ/MuQ-MuLan-large (via search result) · MIT code, CC BY-NC weights, weights file deleted (unconfirmed) · 2026-11-22
- https://github.com/HeartMuLa/heartlib · HeartCLAP, Apache 2.0 licence update 2026-01-20 · 2026-11-22
- https://blog.google/innovation-and-ai/technology/developers-tools/embeddinggemma-2/ · EmbeddingGemma 2, Apache 2.0, audio, 2026-10-06 · 2026-11-22
- https://github.com/acoustid/chromaprint · purpose and limits (near-identical audio) · 2026-11-22
- https://raw.githubusercontent.com/acoustid/chromaprint/master/LICENSE.md · MIT own code, LGPL 2.1 as a whole · 2026-11-22
- https://acoustid.org/chromaprint · v1.6.2, 2026-10-15, fpcalc prebuilt binaries · 2026-11-22
- https://api.github.com/repos/acoustid/chromaprint/releases/latest · v1.6.2 published 2026-10-15 · 2026-11-22
- https://acoustid.org/webservice · non-commercial free, commercial via acoustid.biz, 3 req/s · 2026-11-22
- https://www.acrcloud.com/music-recognition/ · UGC audience, 14-day trial, pay per use · 2026-11-22
- https://github.com/pgvector/pgvector · index types, dimension limits, storage formula, v0.8.7 · 2026-11-22
- https://raw.githubusercontent.com/pgvector/pgvector/master/LICENSE · PostgreSQL License · 2026-11-22
- https://pypi.org/pypi/pgvector/json · python client 0.5.1, 2026-10-09, MIT · 2026-11-22
- https://qdrant.tech/pricing/ · free 0.5 vCPU / 1 GB / 4 GB, usage-based paid · 2026-11-22
- https://supabase.com/pricing · free 500 MB, Pro from $25/month · 2026-11-22
- https://neon.com/pricing · free 1 GB/project, pgvector included, Launch pay-as-you-go · 2026-11-22
- https://www.tigerdata.com/blog/pgvector-vs-qdrant (via search; vendor, corroboration only) · 50M x 768 comparison · 2026-11-22
