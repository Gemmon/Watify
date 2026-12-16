import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { setSession, signOut } from '../lib/session'
import {
  abandonUnsubmitted,
  discardDraft,
  monitorUploads,
  pickAudio,
  retryUpload,
  submitUpload,
  useUpload,
} from './manager'

const api = vi.hoisted(() => ({
  createTrack: vi.fn(),
  discardTrackUpload: vi.fn(),
  completeTrackUpload: vi.fn(),
  updateTrack: vi.fn(),
  logout: vi.fn(),
}))
vi.mock('../api/generated', () => api)
const send = vi.hoisted(() => vi.fn())
vi.mock('./transfer', () => ({ sendSingle: send }))
const saved = vi.hoisted(() => ({
  canResumeUploads: vi.fn(),
  lockUpload: vi.fn(),
  ownerUploadIds: vi.fn(),
  removeOwnerUploads: vi.fn(),
  removeSavedUpload: vi.fn(),
}))
vi.mock('./saved-uploads', () => saved)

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
    saved.removeSavedUpload.mockResolvedValue(undefined)
    saved.removeOwnerUploads.mockResolvedValue(undefined)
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
      expect(useUpload.getState().handoffs[0]?.id).toBe('draft')
    })
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    abandonUnsubmitted()
    transfer.release()
    await vi.waitFor(() => {
      expect(useUpload.getState().resultId).toBe('draft')
    })
    const [handoff] = useUpload.getState().handoffs
    expect(handoff).toMatchObject({ id: 'draft', owner: 'owner' })
    expect(typeof handoff?.at).toBe('number')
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

  it('discards the matching local draft only after stopping its transfer', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    submitUpload(submission)
    await vi.waitFor(() => {
      expect(api.updateTrack).toHaveBeenCalledOnce()
    })
    const signal = (send.mock.calls[0]?.[0] as { signal: AbortSignal }).signal
    api.discardTrackUpload.mockImplementation(() => {
      expect(signal.aborted).toBe(true)
      return Promise.resolve()
    })
    expect(useUpload.getState().activeDrafts).toMatchObject([{ id: 'draft', owner: 'owner' }])
    await discardDraft('draft', 'owner')
    expect(useUpload.getState().activeDrafts).toEqual([])
    expect(api.discardTrackUpload).toHaveBeenCalledWith({
      path: { track_id: 'draft' },
      throwOnError: true,
    })
    transfer.release()
    await transfer.pending
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
  })

  it.each([204, 404])(
    'clears a saved non-current draft after DELETE returns %s',
    async (status) => {
      vi.stubGlobal('indexedDB', {})
      saved.canResumeUploads.mockReturnValue(true)
      saved.lockUpload.mockResolvedValue(true)
      api.discardTrackUpload.mockImplementation(() => {
        expect(saved.removeSavedUpload).not.toHaveBeenCalled()
        return Promise.resolve()
      })
      if (status === 404) api.discardTrackUpload.mockRejectedValueOnce({ status })
      await expect(discardDraft('saved-draft', 'owner')).resolves.toBeUndefined()
      expect(saved.removeSavedUpload).toHaveBeenCalledExactlyOnceWith('saved-draft')
    },
  )

  it('keeps a saved non-current draft when DELETE fails', async () => {
    vi.stubGlobal('indexedDB', {})
    const error = { status: 409 }
    api.discardTrackUpload.mockRejectedValueOnce(error)
    await expect(discardDraft('saved-draft', 'owner')).rejects.toBe(error)
    expect(saved.removeSavedUpload).not.toHaveBeenCalled()
  })

  it('reports a successful discard even if browser storage fails', async () => {
    vi.stubGlobal('indexedDB', {})
    saved.removeSavedUpload.mockRejectedValueOnce(new Error('IndexedDB unavailable'))
    await expect(discardDraft('saved-draft', 'owner')).resolves.toBeUndefined()
    expect(saved.removeSavedUpload).toHaveBeenCalledExactlyOnceWith('saved-draft')
  })
})
