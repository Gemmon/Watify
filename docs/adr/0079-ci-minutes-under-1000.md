# D-079. Keep Actions under 1,000 billed minutes a month

- Status: accepted
- Date: 2026-12-16
- Decided by: the owner in issue #125
- Log: [decisions log](../decisions-log.md)

## Context

The estimate after D-057 was about 1,750 billed minutes per month. Full CI on direct pushes to `main`, nightly CI, and redeploying all three parts after every green push accounted for much of the remaining cost.

## Decision

- Compare branch pushes with their merge base on `main`. On `main`, compare with the newest green ancestor so a failing push stays in scope until CI succeeds. Run everything on force pushes or when the comparison is unavailable. Reuse verified-merge results for jobs and steps that passed on the same tree. Keep `ci-gate` as the required verdict (D-040, D-057).
- Run gitleaks on every push. Select Semgrep on application code changes and Trivy on lockfile or Gradle changes. Run all three scans weekly, along with full CI on a commit that has yet to pass a weekly run. Schedule CI for Monday at 02:17 UTC. Set Dependabot version updates to monthly (D-044).
- Compare each deploy part with what is live. Deploy a part when it changed or its baseline is unknown. A deploy workflow or script change selects every part, as does a manual deploy. Run Cron daily at 03:17 UTC (D-047).
- Use two Playwright workers in CI. Share the 10,000-track seed between Search and For you benchmarks. Use `--no-ablation` in CI to omit the extra For you run without MMR. Keep the popularity comparison and performance budgets.

## Reason

Each Actions job bills at least a minute. Per-part comparisons cut repeated checks and deploys for untouched code. The weekly run still checks interactions across unchanged parts and looks for newly reported vulnerabilities in the same dependencies.

## Consequences

The [monthly estimate](../operations/ci-minutes.md#under-1000-a-month) is about 880 minutes. Actual billing will be recorded from the branch run and a docs-only push to `main`. Periodic recovery can take up to a day on the new Cron cadence.
