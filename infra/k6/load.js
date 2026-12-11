// k6 load test (#44, D-026): browse, search, stream URL and upload against a running API,
// 50 virtual users in all. Run `prepare.py` first (see README.md). Environment: BASE_URL,
// DURATION (steady state of the three read scenarios, default 2m).
import http from 'k6/http'
import { check, sleep } from 'k6'
import { get, post, pick, tokenOfVu, trackIds, tinyWav, tags, count429 } from './lib.js'

const DURATION = __ENV.DURATION || '2m'

export const options = {
  scenarios: {
    browse: { executor: 'constant-vus', vus: 15, duration: DURATION, exec: 'browse' },
    search: { executor: 'constant-vus', vus: 15, duration: DURATION, exec: 'search' },
    stream: { executor: 'constant-vus', vus: 15, duration: DURATION, exec: 'stream' },
    // Each VU uploads 20 files one after the other and stops; the track ends at `complete`
    // (uploaded, queued). No worker runs, so this measures the API, not the analyzer.
    upload: {
      executor: 'per-vu-iterations',
      vus: 5,
      iterations: 20,
      maxDuration: '5m',
      exec: 'upload',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
    rate_limited: ['count==0'],
    // JSON endpoints of the API: p95 under 300 ms. The PUT to storage has no threshold.
    'http_req_duration{scenario:browse}': ['p(95)<300'],
    'http_req_duration{scenario:search}': ['p(95)<300'],
    'http_req_duration{scenario:stream}': ['p(95)<300'],
    'http_req_duration{step:createTrack}': ['p(95)<300'],
    'http_req_duration{step:complete}': ['p(95)<300'],
    // Report only (a threshold is what makes k6 keep the sub-metric for the summary).
    'http_req_duration{step:put}': ['max>=0'],
    // Request counts per scenario (a scenario that did not run fails here).
    'http_reqs{scenario:browse}': ['count>0'],
    'http_reqs{scenario:search}': ['count>0'],
    'http_reqs{scenario:stream}': ['count>0'],
    'http_reqs{scenario:upload}': ['count>0'],
  },
}

const GENRES = ['Electronic', 'Rock', 'Hip Hop', 'Jazz', 'Pop', 'Funk / Soul', 'Classical', 'Reggae']
// The terms of backend/tests/integration/test_search_benchmark.py: title words, a tag, an
// artist, the genre and style words, and typos.
const QUERIES = [
  'midnight',
  'velvet dreams',
  'neon highway',
  'dreams',
  'nova collective',
  'lofi',
  'jazz fusion',
  'techno',
  'midngiht',
  'velvte dreams',
  'tehcno',
]

export function browse() {
  const token = __VU % 2 === 0 ? tokenOfVu() : undefined
  get('/genres', { token, step: 'genres' })
  get('/bpm-buckets', { token, step: 'bpmBuckets' })
  const first = get('/tracks?sort=new&limit=20', { token, step: 'listTracks' })
  const cursor = first.status === 200 ? first.json('next_cursor') : null
  if (cursor) {
    get(`/tracks?sort=new&limit=20&cursor=${encodeURIComponent(cursor)}`, {
      token,
      step: 'listTracks',
      name: 'GET /tracks?cursor',
    })
  }
  const bpm = 80 + Math.floor(Math.random() * 6) * 20
  get(`/tracks?genre=${encodeURIComponent(pick(GENRES))}&bpm_min=${bpm}&bpm_max=${bpm + 19}`, {
    token,
    step: 'listTracks',
    name: 'GET /tracks?genre&bpm',
  })
  sleep(0.5 + Math.random())
}

export function search() {
  const token = __VU % 2 === 0 ? tokenOfVu() : undefined
  const q = encodeURIComponent(pick(QUERIES))
  get(`/search?q=${q}`, { token, step: 'search', name: 'GET /search?q' })
  const genre = encodeURIComponent(pick(GENRES))
  get(`/search?q=${q}&genre=${genre}&bpm_min=90&bpm_max=140`, {
    token,
    step: 'search',
    name: 'GET /search?q&genre&bpm',
  })
  sleep(0.5 + Math.random())
}

export function stream() {
  const id = pick(trackIds)
  const response = get(`/tracks/${id}/stream`, {
    token: tokenOfVu(),
    step: 'stream',
    name: 'GET /tracks/{id}/stream',
  })
  // The presigned URL is not fetched: that load belongs to the storage provider.
  check(response, {
    'stream has a url': (r) => r.status === 200 && typeof r.json('url') === 'string',
  })
  sleep(0.5 + Math.random())
}

const WAV = tinyWav()

export function upload() {
  const token = tokenOfVu()
  const created = post(
    '/tracks',
    { title: `k6 load ${__VU}-${__ITER}`, content_type: 'audio/wav' },
    { token, step: 'createTrack', expect: 201 },
  )
  if (created.status !== 201) return
  const draft = created.json()
  const put = http.put(draft.upload.url, WAV, {
    headers: draft.upload.headers,
    tags: tags('put', 'PUT original'),
  })
  count429(put)
  check(put, { 'put 200': (r) => r.status === 200 })
  if (put.status === 200) {
    post(`/tracks/${draft.track.id}/complete`, undefined, { token, step: 'complete' })
  }
  sleep(1)
}

const ROWS = [
  ['browse', 'http_req_duration{scenario:browse}', 'http_reqs{scenario:browse}'],
  ['search', 'http_req_duration{scenario:search}', 'http_reqs{scenario:search}'],
  ['stream URL', 'http_req_duration{scenario:stream}', 'http_reqs{scenario:stream}'],
  ['upload: create draft', 'http_req_duration{step:createTrack}', null],
  ['upload: complete', 'http_req_duration{step:complete}', null],
  ['upload: PUT to storage (not gated)', 'http_req_duration{step:put}', null],
]

function milliseconds(value) {
  return value === undefined ? '-' : `${value.toFixed(1)} ms`
}

function markdown(data) {
  const metric = (name) => data.metrics[name]
  const lines = [
    '| Scenario | Requests | p50 | p95 | max | p95 < 300 ms |',
    '|---|---|---|---|---|---|',
  ]
  for (const [label, duration, requests] of ROWS) {
    const trend = metric(duration)
    if (!trend) continue
    const checks = Object.entries(trend.thresholds || {}).filter(([expr]) => expr.includes('p(95)'))
    const verdict = checks.length ? (checks.every(([, t]) => t.ok) ? 'pass' : 'FAIL') : 'n/a'
    const count = requests && metric(requests) ? metric(requests).values.count : '-'
    lines.push(
      `| ${label} | ${count} | ${milliseconds(trend.values.med)} | ${milliseconds(trend.values['p(95)'])} | ${milliseconds(trend.values.max)} | ${verdict} |`,
    )
  }
  const failed = metric('http_req_failed')
  const limited = metric('rate_limited')
  const all = metric('http_reqs')
  lines.push(
    '',
    `Requests: ${all.values.count} (${all.values.rate.toFixed(1)}/s). ` +
      `Failed: ${(failed.values.rate * 100).toFixed(2)} %. ` +
      `429 answers: ${limited ? limited.values.count : 0}. ` +
      `Checks passed: ${(metric('checks').values.rate * 100).toFixed(2)} %.`,
  )
  return lines.join('\n') + '\n'
}

export function handleSummary(data) {
  const table = markdown(data)
  return {
    stdout: table,
    'k6-summary.json': JSON.stringify(data, null, 2),
    'k6-summary.md': table,
  }
}
