# D-001. Project context: small-team MVP, under 1k users, free-first budget

- Status: accepted
- Date: 2026-11-22
- Decided by: user
- Log: [decisions log](../decisions-log.md)

## Context

Watify needs a complexity ceiling before any technology is chosen: who builds it, for how many users, on what budget.

## Decision

Project context: small-team MVP, designed for <1k users / <10k tracks; hosting budget preferably $0, small costs acceptable when necessary.

## Reason

Sets the complexity ceiling: one Postgres, one worker pool, no dedicated search/vector infra in v1.

## Alternatives considered

- Solo/portfolio project
- Company product at scale (100k+ users)

## Consequences

- A single PostgreSQL instance holds relational data, search indexes and vectors (pgvector handles 10k-100k tracks easily).
- Free tiers are preferred; a small paid upgrade path (one VPS) is planned, not built first.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
