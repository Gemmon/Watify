# web

The Watify web client: a React single-page app with TypeScript (strict) and Vite (D-003, D-024). Later issues add TanStack Router and Query, Tailwind with shadcn/ui, and the API client generated from `backend/openapi.json` into `src/api/generated/` (never hand-edit it).

## Native commands

Node.js 22 or newer and pnpm. The pnpm version is pinned in `package.json` (`packageManager`); `corepack pnpm` runs exactly that version without a global install.

```sh
corepack pnpm install      # dependencies
corepack pnpm dev          # dev server on http://localhost:5173
corepack pnpm lint         # eslint (type-aware)
corepack pnpm format:check # prettier
corepack pnpm typecheck    # tsc
corepack pnpm build        # production build into dist/
```

TypeScript stays on 6.0 until typescript-eslint supports 7.

The project-wide commands run through Docker; see the root [README](../README.md).
