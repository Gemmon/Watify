import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { setSession, signOut } from '../lib/session'
import {
  abandonUnsubmitted,
  monitorUploads,
  pickAudio,
  retryUpload,
  submitUpload,
  useUpload,
} from './manager'

const api = vi.hoisted(() => ({
  createTrack: vi.fn(),
  completeTrackUpload: vi.fn(),
  updateTrack: vi.fn(),
  logout: vi.fn(),
}))
vi.mock('../api/generated', () => api)
const send = vi.hoisted(() => vi.fn())
vi.mock('./transfer', () => ({ sendSingle: send }))

const ownerToken = () => 'header.' + btoa(JSON.stringify({ sub: 'owner' })) + '.signature'
const file = (name = 'audio.wav') => new File(['audio'], name, { type: 'audio/wav' })
const submission = { details: { title: 'Track', publish_when_ready: true }, cover: null }

function heldTransfer() {
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  return { pending, release }
}

describe('web upload manager', () => {
  let stop: () => void

  beforeEach(() => {
    vi.resetAllMocks()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))
    setSession(ownerToken(), 900)
    stop = monitorUploads()
    api.createTrack.mockResolvedValue({
      data: { track: { id: 'draft' }, upload: { url: 'https://storage.example/upload' } },
    })
    api.updateTrack.mockResolvedValue({})
    api.completeTrackUpload.mockResolvedValue({})
    send.mockResolvedValue(undefined)
  })

  afterEach(async () => {
    await signOut()
    stop()
    vi.unstubAllGlobals()
  })

  it('saves details while the first PUT is still pending', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    submitUpload(submission)
    await vi.waitFor(() => {
      expect(api.updateTrack).toHaveBeenCalledOnce()
    })
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    abandonUnsubmitted()
    transfer.release()
    await vi.waitFor(() => {
      expect(useUpload.getState().resultId).toBe('draft')
    })
  })

  it('waits for Upload even when all bytes have arrived', async () => {
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
      expect(useUpload.getState().sending).toBe(false)
    })
    expect(api.updateTrack).not.toHaveBeenCalled()
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    submitUpload(submission)
    await vi.waitFor(() => {
      expect(useUpload.getState().resultId).toBe('draft')
    })
    expect(send).toHaveBeenCalledOnce()
  })

  it('aborts and discards a replaced file', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    const signal = (send.mock.calls[0]?.[0] as { signal: AbortSignal }).signal
    pickAudio(file('replacement.wav'))
    expect(signal.aborted).toBe(true)
    expect(fetch).toHaveBeenCalledWith(
      '/api/tracks/draft',
      expect.objectContaining({ method: 'DELETE' }),
    )
    transfer.release()
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(2)
    })
  })

  it('tries completion after a transfer error and renews an expired link on the same draft', async () => {
    send.mockRejectedValueOnce(new Error('PUT interrupted'))
    api.completeTrackUpload.mockRejectedValueOnce({
      type: 'https://watify.app/problems/upload-url-expired',
    })
    pickAudio(file())
    await vi.waitFor(() => {
      expect(useUpload.getState().error).toBeInstanceOf(Error)
    })
    submitUpload(submission)
    await vi.waitFor(() => {
      expect(useUpload.getState().resultId).toBe('draft')
    })
    expect(api.createTrack).toHaveBeenCalledOnce()
    expect(send).toHaveBeenLastCalledWith(expect.objectContaining({ retry: true }))
    expect(api.completeTrackUpload).toHaveBeenCalledTimes(2)
  })

  it('preserves the form and does not complete when PATCH fails offline', async () => {
    api.updateTrack.mockRejectedValueOnce(new Error('Offline'))
    pickAudio(file())
    submitUpload(submission)
    await vi.waitFor(() => {
      expect(useUpload.getState().error).toBeInstanceOf(Error)
    })
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    expect(useUpload.getState().file?.name).toBe('audio.wav')
    retryUpload()
    await vi.waitFor(() => {
      expect(useUpload.getState().resultId).toBe('draft')
    })
    expect(api.updateTrack).toHaveBeenCalledTimes(2)
  })

  it('stops uploads and clears the view on logout', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    const signal = (send.mock.calls[0]?.[0] as { signal: AbortSignal }).signal
    await signOut()
    expect(signal.aborted).toBe(true)
    expect(useUpload.getState().file).toBeNull()
    transfer.release()
  })
})
