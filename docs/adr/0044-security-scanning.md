# D-044. Security scans run on every push as jobs that `ci-gate` needs

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

D-027 and plan.md § 14 name the security set: Dependabot for uv, npm, gradle, docker and actions; Semgrep Free; Trivy; gitleaks. D-040 keeps CI on the push trigger only and makes `ci-gate` the single verdict. D-007 rules out CodeQL on a private repository (it needs a paid licence), and D-031 means no image is pushed from CI.

## Decision

- `.github/dependabot.yml` opens weekly version updates for `uv` (`/backend`), `npm` (`/web` for pnpm, and `/` for the root `package-lock.json`), `gradle` (`/android`), `docker` (`/backend`, the two Dockerfiles) and `github-actions` (`/`). Minor and patch updates of one ecosystem are grouped into one PR; major updates get one PR each.
- Three jobs in `ci.yml`, none path-filtered, all listed in `ci-gate`'s `needs`:
  - `gitleaks`: gitleaks-action on a full-history checkout, so it scans the commits of the push.
  - `semgrep`: Semgrep 1.188.0 with the public `p/python`, `p/typescript` and `p/react` rule packs over `backend/src`, `web/src` and `web/functions`; any finding fails the job.
  - `trivy`: a filesystem scan of the lockfiles for HIGH and CRITICAL vulnerabilities that have a fix (`ignore-unfixed`). No image is built or pushed by this job.
- Every action is pinned by full commit SHA with its version in a comment, as the existing jobs are.
- A Semgrep finding that is a false positive is suppressed on the line above the call with `# nosemgrep: <rule>` and a comment that says why, never by excluding the path.

## Reason

Dependency updates arrive as reviewable PRs without a manual check. Secrets are caught on the push that adds them. Scans on the push trigger fit D-040, and a job that `ci-gate` needs is the only way a red scan turns the one verdict red. Filesystem Trivy covers the lockfiles without a registry push, which D-031 forbids.

## Alternatives considered

- CodeQL: needs a paid licence on a private repository (D-007).
- Trivy on the built images: the images job builds them but does not push; scanning them needs a load and a second build step. Deferred until the image set settles; the filesystem scan is the MVP gate.
- Path-filtered scans: a secret or a vulnerable lockfile can be added outside the filters, and each scan costs about a minute.
- `pull_request` trigger for the scans: rejected by D-040.
- Semgrep findings left non-blocking: a scanner nobody reads is not a control.

## Consequences

- Each scan job adds at least one billed minute to every run; the measured cost is in [ci-minutes.md](../operations/ci-minutes.md).
- Semgrep and Trivy fetch rules and vulnerability data from the internet at run time, so a new upstream finding can turn a green branch red without a code change. The Semgrep version is pinned in the workflow and changes through a reviewed commit.
- Dependabot's docker ecosystem is documented for a file named `Dockerfile`; whether it also reads `Dockerfile.api` and `Dockerfile.worker` is confirmed only by the first Dependabot run.
- Held-back updates (2026-12-07): `.github/dependabot.yml` ignores Python minor and major updates (essentia-tensorflow ships only cp314 wheels, #76) and TypeScript major updates (typescript-eslint does not support TypeScript 7 yet, #78). Each ignore names its reason and when to lift it.

## Sources

- [D-007](0007-private-repository.md), [D-027](0027-ci-cd-github-actions.md), [D-031](0031-push-to-deploy-without-local-docker.md), [D-040](0040-ci-trigger-and-gate-rules.md)
- [GitHub: supported Dependabot ecosystems](https://docs.github.com/en/code-security/dependabot/ecosystems-supported-by-dependabot/supported-ecosystems-and-repositories) (lists `uv`, `gradle`, `docker`, `github-actions`, `npm`)
