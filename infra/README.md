# infra

Deployment and environment files that are not application code (D-012). Each arrives with its issue:

| What | Issue |
|---|---|
| `r2-cors.json`, `r2-lifecycle.json` (bucket rules) | #8 |
| `fly.api.toml`, `fly.worker.toml` | #47 |
| Cloudflare Pages Function proxying `/api/*` to the API (D-023) | #30 |
| `compose.prod.yaml` with Caddy for the VPS move | #52 |

There is no local compose stack: developer machines run native commands and CI uses service containers (D-031). Configuration comes only from environment variables (D-006); no file here holds a secret.
