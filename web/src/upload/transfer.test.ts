import { beforeEach, describe, expect, it, vi } from 'vitest'
import { sendMultipart } from './transfer'

const api = vi.hoisted(() => ({ signTrackUploadParts: vi.fn(), renewTrackUpload: vi.fn() }))
vi.mock('../api/generated', () => api)
const put = vi.hoisted(() => vi.fn())
vi.mock('./put', async (original) => ({
  ...(await original<typeof import('./put')>()),
  putFile: put,
}))
const { StorageRefusal } = await import('./put')

const MINUTE = 60_000
const file = new File(['aaaabbbbcccc'], 'audio.wav', { type: 'audio/wav' })
const part = (n: number, round: string) => ({
  part_number: n,
  offset: (n - 1) * 4,
  size_bytes: 4,
  url: `https://storage.example/${round}/${String(n)}`,
})
const plan = (round: string, parts: number[], expiresInMs: number) => ({
  data: {
    part_count: 3,
    size_bytes: 12,
    arrived: [1, 2, 3].filter((n) => !parts.includes(n)),
    draft_expires_at: new Date(Date.now() + 24 * 60 * MINUTE).toISOString(),
    expires_at: new Date(Date.now() + expiresInMs).toISOString(),
    missing: parts.map((n) => part(n, round)),
  },
})
const urls = () => put.mock.calls.map(([target]) => (target as { url: string }).url)

describe('sendMultipart', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    put.mockResolvedValue(undefined)
  })

  it('asks for new part URLs before the ones in hand expire', async () => {
    // Each answer is made when it is asked for, on the test's clock.
    api.signTrackUploadParts
      .mockImplementationOnce(() => Promise.resolve(plan('old', [1, 2, 3], 15 * MINUTE)))
      .mockImplementationOnce(() => Promise.resolve(plan('new', [2, 3], 15 * MINUTE)))
    let now = Date.now()
    const clock = vi.spyOn(Date, 'now').mockImplementation(() => now)
    put.mockImplementationOnce(() => {
      // The first part takes 14 minutes on a slow connection.
      now += 14 * MINUTE
      return Promise.resolve()
    })
    await sendMultipart('draft', file, new AbortController().signal, () => undefined)
    clock.mockRestore()
    expect(api.signTrackUploadParts).toHaveBeenCalledTimes(2)
    expect(urls()).toEqual([
      'https://storage.example/old/1',
      'https://storage.example/new/2',
      'https://storage.example/new/3',
    ])
  })

  it('retries a part once with new URLs after a 403, and fails on a second one', async () => {
    api.signTrackUploadParts
      .mockResolvedValueOnce(plan('old', [1, 2], 15 * MINUTE))
      .mockResolvedValueOnce(plan('new', [1, 2], 15 * MINUTE))
      .mockResolvedValueOnce(plan('newer', [2], 15 * MINUTE))
    put
      .mockRejectedValueOnce(new StorageRefusal(403))
      .mockResolvedValueOnce(undefined)
      .mockRejectedValueOnce(new StorageRefusal(403))
      .mockRejectedValueOnce(new StorageRefusal(403))
    await expect(
      sendMultipart('draft', file, new AbortController().signal, () => undefined),
    ).rejects.toThrow('HTTP 403')
    expect(urls()).toEqual([
      'https://storage.example/old/1',
      'https://storage.example/new/1',
      'https://storage.example/new/2',
      'https://storage.example/newer/2',
    ])
  })

  it('does not retry other refusals', async () => {
    api.signTrackUploadParts.mockResolvedValueOnce(plan('old', [1], 15 * MINUTE))
    put.mockRejectedValueOnce(new StorageRefusal(500))
    await expect(
      sendMultipart('draft', file, new AbortController().signal, () => undefined),
    ).rejects.toThrow('HTTP 500')
    expect(api.signTrackUploadParts).toHaveBeenCalledOnce()
  })
})
