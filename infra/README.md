# infra

Deployment and environment files that are not application code (D-012). Each arrives with its issue:

| What | Issue |
|---|---|
| `r2-cors.json`, `r2-lifecycle.json` (bucket rules) | #8 |
| `fly.api.toml`, `fly.worker.toml` | #47 |
| Cloudflare Pages Function proxying `/api/*` to the API (D-023) | #30 |
| `compose.prod.yaml` with Caddy for the VPS move | #52 |

### Bucket rules (R2)

`r2-cors.json` allows PUT and GET (with Range) from the Pages origin and `http://localhost:5173`; edit the origin list when the Pages domain is final. `r2-lifecycle.json` aborts incomplete multipart uploads after 1 day and expires `backups/` after 14 days. Both use wrangler's format, not the S3 `PutBucketCors` format. Apply with wrangler (needs `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID`):

```sh
npx wrangler r2 bucket cors set watify-media --file infra/r2-cors.json
npx wrangler r2 bucket lifecycle set watify-media --file infra/r2-lifecycle.json
```

There is no local compose stack: developer machines run native commands and CI uses service containers (D-031). Configuration comes only from environment variables (D-006); no file here holds a secret.
