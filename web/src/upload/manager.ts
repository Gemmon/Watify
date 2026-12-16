import { create } from 'zustand'
import {
  completeTrackUpload,
  createTrack,
  updateTrack,
  type TrackChanges,
  type UploadParts,
} from '../api/generated'
import { problemMessage } from '../lib/problem'
import { accessTokenNow, subscribeSession, subscribeSignOut } from '../lib/session'
import { userIdFromToken } from '../lib/current-user'
import { putFile } from './put'
import { listUploadParts, renew, sendMultipart, sendSingle, type UploadDraft } from './transfer'
import {
  canResumeUploads,
  lockUpload,
  ownerUploadIds,
  readSavedUpload,
  removeOwnerUploads,
  removeSavedUpload,
  saveUpload,
} from './saved-uploads'

export type Submission = { details: TrackChanges; cover: File | null }

interface Task {
  owner: string
  file: File
  draft?: UploadDraft
  durable: boolean
  resumed?: boolean
  controller: AbortController
  submission?: Submission
  saved: boolean
  audioDone: boolean
  coverDone: boolean
  creating?: Promise<void>
  audio?: Promise<void>
  operation?: Promise<void>
}

interface UploadView {
  file: File | null
  resultId?: string
  percent: number
  sending: boolean
  submitted: boolean
  saving: boolean
  error?: unknown
  notice?: string
}

const empty: UploadView = {
  file: null,
  percent: 0,
  sending: false,
  submitted: false,
  saving: false,
}
export const useUpload = create<UploadView>(() => empty)

let task: Task | undefined
const getSessionOwner = () => userIdFromToken(accessTokenNow())

function render(current: Task, changes: Partial<UploadView>) {
  if (task === current) useUpload.setState(changes)
}

function stillCurrent(current: Task) {
  return (
    task === current && getSessionOwner() === current.owner && !current.controller.signal.aborted
  )
}

export function problemType(error: unknown, name: string) {
  return (
    typeof error === 'object' &&
    error !== null &&
    'type' in error &&
    typeof error.type === 'string' &&
    error.type.endsWith('/' + name)
  )
}

export function uploadError(error: unknown) {
  if (error instanceof Error) return error.message
  if (
    problemType(error, 'upload-quota-exceeded') &&
    error &&
    typeof error === 'object' &&
    'detail' in error &&
    typeof error.detail === 'string'
  )
    return error.detail
  return problemMessage(error)
}

function canResend(error: unknown) {
  return problemType(error, 'upload-not-found') || problemType(error, 'upload-url-expired')
}

function discard(id: string) {
  const token = accessTokenNow()
  if (!token) return
  // Keep the request alive if an unsubmitted form is abandoned by closing the page.
  return fetch('/api/tracks/' + encodeURIComponent(id), {
    method: 'DELETE',
    headers: { Authorization: 'Bearer ' + token },
    keepalive: true,
  }).catch(() => undefined)
}

export function abandonUnsubmitted() {
  if (!task?.submission) cancelUpload()
}

export function cancelUpload() {
  if (!task) return
  const old = task
  task = undefined
  if (old.draft && getSessionOwner() === old.owner) {
    void discard(old.draft.track.id)
    if (old.durable) void removeSavedUpload(old.draft.track.id).catch(() => undefined)
  }
  old.controller.abort()
  useUpload.setState(empty, true)
}

export function pickAudio(file: File) {
  if (task?.submission) return
  abandonUnsubmitted()
  const owner = getSessionOwner()
  if (!owner) return
  task = {
    owner,
    file,
    durable: false,
    controller: new AbortController(),
    saved: false,
    audioDone: false,
    coverDone: false,
  }
  useUpload.setState({ ...empty, file }, true)
  void sendAudio(task).catch(() => undefined)
}

function createDraft(file: File, multipart: boolean) {
  return createTrack({
    body: {
      title:
        file.name
          .replace(/\.[^.]+$/, '')
          .trim()
          .slice(0, 200) || 'Untitled track',
      content_type: file.type,
      details_pending: true,
      size_bytes: multipart ? file.size : undefined,
    },
    throwOnError: true,
  }).then(({ data }) => data)
}

