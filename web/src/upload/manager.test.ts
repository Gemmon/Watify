import type { Transfer } from './transfer'
import type { PreparationMessage } from './prepare.worker'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { dateTimeOptions, formatDate } from '../lib/format'
import { clearSession, setSession, signOut } from '../lib/session'
import {
  abandonUnsubmitted,
  cancelUpload,
  discardDraft,
  monitorUploads,
  pickAudio,
  removeFoundCover,
  retryUpload,
  setUploadTitle,
  submitUploads,
  useUpload,
} from './manager'
import { MAX_AUDIO_BYTES } from './validate'

const api = vi.hoisted(() => ({
  createTrack: vi.fn(),
  createMultipartTrack: vi.fn(),
  discardTrackUpload: vi.fn(),
  completeTrackUpload: vi.fn(),
  updateTrack: vi.fn(),
  logout: vi.fn(),
}))
vi.mock('../api/generated', () => api)
const send = vi.hoisted(() => vi.fn())
const transferApi = vi.hoisted(() => ({
  sendMultipart: vi.fn(),
  listUploadParts: vi.fn(),
  renew: vi.fn(),
}))
vi.mock('./transfer', () => ({ sendSingle: send, ...transferApi }))
const put = vi.hoisted(() => vi.fn())
vi.mock('./put', () => ({ putFile: put }))
const saved = vi.hoisted(() => ({
  canResumeUploads: vi.fn(),
  hasUploadStorage: vi.fn(),
  readSavedUpload: vi.fn(),
  saveUpload: vi.fn(),
  lockUpload: vi.fn(),
  ownerUploadIds: vi.fn(),
  removeOwnerUploads: vi.fn(),
  removeSavedUpload: vi.fn(),
}))
vi.mock('./saved-uploads', () => saved)
const findEmbeddedCover = vi.hoisted(() => vi.fn())
vi.mock('./embedded-cover', () => ({ findEmbeddedCover }))

const ownerToken = (owner = 'owner') =>
  'header.' + btoa(JSON.stringify({ sub: owner })) + '.signature'
const file = (name = 'audio.wav') => new File(['audio'], name, { type: 'audio/wav' })
const submission = { details: { title: 'Track', publish_when_ready: true }, cover: null }

const rows = () => useUpload.getState().tasks
const row = (index: number) => {
  const found = rows()[index]
  if (!found) throw new Error(`No upload row ${String(index)}`)
  return found
}
const first = () => rows()[0]
function submitSingle() {
  setUploadTitle(row(0).id, submission.details.title)
  submitUploads(submission)
}

function heldTransfer() {
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  return { pending, release }
}

function stubPreparationWorker() {
  const worker = {
    onmessage: undefined as ((event: MessageEvent<PreparationMessage>) => void) | undefined,
    onerror: undefined as (() => void) | undefined,
    postMessage: vi.fn(),
    terminate: vi.fn(),
  }
  vi.stubGlobal(
    'Worker',
    vi.fn(function () {
      return worker
    }),
  )
  return worker
}

