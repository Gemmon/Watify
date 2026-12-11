# k6 load test (#44, D-026, D-064)

Browse, search, stream URL and upload against a running API, about 50 virtual users. Method and results: [docs/testing/load-results.md](../../docs/testing/load-results.md).

| File | What |
|---|---|
| `prepare.py` | Registers 20 users through the console mailer's log and logs them in (`tokens.json`); gives 500 seeded tracks a `stream` file row (`tracks.json`). Both files are git-ignored: never commit them. |
| `lib.js` | Base URL, the data from `prepare.py`, request helpers, the 429 counter, a tiny WAV. |
| `load.js` | The four scenarios, the thresholds and the summary (`k6-summary.json`, `k6-summary.md`). |

## Run it in Actions (the way that counts)

Actions, Load, Run workflow (`.github/workflows/load.yml`). It starts the API inside the job on a local Postgres and SeaweedFS, seeds 10,000 tracks, runs `prepare.py` and k6, and puts the table in the job summary. There is no URL input: it cannot reach production. A run bills about 5 to 8 minutes (D-057), so start it only before the VPS move and before launch.

## Run it by hand

Against a local API on a seeded database (see `docs/operations/local-dev.md`). The API needs `MAIL_BACKEND=console`, `LOG_FORMAT=json` writing to a file, a `PROXY_SHARED_SECRET` (any value), and `REGISTER_PER_IP_PER_HOUR` and `UPLOAD_DAILY_QUOTA` raised (the production defaults would turn the test into 429s):

```sh
cd backend
uv run python -m watify.seed --tracks 10000
# start the API with the settings above, logging to $API_LOG_FILE, then:
API_URL=http://127.0.0.1:8000 PROXY_SHARED_SECRET=... API_LOG_FILE=... DATABASE_URL=... \
  uv run python ../infra/k6/prepare.py
cd ../infra/k6
BASE_URL=http://127.0.0.1:8000 k6 run load.js     # DURATION=30s for a short run
```

Access tokens last 15 minutes, so run `prepare.py` again if a run is started later. `BASE_URL` must never be a hosted environment without the owner's yes: `prepare.py` writes straight to the database it is pointed at.
