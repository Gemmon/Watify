# web

The Watify web client: a React single-page app with TypeScript (strict) and Vite (D-003, D-024). TanStack Router (file routes in `src/routes/`) and Query, Tailwind with shadcn/ui components in `src/components/ui/`, and the API client generated from `backend/openapi.json` into `src/api/generated/` (never hand-edit it; D-039).

## Native commands

Node.js 22 or newer and pnpm. The pnpm version is pinned in `package.json` (`packageManager`); `corepack pnpm` runs exactly that version without a global install.

```sh
corepack pnpm install      # dependencies
corepack pnpm dev          # dev server on http://localhost:5173
corepack pnpm lint         # eslint (type-aware)
corepack pnpm format:check # prettier
corepack pnpm typecheck    # tsc
corepack pnpm build        # production build into dist/
corepack pnpm test         # Vitest unit tests
corepack pnpm gen:api      # regenerate src/api/generated after an API change
corepack pnpm check:api    # regenerate and fail on any difference (CI runs this)
```

TypeScript stays on 6.0 until typescript-eslint supports 7.

The project-wide commands run through Docker; see the root [README](../README.md).

## Smoke test

`pnpm test:e2e` runs the Playwright journey (register, verify, log in through `/api`). It runs in CI only (job `web-e2e`), against an API started with `MAIL_BACKEND=console LOG_FORMAT=json` writing to `API_LOG_FILE`.