describe('web upload manager', () => {
  let stop: () => void

  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))
    setSession(ownerToken(), 900)
    stop = monitorUploads()
    api.createTrack.mockResolvedValue({
      data: { track: { id: 'draft' }, upload: { url: 'https://storage.example/upload' } },
    })
    api.updateTrack.mockResolvedValue({})
    api.completeTrackUpload.mockResolvedValue({})
    send.mockResolvedValue(undefined)
    findEmbeddedCover.mockResolvedValue(null)
    saved.removeSavedUpload.mockResolvedValue(undefined)
    saved.removeOwnerUploads.mockResolvedValue(undefined)
  })

  afterEach(async () => {
    await signOut()
    stop()
    vi.unstubAllGlobals()
  })

  it('uses the prepared file size and stores the same FLAC file it sends', async () => {
    const worker = stubPreparationWorker()
    const source = file()
    Object.defineProperty(source, 'size', { value: MAX_AUDIO_BYTES + 1 })
    const flac = new File(['fLaC'], 'audio.flac', { type: 'audio/flac' })
    saved.canResumeUploads.mockReturnValue(true)
    saved.hasUploadStorage.mockResolvedValue(true)
    saved.lockUpload.mockResolvedValue(true)
    saved.saveUpload.mockResolvedValue(undefined)
    api.createMultipartTrack.mockResolvedValue({ data: { track: { id: 'draft' } } })
    transferApi.sendMultipart.mockResolvedValue(undefined)

    pickAudio(source)
    submitSingle()
    await vi.waitFor(() => {
      expect(worker.postMessage).toHaveBeenCalledExactlyOnceWith(source)
    })
    expect(api.createMultipartTrack).not.toHaveBeenCalled()
    worker.onmessage?.(new MessageEvent('message', { data: { kind: 'progress', percent: 45 } }))
    expect(first()).toMatchObject({ preparing: 45, sending: false })
    worker.onmessage?.(new MessageEvent('message', { data: { kind: 'encoded', file: flac } }))

    await vi.waitFor(() => {
      expect(first()).toMatchObject({ size: flac.size, resultId: 'draft' })
    })
    expect(worker.terminate).toHaveBeenCalledOnce()
    expect(saved.hasUploadStorage).toHaveBeenCalledExactlyOnceWith(flac.size)
    expect(api.createMultipartTrack).toHaveBeenCalledExactlyOnceWith(
      expect.objectContaining({
        body: expect.objectContaining({
          content_type: 'audio/flac',
          size_bytes: flac.size,
        }) as unknown,
      }),
    )
    expect(saved.saveUpload.mock.calls.map(([copy]) => (copy as { file: File }).file)).toEqual([
      flac,
      flac,
    ])
    expect(transferApi.sendMultipart).toHaveBeenCalledExactlyOnceWith(
      'draft',
      flac,
      expect.any(AbortSignal),
      expect.any(Function),
      undefined,
    )
  })

  describe('the cover in the file (#154)', () => {
    const found = new File(['found'], 'cover.jpeg', { type: 'image/jpeg' })
    const picked = new File(['picked'], 'mine.png', { type: 'image/png' })
    const sentCovers = () => put.mock.calls.map(([, cover]) => cover as File)
    const pick = async (...names: string[]) => {
      pickAudio(names.map((name) => new File(['audio'], name, { type: 'audio/mpeg' })))
      await vi.waitFor(() => {
        expect(rows().some((item) => item.findingCover)).toBe(false)
      })
    }
    const allSent = () =>
      vi.waitFor(() => {
        expect(rows().every((item) => item.resultId)).toBe(true)
      })
    beforeEach(() => {
      transferApi.renew.mockResolvedValue({ cover_upload: { url: 'https://storage/cover' } })
      put.mockResolvedValue(undefined)
    })

    it('is shown and sent, each file with its own', async () => {
      const other = new File(['other'], 'cover.png', { type: 'image/png' })
      findEmbeddedCover.mockImplementation((file: File) =>
        Promise.resolve({ 'a.mp3': found, 'b.mp3': other }[file.name] ?? null),
      )
      await pick('a.mp3', 'b.mp3', 'c.mp3')
      expect(rows().map((item) => item.cover?.file)).toEqual([found, other, undefined])
      submitUploads(submission)
      await allSent()
      expect(sentCovers()).toHaveLength(2)
      expect(sentCovers()).toEqual(expect.arrayContaining([found, other]))
    })

    it('gives way to a cover picked in the form', async () => {
      findEmbeddedCover.mockResolvedValue(found)
      await pick('a.mp3')
      submitUploads({ ...submission, cover: picked })
      await allSent()
      expect(sentCovers()).toEqual([picked])
      expect(row(0).cover).toEqual({ file: picked, picked: true })
    })

    it('is not sent once removed', async () => {
      findEmbeddedCover.mockResolvedValue(found)
      await pick('a.mp3')
      removeFoundCover(row(0).id)
      expect(row(0).cover).toBeUndefined()
      submitUploads(submission)
      await allSent()
      expect(put).not.toHaveBeenCalled()
    })

    it('is dropped when it turns up after the submit: the form did not show it', async () => {
      let answer!: (cover: File) => void
      findEmbeddedCover.mockReturnValue(new Promise<File>((resolve) => (answer = resolve)))
      pickAudio(file())
      expect(row(0).findingCover).toBe(true)
      submitSingle()
      answer(found)
      await allSent()
      expect(row(0).cover).toBeUndefined()
      expect(put).not.toHaveBeenCalled()
    })
  })

  it('terminates preparation on cancel without creating a draft', async () => {
    const worker = stubPreparationWorker()
    pickAudio(file())
    submitSingle()
    await vi.waitFor(() => {
      expect(worker.postMessage).toHaveBeenCalledOnce()
    })
    await cancelUpload(row(0).id)
    expect(worker.terminate).toHaveBeenCalledOnce()
    expect(api.createTrack).not.toHaveBeenCalled()
    expect(api.createMultipartTrack).not.toHaveBeenCalled()
    expect(rows()).toEqual([])
  })

  it('sends the original file when the worker fails', async () => {
    const worker = stubPreparationWorker()
    const source = file()
    pickAudio(source)
    await vi.waitFor(() => {
      expect(worker.postMessage).toHaveBeenCalledOnce()
    })
    worker.onerror?.()
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ file: source }))
    })
    expect(worker.terminate).toHaveBeenCalledOnce()
  })

  it('saves details while the first PUT is still pending', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    submitSingle()
    await vi.waitFor(() => {
      expect(api.updateTrack).toHaveBeenCalledOnce()
      expect(useUpload.getState().handoffs[0]?.id).toBe('draft')
    })
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    abandonUnsubmitted()
    transfer.release()
    await vi.waitFor(() => {
      expect(first()?.resultId).toBe('draft')
    })
    const [handoff] = useUpload.getState().handoffs
    expect(handoff).toMatchObject({ id: 'draft', owner: 'owner' })
    expect(typeof handoff?.at).toBe('number')
  })

  it('waits for Upload even when all bytes have arrived', async () => {
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
      expect(first()?.sending).toBe(false)
    })
    expect(api.updateTrack).not.toHaveBeenCalled()
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    submitSingle()
    await vi.waitFor(() => {
      expect(first()?.resultId).toBe('draft')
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
      expect(first()?.error).toBeInstanceOf(Error)
    })
    submitSingle()
    await vi.waitFor(() => {
      expect(first()?.resultId).toBe('draft')
    })
    expect(api.createTrack).toHaveBeenCalledOnce()
    expect(send).toHaveBeenLastCalledWith(expect.objectContaining({ retry: true }))
    expect(api.completeTrackUpload).toHaveBeenCalledTimes(2)
  })

  it('marks a file the server turns down after sending as turned down, not sent (#158)', async () => {
    api.completeTrackUpload.mockRejectedValueOnce({
      type: 'https://watify.app/problems/upload-too-large',
      detail: 'The file is too large.',
    })
    pickAudio(file())
    submitSingle()
    await vi.waitFor(() => {
      expect(first()?.closed).toBe(true)
    })
    expect(first()).toMatchObject({ resultId: 'draft', turnedDown: true })
  })

  it('preserves the form and does not complete when PATCH fails offline', async () => {
    api.updateTrack.mockRejectedValueOnce(new Error('Offline'))
    pickAudio(file())
    submitSingle()
    await vi.waitFor(() => {
      expect(first()?.error).toBeInstanceOf(Error)
    })
    expect(api.completeTrackUpload).not.toHaveBeenCalled()
    expect(first()?.name).toBe('audio.wav')
    retryUpload(row(0).id)
    await vi.waitFor(() => {
      expect(first()?.resultId).toBe('draft')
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
    expect(rows()).toEqual([])
    transfer.release()
  })

  it('discards the matching local draft only after stopping its transfer', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    submitSingle()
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
  function uniqueDrafts() {
    api.createTrack.mockImplementation(({ body }: { body: { title: string } }) =>
      Promise.resolve({
        data: { track: { id: body.title }, upload: { url: 'https://storage.example/upload' } },
      }),
    )
  }

  it('sends two at once and carries shared details and cover to drafts created later', async () => {
    uniqueDrafts()
    const firstTransfer = heldTransfer()
    const secondTransfer = heldTransfer()
    const thirdTransfer = heldTransfer()
    send
      .mockReturnValueOnce(firstTransfer.pending)
      .mockReturnValueOnce(secondTransfer.pending)
      .mockReturnValueOnce(thirdTransfer.pending)
    const cover = new File(['cover'], 'cover.png', { type: 'image/png' })
    transferApi.renew.mockResolvedValue({ cover_upload: { url: 'https://storage.example/cover' } })
    const details = {
      tags: ['shared'],
      description: 'Shared',
      visibility: 'private' as const,
      publish_when_ready: true,
    }

    pickAudio([file('One.wav'), file('Two.wav')])
    pickAudio([file('Three.wav')])
    setUploadTitle(row(1).id, 'Edited')
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(2)
    })
    expect(api.createTrack).toHaveBeenCalledTimes(2)
    expect(rows()[2]).toMatchObject({ name: 'Three.wav', queued: true, started: false })
    submitUploads({ details, cover })
    pickAudio([file('Too late.wav')])
    expect(rows()).toHaveLength(3)
    const unload = new Event('beforeunload', { cancelable: true })
    expect(window.dispatchEvent(unload)).toBe(false)
    expect(sessionStorage.getItem('watify-upload-queue:owner')).toContain('Three.wav')

    firstTransfer.release()
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(3)
    })
    expect(put).toHaveBeenCalledTimes(1)
    expect(sessionStorage.getItem('watify-upload-queue:owner')).toBeNull()
    const thirdSend = send.mock.calls[2]?.[0] as Parameters<Transfer>[0]
    thirdSend.progress(2)
    expect(rows().map(({ percent }) => percent)).toEqual([100, 0, 40])

    secondTransfer.release()
    thirdTransfer.release()
    await vi.waitFor(() => {
      expect(rows().map(({ resultId }) => resultId)).toEqual(['One', 'Two', 'Three'])
    })
    expect(put).toHaveBeenCalledTimes(3)
    expect((put.mock.calls as unknown[][]).map((call) => call[1])).toEqual([cover, cover, cover])
    expect(
      (api.updateTrack.mock.calls as [{ body: unknown }][]).map(([options]) => options.body),
    ).toEqual(
      ['One', 'Edited', 'Three'].map((title) => ({ ...details, title, details_pending: false })),
    )
    expect(
      useUpload
        .getState()
        .handoffs.map(({ id }) => id)
        .sort(),
    ).toEqual(['One', 'Three', 'Two'])
  })

  it('frees a slot on cancel and lets a failed task retry when another slot opens', async () => {
    uniqueDrafts()
    const blocked = heldTransfer()
    const third = heldTransfer()
    const fourth = heldTransfer()
    send
      .mockImplementationOnce(
        ({ signal }: Parameters<Transfer>[0]) =>
          new Promise((_resolve, reject) => {
            signal.addEventListener(
              'abort',
              () => {
                reject(new Error('Aborted'))
              },
              { once: true },
            )
          }),
      )
      .mockRejectedValueOnce(new Error('Offline'))
      .mockReturnValueOnce(third.pending)
      .mockReturnValueOnce(fourth.pending)
      .mockReturnValueOnce(blocked.pending)
    pickAudio(['One', 'Two', 'Three', 'Four'].map((title) => file(title + '.wav')))
    const one = row(0)
    const two = row(1)
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(3)
    })
    expect(rows().find(({ id }) => id === two.id)?.error).toBeInstanceOf(Error)
    await cancelUpload(one.id)
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(4)
    })
    window.dispatchEvent(new Event('online'))
    expect(rows().find(({ id }) => id === two.id)?.queued).toBe(true)
    expect(send).toHaveBeenCalledTimes(4)
    third.release()
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledTimes(5)
    })
    expect(send).toHaveBeenLastCalledWith(
      expect.objectContaining({
        draft: expect.objectContaining({ track: { id: 'Two' } }) as unknown,
        retry: true,
      }),
    )
    expect(api.createTrack).toHaveBeenCalledTimes(4)
    fourth.release()
    blocked.release()
  })

  it('refuses a stale quota claim on that row and keeps other rows moving', async () => {
    uniqueDrafts()
    const reset = '2026-12-17T14:00:00Z'
    api.createTrack.mockRejectedValueOnce({
      status: 429,
      type: 'https://watify.app/problems/upload-quota-exceeded',
      resets_at: reset,
    })
    pickAudio(
      ['One', 'Two', 'Three', 'Four'].map((title) => file(title + '.wav')),
      { remaining: 3, resets_at: reset },
    )
    submitUploads(submission)
    await vi.waitFor(() => {
      expect(rows().map(({ resultId }) => resultId)).toEqual([undefined, 'Two', 'Three', undefined])
    })
    // In the app's language (English in tests), not the machine's.
    const formatted = formatDate(reset, dateTimeOptions)
    expect(row(0).refusal).toContain(formatted)
    expect(row(3).refusal).toContain(formatted)
    expect(api.createTrack).toHaveBeenCalledTimes(3)
    window.dispatchEvent(new Event('online'))
    expect(api.createTrack).toHaveBeenCalledTimes(3)
  })

  it('adopts all saved drafts after reload and limits their transfers to two', async () => {
    stop()
    saved.canResumeUploads.mockReturnValue(true)
    saved.ownerUploadIds.mockResolvedValue(['one', 'two', 'three'])
    saved.lockUpload.mockResolvedValue(true)
    saved.readSavedUpload.mockImplementation((id: string) =>
      Promise.resolve({
        id,
        owner: 'owner',
        file: file(id + '.wav'),
        submission: { ...submission, details: { title: id } },
      }),
    )
    sessionStorage.setItem(
      'watify-upload-queue:owner',
      JSON.stringify([{ name: 'lost.wav', title: 'Lost', size: 5 }]),
    )
    transferApi.listUploadParts.mockResolvedValue({ missing: [] })
    const firstTransfer = heldTransfer()
    const secondTransfer = heldTransfer()
    transferApi.sendMultipart
      .mockReturnValueOnce(firstTransfer.pending)
      .mockReturnValueOnce(secondTransfer.pending)
      .mockResolvedValue(undefined)
    stop = monitorUploads()
    await vi.waitFor(() => {
      expect(rows()).toHaveLength(4)
      expect(transferApi.sendMultipart).toHaveBeenCalledTimes(2)
    })
    expect(row(0).notice).toContain('Not started')
    expect(useUpload.getState().activeDrafts.map(({ id }) => id)).toEqual(['one', 'two', 'three'])
    expect(row(3).queued).toBe(true)
    firstTransfer.release()
    await vi.waitFor(() => {
      expect(transferApi.sendMultipart).toHaveBeenCalledTimes(3)
    })
    secondTransfer.release()
    await vi.waitFor(() => {
      expect(
        rows()
          .slice(1)
          .map(({ resultId }) => resultId),
      ).toEqual(['one', 'two', 'three'])
    })
    expect(api.createTrack).not.toHaveBeenCalled()
    expect(api.createMultipartTrack).not.toHaveBeenCalled()
  })

  it('uses a plain upload when browser storage has insufficient space', async () => {
    saved.canResumeUploads.mockReturnValue(true)
    saved.hasUploadStorage.mockResolvedValue(false)
    pickAudio([file()])
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    expect(api.createTrack).toHaveBeenCalledOnce()
    expect(api.createMultipartTrack).not.toHaveBeenCalled()
    expect(saved.saveUpload).not.toHaveBeenCalled()
  })

  it('sends a file in parts and keeps a copy when the browser has space', async () => {
    saved.canResumeUploads.mockReturnValue(true)
    saved.hasUploadStorage.mockResolvedValue(true)
    saved.lockUpload.mockResolvedValue(true)
    api.createMultipartTrack.mockResolvedValue({ data: { track: { id: 'parts' } } })
    pickAudio([file()])
    await vi.waitFor(() => {
      expect(transferApi.sendMultipart).toHaveBeenCalledOnce()
    })
    const [options] = api.createMultipartTrack.mock.calls[0] as [{ body: { size_bytes: number } }]
    expect(options.body.size_bytes).toBe(file().size)
    expect(saved.saveUpload).toHaveBeenCalledOnce()
    expect(api.createTrack).not.toHaveBeenCalled()
    expect(send).not.toHaveBeenCalled()
  })

  it('clears the previous owner and never adopts that owner’s pending restore', async () => {
    stop()
    const pending = heldTransfer()
    saved.canResumeUploads.mockReturnValue(true)
    saved.ownerUploadIds.mockImplementation((owner: string) =>
      owner === 'owner' ? pending.pending.then(() => ['previous']) : Promise.resolve([]),
    )
    stop = monitorUploads()
    pickAudio([file('Previous.wav')])
    submitUploads(submission)
    setSession(ownerToken('next'), 900)
    pending.release()
    await vi.waitFor(() => {
      expect(saved.ownerUploadIds).toHaveBeenCalledWith('next')
    })
    expect(rows()).toEqual([])
    expect(saved.readSavedUpload).not.toHaveBeenCalled()
    expect(saved.removeOwnerUploads).toHaveBeenCalledWith('owner')
  })

  it('keeps saved uploads when the session ends without a sign-out and resumes them', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    const signal = (send.mock.calls[0]?.[0] as { signal: AbortSignal }).signal
    // A refresh that fails offline clears the session; nobody signed out.
    clearSession()
    expect(signal.aborted).toBe(true)
    expect(rows()).toEqual([])
    expect(saved.removeOwnerUploads).not.toHaveBeenCalled()
    expect(fetch).not.toHaveBeenCalled()
    saved.canResumeUploads.mockReturnValue(true)
    saved.ownerUploadIds.mockResolvedValue([])
    setSession(ownerToken(), 900)
    await vi.waitFor(() => {
      expect(saved.ownerUploadIds).toHaveBeenCalledWith('owner')
    })
    expect(saved.removeOwnerUploads).not.toHaveBeenCalled()
    transfer.release()
  })

  it('forgets a paused owner’s saved uploads when another user signs in', async () => {
    saved.canResumeUploads.mockReturnValue(true)
    saved.ownerUploadIds.mockResolvedValue([])
    clearSession()
    expect(saved.removeOwnerUploads).not.toHaveBeenCalled()
    setSession(ownerToken('next'), 900)
    await vi.waitFor(() => {
      expect(saved.removeOwnerUploads).toHaveBeenCalledWith('owner')
    })
  })

  it('shows an upload that the server already took instead of hiding it on cancel', async () => {
    const saving = heldTransfer()
    api.updateTrack.mockReturnValueOnce(saving.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
      expect(first()?.sending).toBe(false)
    })
    submitSingle()
    await vi.waitFor(() => {
      expect(api.updateTrack).toHaveBeenCalledOnce()
    })
    vi.mocked(fetch).mockResolvedValueOnce(new Response(null, { status: 409 }))
    await cancelUpload(row(0).id)
    expect(rows()).toHaveLength(1)
    expect(first()).toMatchObject({
      resultId: 'draft',
      closed: true,
      notice: 'This upload already finished. View track status.',
    })
    saving.release()
  })

  it('offers no Cancel once the details are saved', async () => {
    const transfer = heldTransfer()
    send.mockReturnValueOnce(transfer.pending)
    pickAudio(file())
    await vi.waitFor(() => {
      expect(send).toHaveBeenCalledOnce()
    })
    submitSingle()
    await vi.waitFor(() => {
      expect(first()?.detailsSaved).toBe(true)
    })
    transfer.release()
  })
})
