# D-030. Project commands run through docker compose

- Status: superseded by D-031 (2026-12-03: no Docker on developer machines; CI runs the infrastructure-backed checks)
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

The team works on Windows; make is not installed by default there; rig's AGENTS.md needs exact run, test and lint commands.

## Decision

The repository's commands are docker compose invocations: `docker compose up --build --wait` (run locally), `docker compose -f compose.test.yaml run --rm tests` (tests), `docker compose -f compose.test.yaml run --rm lint` (typecheck and lint). Components may document native commands too.

## Reason

Identical on Windows, macOS, Linux and in CI; no extra task runner to install.

## Alternatives considered

- Makefile (needs make on Windows)
- just (extra install)

## Consequences

- The compose dev and test stacks are among the first issues, because every other command depends on them.

## Sources

- [AGENTS.md](../../AGENTS.md)
