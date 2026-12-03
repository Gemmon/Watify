# D-003. Web frontend: React + Vite single-page app

- Status: accepted
- Date: 2026-11-22
- Decided by: user
- Log: [decisions log](../decisions-log.md)

## Context

The team wants React. A music app needs a player that keeps playing across page navigation. Public SEO matters little at under 1k users.

## Decision

Web frontend: React + Vite single-page app.

## Reason

Team picked React; a static build hosts free on Cloudflare Pages; a persistent audio player across navigation is trivial in an SPA; SEO for public track pages is not needed at <1k users.

## Alternatives considered

- Next.js App Router (SSR/SEO, needs a Node runtime or an OpenNext adapter)
- SvelteKit

## Consequences

- Public track pages are not server-rendered; link previews (Open Graph) for shared tracks need a small Pages Function later if wanted.
- Web details are in D-024.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
