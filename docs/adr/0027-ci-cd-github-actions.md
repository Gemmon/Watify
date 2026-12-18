# D-027. CI/CD on GitHub Actions with a free-tier deploy

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)
- Amended: 2026-12-03 (D-031): images are built on Fly's remote builders at deploy time instead of being pushed to Fly's registry from CI, deploy runs from `deploy.yml` after a green CI on main, and secrets are repository secrets because GitHub Free has no environment secrets for a private repository.
- Amended: 2026-12-18 ([D-096](0096-android-distribution-from-the-website.md)): "signed AAB to Play internal testing on version tags" reads "signed APK and version manifest to R2 on version tags"; the rest stays.

## Context

Private repository on GitHub Free (about 2,000 Linux minutes/month, 500 MB packages); deploy targets Fly.io, Cloudflare Pages and Neon (D-006).

## Decision

Pull requests: path-filtered jobs per component plus one always-running `ci-gate` job; Docker builds with buildx and the GitHub Actions cache. Main branch: build the API and worker images once, push them to Fly's registry tagged with the commit SHA, run Alembic migrations as Fly's release command, deploy API and worker, deploy the web build with `wrangler pages deploy`, then smoke-test `/api/healthz` for the new SHA. Rollback = redeploy the previous SHA tag. Android: build and test on PRs; signed AAB to Play internal testing on version tags (superseded by D-096: signed APK and version manifest to R2). Security: Dependabot, Semgrep Free, Trivy on images (fail on fixable HIGH/CRITICAL), gitleaks. No hosted staging in the free phase: the compose stack in CI is the staging gate. Secrets live in a GitHub `production` environment.

## Reason

Fits the minute budget (estimated about 1,200 of 2,000 per month), avoids GHCR's private quota, and keeps one artifact per commit from test to production.

## Alternatives considered

- GHCR for images (500 MB private quota)
- Hosted staging environment (exceeds Fly's 3-machine free cap)
- CodeQL (needs a paid licence on private repos)

## Consequences

- When moving to the VPS, images move to GHCR (with retention) or the repo becomes public; decided in the migration runbook.
- If required checks are unavailable on private Free repos, merges rely on the ci-gate check and review discipline.

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
- <https://docs.docker.com/build/ci/github-actions/cache/>