function ensureDraft(current: Task) {
  if (current.draft) return Promise.resolve()
  current.creating ??= (async () => {
    // Let creation return so a replacement can discard the draft even before the PUT starts.
    const wantsResume = canResumeUploads()
    let data = await createDraft(current.file, wantsResume)
    if (!stillCurrent(current)) {
      if (getSessionOwner() === current.owner) await discard(data.track.id)
      return
    }
    const signal = current.controller.signal
    if (wantsResume) {
      try {
        if (!(await lockUpload(data.track.id, signal))) throw new Error('Upload lock unavailable.')
        await saveUpload({ id: data.track.id, owner: current.owner, file: current.file }, signal)
        current.durable = true
      } catch {
        if (getSessionOwner() === current.owner) await discard(data.track.id)
        if (!stillCurrent(current)) return
        data = await createDraft(current.file, false)
        render(current, { notice: 'This upload can continue while Watify is open.' })
      }
    }
    if (!stillCurrent(current)) {
      if (getSessionOwner() === current.owner) await discard(data.track.id)
      if (current.durable) void removeSavedUpload(data.track.id).catch(() => undefined)
      return
    }
    current.draft = data
  })().finally(() => {
    current.creating = undefined
  })
  return current.creating
}

function sendAudio(current: Task, listed?: UploadParts) {
  if (current.audio) return current.audio
  if (current.audioDone) return Promise.resolve()
  const signal = current.controller.signal
  render(current, { sending: true, error: undefined })
  current.audio = (async () => {
    const retry = !!current.draft
    await ensureDraft(current)
    if (!current.draft || !stillCurrent(current)) return
    const progress = (loaded: number) => {
      render(current, {
        percent: Math.floor((100 * loaded) / current.file.size),
      })
    }
    if (!current.draft.upload) {
      await sendMultipart(current.draft.track.id, current.file, signal, progress, listed)
    } else {
      await sendSingle({ draft: current.draft, file: current.file, signal, retry, progress })
    }
    current.audioDone = true
  })()
    .catch((error: unknown) => {
      if (!closeUnavailable(current, error)) render(current, { error })
      throw error
    })
    .finally(() => {
      current.audio = undefined
      render(current, { sending: false })
    })
  return current.audio
}

export function retryUpload() {
  if (!task) return
  if (task.submission) finish(task, task.submission)
  else void sendAudio(task).catch(() => undefined)
}

export function submitUpload(submission: Submission) {
  if (task) finish(task, submission)
}

function finish(current: Task, submission: Submission) {
  if (current.operation) return
  current.submission = submission
  render(current, { submitted: true, saving: !current.saved, error: undefined })
  const signal = current.controller.signal
  let audio = current.audio ?? (current.draft ? undefined : sendAudio(current))
  // Audio errors are handled after saving the details and cover.
  void audio?.catch(() => undefined)

  current.operation = (async () => {
    await ensureDraft(current)
    if (!current.draft || !stillCurrent(current)) return
    const draft = current.draft
    const path = { track_id: draft.track.id }
    if (current.durable && !current.saved) {
      try {
        await saveUpload(
          { id: draft.track.id, owner: current.owner, file: current.file, submission },
          signal,
        )
      } catch (error) {
        if (!stillCurrent(current)) return
        if (!current.resumed) {
          await removeSavedUpload(draft.track.id).catch(() => undefined)
          current.durable = false
          render(current, { notice: 'This upload can continue while Watify is open.' })
        } else {
          throw error
        }
      }
    }
    if (current.resumed && !current.saved) {
      // Check the draft before sending a cover or replaying a PATCH after reopening.
      const listed = await listUploadParts(draft.track.id, signal)
      audio = sendAudio(current, listed)
      void audio.catch(() => undefined)
    }
    if (submission.cover && !current.coverDone) {
      const cover = submission.cover
      const { cover_upload } = await renew(draft, current.file, signal, cover)
      if (!cover_upload) throw new Error('Watify did not return a cover upload link.')
      // Store the promised cover before releasing the draft to the worker.
      await putFile(cover_upload, cover, undefined, signal)
      current.coverDone = true
    }
    if (!current.saved) {
      await updateTrack({
        path,
        body: { ...submission.details, details_pending: false },
        signal,
        throwOnError: true,
      })
      current.saved = true
      render(current, { saving: false })
    }
    await audio?.catch(() => undefined)
    if (!stillCurrent(current)) return
    const complete = () => completeTrackUpload({ path, signal, throwOnError: true })
    try {
      await complete()
    } catch (error) {
      if (!canResend(error)) throw error
      current.audioDone = false
      await sendAudio(current)
      await complete()
    }
    await stopTask(current, { resultId: draft.track.id })
  })()
    .catch((error: unknown) => {
      if (!closeUnavailable(current, error)) render(current, { error })
    })
    .finally(() => {
      current.operation = undefined
      render(current, { saving: false })
    })
}

