# D-103. Licensing review (#29): non-commercial, the whole repository under AGPL-3.0-or-later, models stay non-commercial

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner, 2026-12-19, closing #29
- Log: [decisions log](../decisions-log.md)
- Amends: D-005 (the review it required is done) and D-007 (the source is published instead of kept private)

## Context

D-005 uses the Essentia code (AGPL-3.0) and the Essentia/Discogs-EffNet model weights (CC BY-NC-SA 4.0) and says a licensing review must close before Watify opens beyond the team or earns money. #29 asked the owner to choose: stay non-commercial and closed, open the worker source, swap the analyzer (#13), or request a UPF licence. The AGPL has a network clause: a program that users talk to over a network must offer them its source, including the changes made to it. The worker runs Essentia on the server, so closed source and an open service do not go together.

## Decision

- **Watify stays non-commercial.** No paid features, no ads, no income from the service.
- **The code is published under AGPL-3.0-or-later, the whole repository (layout A):** backend, web, Android, infrastructure files and docs, under one `LICENSE`. This was chosen over AGPL for the backend only with MIT for the clients.
- **The Essentia models stay non-commercial** (CC BY-NC-SA 4.0). There is no licence from UPF, and the analyzer swap (#13) is not needed now.
- **The apps show it.** The web footer and the Android settings (About) have a "Source code" link to <https://github.com/Gemmon/Watify> and a "Licenses" page, `/legal/licenses` on the web, which lists the third-party components. Its text is [docs/third-party-licenses.md](../third-party-licenses.md).

## Reason

- One licence for the whole repository is the simplest thing to state, to check and to keep: no file-by-file split between "AGPL" and "MIT" parts, and a contributor does not have to ask which licence their change falls under.
- The clients talk to the AGPL backend over its own API and are written by the same team, so a permissive licence on them would buy nothing now. If a client is ever reused elsewhere, its licence can be changed by its authors (the team), which is a decision for then.
- Publishing the source meets the AGPL network clause for the worker in the plainest way and fits a non-commercial project with a small team.
- The models are the part that stops any income. Keeping Watify non-commercial keeps them legal at no cost.

## Alternatives considered

- AGPL for the backend only, MIT (or Apache-2.0) for web and Android: lets the clients be reused freely, but needs two licences, a boundary to keep and a statement about generated API clients.
- Stay closed: the AGPL would then need a UPF commercial licence for Essentia or the analyzer swap, and the worker could not run as a public service.
- Swap the analyzer now (librosa, Beat This!, LAION-CLAP, #13): weaker genre results, and unneeded while Watify stays non-commercial.
- Request a UPF licence: only needed for money.

## Consequences

- **Any monetisation needs a new decision first**, and with it the analyzer swap (#13) or a licence from UPF for the models. The AGPL code is not a barrier to income by itself; the model licence is.
- The repository has been public on GitHub since 2026-11-22, so D-007's "private" no longer holds and the "Source code" link works at once. A public repository without a licence gave nobody the right to use the code; the LICENSE file now does.
- `LICENSE` (the AGPL-3.0 text), `license = "AGPL-3.0-or-later"` in `backend/pyproject.toml` and `web/package.json`, and a License section in the README.
- Third-party notices are kept in one file, `docs/third-party-licenses.md`, bundled into the web app and shown at `/legal/licenses`; Android opens that page in the browser. A new third-party component that ships in Watify is added there in the same pull request.
- Not used yet, so not listed as in use: Chromaprint (`fpcalc`) and AcoustID (D-019). When they arrive, the notices and the AcoustID terms (non-commercial without a paid plan) are reviewed again.
- FFmpeg (Debian's build, GPL-2.0-or-later) runs as a separate program in the worker image and is not linked into Watify's code.
- Contributions are accepted under the same licence.
- Not legal advice; the owner reviewed the choice.

## Sources

- <https://www.gnu.org/licenses/agpl-3.0.html>
- <https://essentia.upf.edu/licensing_information.html>
- <https://creativecommons.org/licenses/by-nc-sa/4.0/>
- [D-005](0005-audio-ml-non-commercial-essentia.md), [D-007](0007-private-repository.md), [D-019](0019-duplicate-and-copyright-detection.md)
