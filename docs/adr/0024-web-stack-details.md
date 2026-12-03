# D-024. Web stack details

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

D-003 chose a React + Vite SPA; the libraries around it decide how fast the team moves.

## Decision

React with TypeScript (strict), Vite, pnpm; TanStack Router (typed routes) and TanStack Query; API client generated with openapi-ts (hey-api) from `backend/openapi.json`; Tailwind CSS with shadcn/ui (Radix) components; a Zustand store for the player queue; one HTMLAudioElement in the root layout with the Media Session API for OS media keys; waveform drawn on canvas from peaks JSON; Vitest + Testing Library + MSW for unit tests, Playwright for E2E; Sentry browser SDK.

## Reason

Typed end to end from the OpenAPI contract, small dependency set, and a player that survives navigation by design.

## Alternatives considered

- React Router instead of TanStack Router
- Redux Toolkit
- wavesurfer.js for the waveform
- MUI or Mantine components

## Consequences

- Generated client code is never edited by hand; CI fails if it is stale.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- <https://github.com/hey-api/openapi-ts>