async function stopTask(current: Task, changes: Partial<UploadView>) {
  if (current.draft && current.durable) {
    await removeSavedUpload(current.draft.track.id)
  }
  if (!stillCurrent(current)) return
  task = undefined
  current.controller.abort()
  useUpload.setState({ ...empty, ...changes }, true)
}

function closeUnavailable(current: Task, error: unknown) {
  if (!stillCurrent(current) || !current.draft) return false
  let changes: Partial<UploadView>
  if (problemType(error, 'upload-too-large') || problemType(error, 'upload-not-audio')) {
    changes = { resultId: current.draft.track.id, notice: uploadError(error) }
  } else if (problemType(error, 'illegal-transition')) {
    changes = {
      resultId: current.draft.track.id,
      notice: 'This upload already finished. View track status.',
    }
  } else if (problemType(error, 'upload-draft-expired')) {
    changes = { notice: 'This upload expired. Choose the file again to start a new upload.' }
  } else if (
    typeof error === 'object' &&
    error !== null &&
    'status' in error &&
    error.status === 404
  ) {
    changes = {
      notice: 'This upload no longer exists. Choose the file again to start a new upload.',
    }
  } else {
    return false
  }
  void stopTask(current, changes).catch((failure: unknown) => {
    render(current, { error: failure })
  })
  return true
}

const hasActiveUpload = () => task !== undefined

async function restoreUploads(owner: string) {
  if (!canResumeUploads()) return
  for (const id of await ownerUploadIds(owner)) {
    if (typeof id !== 'string') continue
    if (task || getSessionOwner() !== owner) return
    const controller = new AbortController()
    let adopted = false
    try {
      if (!(await lockUpload(id, controller.signal))) continue
      // Another tab may have finished it after the first read.
      const saved = await readSavedUpload(id)
      if (!saved || saved.owner !== owner || hasActiveUpload() || getSessionOwner() !== owner)
        continue
      if (!saved.submission) {
        await discard(id)
        await removeSavedUpload(id)
        continue
      }
      const restored: Task = {
        owner,
        file: saved.file,
        draft: { track: { id } },
        durable: true,
        resumed: true,
        controller,
        saved: false,
        audioDone: false,
        coverDone: false,
        submission: saved.submission,
      }
      adopted = true
      task = restored
      useUpload.setState({ ...empty, file: saved.file, submitted: true }, true)
      finish(restored, saved.submission)
      return
    } finally {
      if (!adopted) controller.abort()
    }
  }
}

function resume(owner: string) {
  void restoreUploads(owner).catch(() => undefined)
}

export function clearUploadResult() {
  if (task) return
  useUpload.setState(empty, true)
  const owner = getSessionOwner()
  if (owner) resume(owner)
}

export function monitorUploads() {
  let owner = getSessionOwner()
  if (owner) resume(owner)
  const unsubscribe = subscribeSession(() => {
    const next = getSessionOwner()
    if (owner === next) return
    owner = next
    task?.controller.abort()
    task = undefined
    useUpload.setState(empty, true)
    if (next) resume(next)
  })
  const channel =
    typeof BroadcastChannel === 'undefined'
      ? undefined
      : new BroadcastChannel('watify-upload-signout')
  function forgetOwner(id: string) {
    if (task?.owner === id) {
      if (!task.submission && getSessionOwner() === id) abandonUnsubmitted()
      else {
        task.controller.abort()
        task = undefined
      }
    }
    if (owner === id) useUpload.setState(empty, true)
    if (canResumeUploads()) return removeOwnerUploads(id).catch(() => undefined)
  }
  if (channel) {
    channel.onmessage = (event: MessageEvent<unknown>) => {
      if (typeof event.data === 'string') void forgetOwner(event.data)
    }
  }
  const onSignOut = subscribeSignOut(async () => {
    const id = getSessionOwner()
    if (!id) return
    channel?.postMessage(id)
    await forgetOwner(id)
  })
  const warn = (event: BeforeUnloadEvent) => {
    const state = useUpload.getState()
    if (state.sending || state.saving) {
      event.preventDefault()
    }
  }
  const retryOnline = () => {
    if (useUpload.getState().error) retryUpload()
  }
  window.addEventListener('beforeunload', warn)
  window.addEventListener('pagehide', abandonUnsubmitted)
  window.addEventListener('online', retryOnline)
  return () => {
    unsubscribe()
    onSignOut()
    channel?.close()
    window.removeEventListener('beforeunload', warn)
    window.removeEventListener('pagehide', abandonUnsubmitted)
    window.removeEventListener('online', retryOnline)
  }
}
