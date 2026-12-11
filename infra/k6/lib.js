// Shared parts of the k6 load test (#44): base URL, the data `prepare.py` wrote, request
// helpers and the 429 counter. The base URL defaults to a local API; the workflow starts one
// in the job, and nothing here points at a hosted environment.
import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'
import { SharedArray } from 'k6/data'

export const BASE_URL = (__ENV.BASE_URL || 'http://127.0.0.1:8000').replace(/\/$/, '')

export const tokens = new SharedArray('tokens', () => JSON.parse(open('./tokens.json')))
export const trackIds = new SharedArray('tracks', () => JSON.parse(open('./tracks.json')))

// Every 429 the API answers; the threshold in load.js is zero (limits must not shape the test).
export const rateLimited = new Counter('rate_limited')

export function pick(list) {
  return list[Math.floor(Math.random() * list.length)]
}

// The access token of this VU's user (VUs share users; a token works for any number of VUs).
export function tokenOfVu() {
  return tokens[(__VU - 1) % tokens.length]
}

export function authHeaders(token) {
  return token ? { Authorization: `Bearer ${token}` } : {}
}

// `step` tags the request for thresholds and the summary; `name` groups URLs with ids.
export function tags(step, name) {
  return { step, name: name || step }
}

export function count429(response) {
  if (response.status === 429) rateLimited.add(1)
}

// GET `path` and check it answered 200; returns the response.
export function get(path, { token, step, name, expect = 200 } = {}) {
  const response = http.get(`${BASE_URL}${path}`, {
    headers: authHeaders(token),
    tags: tags(step, name),
  })
  count429(response)
  check(response, { [`${step} ${expect}`]: (r) => r.status === expect })
  return response
}

export function post(path, body, { token, step, expect = 200 } = {}) {
  const response = http.post(`${BASE_URL}${path}`, body === undefined ? null : JSON.stringify(body), {
    headers: { ...authHeaders(token), 'Content-Type': 'application/json' },
    tags: tags(step),
  })
  count429(response)
  check(response, { [`${step} ${expect}`]: (r) => r.status === expect })
  return response
}

// A minimal valid WAV (RIFF header, 16-bit mono, 1 KiB of silence). `complete` only looks at
// the first bytes and the size; the worker that would decode it does not run in this test.
export function tinyWav() {
  const data = 1024
  const buffer = new ArrayBuffer(44 + data)
  const view = new DataView(buffer)
  const ascii = (offset, text) => {
    for (let i = 0; i < text.length; i++) view.setUint8(offset + i, text.charCodeAt(i))
  }
  ascii(0, 'RIFF')
  view.setUint32(4, 36 + data, true)
  ascii(8, 'WAVE')
  ascii(12, 'fmt ')
  view.setUint32(16, 16, true)
  view.setUint16(20, 1, true) // PCM
  view.setUint16(22, 1, true) // mono
  view.setUint32(24, 22050, true)
  view.setUint32(28, 44100, true)
  view.setUint16(32, 2, true)
  view.setUint16(34, 16, true)
  ascii(36, 'data')
  view.setUint32(40, data, true)
  return buffer
}
