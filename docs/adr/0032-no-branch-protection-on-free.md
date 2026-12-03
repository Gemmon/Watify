# D-032. No branch protection while the repository is private on GitHub Free

- Status: accepted
- Date: 2026-12-03
- Decided by: user, through the fallback already approved in plan.md § 14 ("ci-gate plus review discipline, or GitHub Pro for the owner") and D-031's consequences; confirmed by spike #3, which refuted assumption 7
- Log: [decisions log](../decisions-log.md)

## Context

D-027 made `ci-gate` "the one check to require", which assumes branch protection or a ruleset can require it. The repository is private (D-007) and owned by a personal account on GitHub Free. Spike #3 ([docs/spikes/001-free-tier.md § 7](../spikes/001-free-tier.md#7-branch-protection-on-a-private-repository-under-github-free)) checked it on 2026-12-03:

- `gh api repos/Gemmon/Watify/rulesets` and `.../rules/branches/main` answer HTTP 403 "Upgrade to GitHub Pro or make this repository public to enable this feature".
- `main` reports `"protected": false`.
- GitHub's plans page lists "Protected branches" for private repositories only under GitHub Pro.

## Decision

- No branch protection and no rulesets on Gemmon/Watify while it is private on GitHub Free; nothing enforces `ci-gate` at merge time.
- Merge rule for people and agents: merge into `main` only when the branch's latest `ci-gate` is green; agents never push to `main` directly. Work reaches `main` through pull requests or integration branches (D-031).
- The deploy guard stays as built: `deploy.yml` runs only after a green CI run on `main` and smoke-tests the exact commit (D-031), so a bad merge does not reach users. It turns `main` red instead.
- `ci-gate` keeps its name and shape, so it can be made required the day protection becomes available.
- Revisit, by buying GitHub Pro for the owner (about $4 a month), when either of these happens: someone outside the core team gets write access, or a red `main` reaches a deploy attempt more than once.

## Reason

The feature is not available on the current plan, and the two ways to get it (Pro, or a public repository) are a cost or a reversal of D-007. For a small team with a deploy that already refuses red builds, written discipline plus the deploy guard covers the risk at $0.

## Alternatives considered

- GitHub Pro for the owner: enables protected branches and required checks on private repositories, at a monthly cost. Kept as the revisit step.
- Make the repository public: free protection and unlimited standard-runner minutes, but reverses D-007 and exposes code under AGPL and non-commercial model terms before the licensing review (D-005).
- Move the repository to a GitHub Free organization: the docs only promise branch restrictions for public repositories there, so it does not help a private one.

## Consequences

- A red `ci-gate` can still be merged by mistake; `main` then shows red CI and no deploy follows until it is fixed.
- Closing comments and reviews should mention the green `ci-gate` run of the merged commit.
- #45 ("ci-gate is the one check to require") documents the merge rule instead of a protection setting until D-032 is revisited.

## Sources

- [Spike 001, § 7](../spikes/001-free-tier.md#7-branch-protection-on-a-private-repository-under-github-free)
- [GitHub's plans](https://docs.github.com/en/get-started/learning-about-github/githubs-plans) (read 2026-12-03)
- [D-007](0007-private-repository.md), [D-027](0027-ci-cd-github-actions.md), [D-031](0031-push-to-deploy-without-local-docker.md)
