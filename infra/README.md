# infra

Deployment and environment files that are not application code (D-012). Each arrives with its issue:

| What | Issue |
|---|---|
| `r2-cors.json`, `r2-lifecycle.json` (bucket rules) | #8 |
| `fly.api.toml`, `fly.worker.toml` (Fly apps `watify-api` and `watify-worker`) | #47 |
| Cloudflare Pages Function proxying `/api/*` to the API (D-023) | #30 |
| `compose.prod.yaml` with Caddy for the VPS move | #52 |

### Fly apps

`flyctl` runs only in `.github/workflows/deploy.yml` (D-031), which deploys `watify-api` with `fly.api.toml` and then `watify-worker` with `fly.worker.toml`, both built on Fly's remote builders and tagged with the commit SHA.

- `fly.api.toml`: public HTTPS, scales to zero, runs `alembic upgrade head` as its `release_command`; `WORKER_WAKE_URL` points at the worker's Flycast address.
- `fly.worker.toml` (D-047): one shared-cpu-1x 1 GB machine in `fra`, reachable only at `http://watify-worker.flycast`. The deploy job creates the app on its first run, allocates the private address once and deploys with `--no-public-ips`. A `POST /wake` from the API starts the stopped machine; the process exits after `WORKER_EXIT_WHEN_IDLE_SECONDS` (120) and the machine stops with it. `auto_stop_machines = "off"`, so Fly's proxy never stops it mid-job (D-015).

Secrets are staged from GitHub repository secrets at each deploy; the owner setup is in [ci-cd.md](../docs/operations/ci-cd.md).

### Bucket rules (R2)

`r2-cors.json` allows PUT and GET (with Range) from the Pages origin and `http://localhost:5173`; edit the origin list when the Pages domain is final. `r2-lifecycle.json` aborts incomplete multipart uploads after 1 day and expires `backups/` after 14 days. Both use wrangler's format, not the S3 `PutBucketCors` format. Apply with wrangler (needs `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID`):

```sh
npx wrangler r2 bucket cors set watify-media --file infra/r2-cors.json
npx wrangler r2 bucket lifecycle set watify-media --file infra/r2-lifecycle.json
```

There is no local compose stack: developer machines run native commands and CI uses service containers (D-031). Configuration comes only from environment variables (D-006); no file here holds a secret.
