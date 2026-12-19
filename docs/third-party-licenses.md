# Licenses

Watify is free software. Its source code, the whole repository, is licensed under the **GNU Affero General Public License, version 3 or later** (AGPL-3.0-or-later). You can read, run, change and share it under that licence.

- Source code: [github.com/Gemmon/Watify](https://github.com/Gemmon/Watify)
- Licence text: [LICENSE](https://github.com/Gemmon/Watify/blob/main/LICENSE) in the repository, or [gnu.org/licenses/agpl-3.0](https://www.gnu.org/licenses/agpl-3.0.html)

Watify is a non-commercial project. The audio-analysis models below are licensed for non-commercial use only, so Watify has no paid features and earns no money.

## Components that analyse and process audio

| Component | What Watify uses it for | Licence | Author |
|---|---|---|---|
| [Essentia](https://essentia.upf.edu/) (`essentia-tensorflow` 2.1b6) | Reads the audio of an uploaded track and runs the models below on the server to find its genre, tempo (BPM) and sound embedding | AGPL-3.0 | Music Technology Group, Universitat Pompeu Fabra (MTG-UPF), Barcelona |
| [Discogs-EffNet](https://essentia.upf.edu/models.html#discogs-effnet) model weights | Turns a track into an embedding used for genre and for recommendations | CC BY-NC-SA 4.0 (non-commercial only) | MTG-UPF |
| [Genre Discogs400](https://essentia.upf.edu/models.html#genre-discogs400) model weights | Names the 400 Discogs music styles a track is closest to | CC BY-NC-SA 4.0 (non-commercial only) | MTG-UPF |
| [TempoCNN](https://essentia.upf.edu/models.html#tempocnn) model weights (`deepsquare-k16-3`) | Estimates a track's tempo | CC BY-NC-SA 4.0 (non-commercial only) | MTG-UPF, after the TempoCNN method of Hendrik Schreiber and Meinard Müller |
| Discogs genre and style taxonomy (400 styles under 15 genres) | The names Watify shows and groups tracks by; it comes with the Genre Discogs400 model | The style names are facts from the Discogs database, whose data Discogs releases under CC0 (public domain, [data.discogs.com](https://data.discogs.com/)) | [Discogs](https://www.discogs.com/) |
| [FFmpeg](https://ffmpeg.org/) (the Debian package, version 7.1) | Converts uploaded audio into the streaming formats and decodes it for analysis; it runs as a separate program and is not linked into Watify | GPL-2.0-or-later (Debian builds it with the GPL parts enabled) | The FFmpeg developers |

The models are downloaded from [essentia.upf.edu/models](https://essentia.upf.edu/models/) when the server image is built, and checked against a fixed SHA-256 hash. Their licence is [Creative Commons Attribution-NonCommercial-ShareAlike 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/): you may share and adapt them for non-commercial purposes, with credit to MTG-UPF, under the same licence. No changes were made to the weights.

## Not used

Chromaprint (`fpcalc`) and the AcoustID service are planned for duplicate and copyright detection but are not part of Watify yet. This page will list them when they are.

## Software libraries

Watify is built on open-source libraries, for example FastAPI, SQLAlchemy, React, TanStack Router and Query, Tailwind CSS, Jetpack Compose and Retrofit. They are used under their own licences (MIT, BSD, Apache-2.0 and similar permissive terms); each is named with its licence in the lock files of the repository (`backend/uv.lock`, `web/pnpm-lock.yaml`, `android/gradle/libs.versions.toml`).

## Offer of the source

If you use Watify over a network, the AGPL gives you the right to get the source code of the version you are talking to. It is always the code in the repository above; the version you use is the latest commit of the `main` branch unless the repository says otherwise.
