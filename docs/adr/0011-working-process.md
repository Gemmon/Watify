# D-011. Working process: rig, crew and rook-loop with Claude Code

- Status: accepted
- Date: 2026-11-22
- Decided by: user (asked for /rig, /crew and /loop; chose Claude Code as the only harness; approved the ./verify done condition)
- Log: [decisions log](../decisions-log.md)

## Context

The user asked to plan Watify with the rig, crew and loop skills, and named Claude Code as the only harness working on the repo.

## Decision

One instruction file `AGENTS.md` (Claude Code reads it through `CLAUDE.md` = `@AGENTS.md`); shared skills in `.agents/skills/` (split-plan); plans are split into GitHub issues only after human review; one worker per issue with model and effort chosen per issue and a closing comment; delegated research and writing jobs follow crew (roster, five-block briefs, sha256 receipts, results in `results/`); planning work ends only when `./verify` exits 0 (rook-loop done-check).

## Reason

Keeps every agent on the same rules, makes delegated results checkable, and makes done a command instead of a feeling.

## Alternatives considered

- Ad-hoc prompts without a shared instruction file
- Codex or Cursor as additional harnesses (not used now)

## Consequences

- `./verify` is read-only and must be approved by the user in their own terminal before the Stop hook runs it.
- Each closed issue ends with `worker: <harness> · <model> · <effort>`.

## Sources

- [AGENTS.md](../../AGENTS.md)
- [ROSTER.md](../../ROSTER.md)
