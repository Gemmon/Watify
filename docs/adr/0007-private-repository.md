# D-007. Private GitHub repository

- Status: accepted
- Date: 2026-11-22
- Decided by: user (research: results/ops-researcher.md sections 1, 2, 8)
- Log: [decisions log](../decisions-log.md)

## Context

Repository visibility changes CI cost and tooling on GitHub Free.

## Decision

The GitHub repository Gemmon/Watify stays private.

## Reason

User's choice. Consequences accepted with it: GitHub Free gives ~2,000 Linux Actions minutes/month ($12 compute) and 500 MB package storage / 1 GB transfer, so CI uses path filters and layer caching, deploy images go to Fly's registry instead of GHCR during the free phase, SAST uses Semgrep Free instead of CodeQL (CodeQL on private repos needs a paid licence), Android-only mobile needs no macOS minutes. AGPL (Essentia) obligations must be reviewed before Watify is opened to people outside the team.

## Alternatives considered

- Public repository (unlimited standard-runner minutes, free CodeQL and GHCR)

## Consequences

- Branch protection and required checks are, to our knowledge, not available on private repositories under GitHub Free (to verify in the CI issue); the team relies on the ci-gate check and review discipline, or upgrades the owner to GitHub Pro.
- Minutes budget: about 1,200 of 2,000 minutes/month expected (plan.md section 14).

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
- <https://docs.github.com/en/billing/managing-billing-for-your-products/about-billing-for-github-actions>
