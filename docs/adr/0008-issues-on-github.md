# D-008. Issues live in GitHub issues

- Status: accepted
- Date: 2026-11-22
- Decided by: user
- Log: [decisions log](../decisions-log.md)

## Context

rig's split-plan publishes a plan as issues after human review; issues must live in exactly one place.

## Decision

Issues live as GitHub issues on Gemmon/Watify, published only after the user approves the split table (rig split-plan).

## Reason

One board the team already has; links from commits and PRs. gh on this machine must first be logged in to github.com (`gh auth login --hostname github.com`).

## Alternatives considered

- Markdown files in docs/issues/

## Consequences

- docs/plan/issues.md keeps the approved split table with a link per published issue; GitHub holds issue state.

## Sources

- [.agents/skills/split-plan/SKILL.md](../../.agents/skills/split-plan/SKILL.md)
