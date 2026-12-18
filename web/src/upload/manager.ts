import { dateTimeOptions, formatDate } from '../lib/format'
import { translate } from '../i18n'
import { create } from 'zustand'
import {
  completeTrackUpload,
  createMultipartTrack,
  createTrack,
  discardTrackUpload,
  updateTrack,
  type TrackChanges,
  type UploadParts,
} from '../api/generated'
import { userIdFromToken } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { accessTokenNow, subscribeSession, subscribeSignOut } from '../lib/session'
import { listUploadParts, renew, sendMultipart, sendSingle, type UploadDraft } from './transfer'
import { putFile } from './put'
import { findEmbeddedCover } from './embedded-cover'
import {
  canResumeUploads,
  hasUploadStorage,
  lockUpload,
  ownerUploadIds,
  readSavedUpload,
  removeOwnerUploads,
  removeSavedUpload,
  saveUpload,
} from './saved-uploads'
import { checkAudioFile, mayPrepareAudio, withPcmType } from './validate'
import { POLL_GIVE_UP_MS } from './poll'

export type Submission = { details: TrackChanges; cover: File | null }
type BatchSubmission = { details: Omit<TrackChanges, 'title'>; cover: File | null }

interface Task {
  view: TaskView
  file: File
  owner: string
  token: string
  draft?: UploadDraft
  durable: boolean
  resumed?: boolean
  controller: AbortController
  lockController: AbortController
  submission?: Submission
  prepared?: boolean
  checkpointed: boolean
  saved: boolean
  audioDone: boolean
  coverDone: boolean
  creating?: Promise<void>
  audio?: Promise<void>
  operation?: Promise<void>
}

export interface TaskView {
  id: string
  name: string
  size: number
  title: string
  started: boolean
  queued: boolean
  submitted: boolean
  sending: boolean
  saving: boolean
  preparing?: number
  percent: number
  /** Found in the audio file (D-093), or the one picked in the form once it was submitted. */
  cover?: { file: File; picked: boolean }
  /** The file is still being looked through for a cover. */
  findingCover?: boolean
  draftAt?: number
  resultId?: string
  error?: unknown
  refusal?: string
  /** The server turned the sent file down (too large, not audio): it has a track, but is not sent. */
  turnedDown?: boolean
  notice?: string
  closed?: boolean
  /** Details are saved: the server may finish the upload now, so it is no longer cancelled here. */
  detailsSaved?: boolean
}

export interface UploadHandoff {
  id: string
  owner: string
  at: number
}

export interface ActiveDraft {
  id: string
  owner: string
  title: string
  sending: boolean
  saving: boolean
  queued?: boolean
  error?: unknown
}

interface UploadView {
  tasks: TaskView[]
  summary: { total: number; left: number; uploading: number; percent: number }
  activeDrafts: ActiveDraft[]
  handoffs: UploadHandoff[]
}

const empty: UploadView = {
  tasks: [],
  summary: { total: 0, left: 0, uploading: 0, percent: 0 },
  activeDrafts: [],
  handoffs: [],
}
export const useUpload = create<UploadView>(() => empty)

const transferLimit = 2
const tasks = new Map<string, Task>()
const running = new Set<Task>()
const copies = new Set<Task>()
let nextId = 0
const getSessionOwner = () => userIdFromToken(accessTokenNow())
const queueKey = (owner: string) => 'watify-upload-queue:' + owner

function sync(rows: TaskView[], handoffs = useUpload.getState().handoffs) {
  const submitted = rows.filter((row) => row.submitted && !row.refusal)
  const batch = submitted.length ? submitted : rows.filter((row) => !row.closed)
  const bytes = batch.reduce((sum, row) => sum + row.size, 0)
  const uploaded = batch.reduce((sum, row) => sum + row.size * row.percent, 0)
  const activeDrafts: ActiveDraft[] = []
  for (const { draft, owner, view } of tasks.values()) {
    if (draft) {
      const { title, sending, saving, queued, error } = view
      activeDrafts.push({ id: draft.track.id, owner, title, sending, saving, queued, error })
    }
  }
  useUpload.setState({
    tasks: rows,
    activeDrafts,
    handoffs,
    summary: {
      total: batch.length,
      left: batch.filter((row) => !row.closed).length,
      uploading: batch.filter((row) => row.sending).length,
      percent: bytes ? Math.floor(uploaded / bytes) : 0,
    },
  })
}

function render(current: Task, changes: Partial<TaskView>, handedOff = false) {
  if (!stillCurrent(current)) return
  current.view = { ...current.view, ...changes }
  const state = useUpload.getState()
  const id = current.draft?.track.id
  let handoffs = state.handoffs
  if (handedOff && id) {
    const at = Date.now()
    handoffs = [
      ...handoffs.filter((item) => item.id !== id && at - item.at < POLL_GIVE_UP_MS),
      { id, owner: current.owner, at },
    ]
  }
  sync(
    state.tasks.map((row) => (row.id === current.view.id ? current.view : row)),
    handoffs,
  )
}

function stillCurrent(current: Task) {
  return (
    tasks.has(current.view.id) &&
    getSessionOwner() === current.owner &&
    !current.controller.signal.aborted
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
  return error instanceof Error ? error.message : problemMessage(error)
}

export function quotaRefusal(resetsAt: string | null) {
  const date = resetsAt ? new Date(resetsAt) : null
  return date && !Number.isNaN(date.getTime())
    ? translate('manager.quotaReset', { value: formatDate(date, dateTimeOptions) })
    : translate('manager.noUploadsAreAvailableUnderTheCurrent')
}

function hasStatus(error: unknown, status: number) {
  return typeof error === 'object' && error !== null && 'status' in error && error.status === status
}

function canResend(error: unknown) {
  return problemType(error, 'upload-not-found') || problemType(error, 'upload-url-expired')
}

const alreadyFinished = () => translate('manager.thisUploadAlreadyFinishedViewTrackStatus')

function discard(id: string, token: string): Promise<Response | undefined> {
  // Keep the request alive if an unsubmitted form is abandoned by closing the page.
  return fetch('/api/tracks/' + encodeURIComponent(id), {
    method: 'DELETE',
    headers: { Authorization: 'Bearer ' + token },
    keepalive: true,
  }).catch(() => undefined)
}

function writeWaiting(owner: string) {
  const waiting = [...tasks.values()]
    .filter(({ owner: id, view }) => id === owner && view.submitted && !view.started)
    .map(({ view: { name, title, size } }) => ({ name, title, size }))
  try {
    if (waiting.length) sessionStorage.setItem(queueKey(owner), JSON.stringify(waiting))
    else sessionStorage.removeItem(queueKey(owner))
  } catch {
    // The files themselves only live in memory.
  }
}

function removeTask(current: Task) {
  tasks.delete(current.view.id)
  current.controller.abort()
  sync(useUpload.getState().tasks.filter((row) => row.id !== current.view.id))
  writeWaiting(current.owner)
}

export function abandonUnsubmitted() {
  for (const current of tasks.values()) {
    if (!current.submission) void cancelUpload(current.view.id)
  }
  sync(useUpload.getState().tasks.filter((row) => row.submitted))
}

export async function cancelUpload(id: string) {
  const current = tasks.get(id)
  if (!current) {
    sync(useUpload.getState().tasks.filter((row) => row.id !== id))
    return
  }
  const index = useUpload.getState().tasks.findIndex((row) => row.id === id)
  removeTask(current)
  try {
    if (current.draft) {
      const draftId = current.draft.track.id
      const answer = await discard(draftId, current.token)
      if (current.durable) await removeSavedUpload(draftId).catch(() => undefined)
      if (answer?.status === 409) {
        // The server already took the track (it left `draft`): it was not cancelled.
        const rows = [...useUpload.getState().tasks]
        rows.splice(index < 0 ? rows.length : index, 0, {
          ...current.view,
          submitted: true,
          closed: true,
          saving: false,
          sending: false,
          resultId: draftId,
          notice: alreadyFinished(),
        })
        sync(rows)
      }
    }
  } finally {
    current.lockController.abort()
    copies.delete(current)
  }
}

/** Stop the local sender before deleting. Reserve durable drafts against other tabs, too. */
export async function discardDraft(id: string, owner: string) {
  const checkOwner = () => {
    if (getSessionOwner() !== owner) throw new Error(translate('manager.signInToDiscardThisUpload'))
  }
  checkOwner()
  const current = [...tasks.values()].find(
    (task) => task.draft?.track.id === id && task.owner === owner,
  )
  const lockController = current?.lockController ?? new AbortController()
  try {
    if (current) {
      removeTask(current)
      if (current.durable) await removeSavedUpload(id).catch(() => undefined)
    } else if (canResumeUploads() && !(await lockUpload(id, lockController.signal))) {
      throw new Error(translate('manager.thisUploadIsActiveInAnotherTab'))
    }
    checkOwner()
    try {
      await discardTrackUpload({ path: { track_id: id }, throwOnError: true })
    } catch (error) {
      if (!hasStatus(error, 404)) throw error
    }
    if (!current?.durable && typeof indexedDB !== 'undefined') {
      await removeSavedUpload(id).catch(() => undefined)
    }
  } finally {
    lockController.abort()
    if (current) copies.delete(current)
  }
}

function newView(name: string, size: number): TaskView {
  return {
    id: String(++nextId),
    name,
    size,
    title:
      name
        .replace(/\.[^.]+$/, '')
        .trim()
        .slice(0, 200) || translate('manager.untitledTrack'),
    started: false,
    queued: true,
    submitted: false,
    sending: false,
    saving: false,
    percent: 0,
  }
}

function newTask(view: TaskView, file: File, owner: string, token: string): Task {
  return {
    view,
    file,
    owner,
    token,
    durable: false,
    controller: new AbortController(),
    lockController: new AbortController(),
    checkpointed: false,
    saved: false,
    audioDone: false,
    coverDone: false,
  }
}

export function pickAudio(
  files: File[] | File,
  quota?: { remaining: number; resets_at: string | null },
) {
  if (useUpload.getState().tasks.some((row) => row.submitted && !row.closed)) return
  const token = accessTokenNow()
  const owner = userIdFromToken(token)
  if (!token || !owner) return
  // A single replacement retains the original manager behavior. The multiple picker adds rows.
  if (!Array.isArray(files)) abandonUnsubmitted()
  let remaining = quota?.remaining ?? Infinity
  const picked: Task[] = []
  const rows = (Array.isArray(files) ? files : [files]).map((selected) => {
    const file = withPcmType(selected)
    const view = newView(file.name, file.size)
    const refusal =
      checkAudioFile(file, { checkSize: !mayPrepareAudio(file) }) ??
      (remaining <= 0 ? quotaRefusal(quota?.resets_at ?? null) : null)
    if (refusal) return { ...view, queued: false, closed: true, refusal }
    remaining--
    const looking = { ...view, findingCover: true }
    const task = newTask(looking, file, owner, token)
    tasks.set(view.id, task)
    picked.push(task)
    return looking
  })
  sync([...useUpload.getState().tasks, ...rows])
  for (const task of picked) void findCover(task)
  pump()
}

/** Show the cover inside the file. Once submitted the row stays as it was: what it shows is sent. */
async function findCover(current: Task) {
  // The picked file: WAV and AIFF lose their tags when they become FLAC (D-090).
  const cover = await findEmbeddedCover(current.file)
  render(current, {
    findingCover: undefined,
    ...(cover && !current.submission ? { cover: { file: cover, picked: false } } : {}),
  })
}

export function removeFoundCover(id: string) {
  const task = tasks.get(id)
  if (task && !task.submission) render(task, { cover: undefined })
}

export function setUploadTitle(id: string, title: string) {
  const task = tasks.get(id)
  if (task && !task.submission) render(task, { title })
}

async function createDraft(current: Task, multipart: boolean): Promise<UploadDraft> {
  const body = {
    title: current.view.title.trim() || translate('manager.untitledTrack'),
    content_type: current.file.type,
    details_pending: true,
  }
  const options = {
    fetch: (request: RequestInfo | URL) => {
      if (!stillCurrent(current))
        return Promise.reject(new Error(translate('manager.theUploadWasCancelled')))
      return fetch(request)
    },
    throwOnError: true as const,
  }
  const { data } = multipart
    ? await createMultipartTrack({ ...options, body: { ...body, size_bytes: current.file.size } })
    : await createTrack({ ...options, body })
  return data
}

function ensureDraft(current: Task) {
  if (current.draft) return Promise.resolve()
  current.creating ??= (async () => {
    // The reservation covers an estimate and write even if both transfers start together.
    try {
      if (!current.prepared) {
        let refusal: string | null = null
        if (typeof Worker !== 'undefined' && mayPrepareAudio(current.file)) {
          render(current, { preparing: 0 })
          const result = await import('./prepare')
            .then(({ prepareAudio }) =>
              prepareAudio(current.file, current.controller.signal, (preparing) => {
                render(current, { preparing })
              }),
            )
            .catch(() => undefined)
          if (!stillCurrent(current)) return
          if (result?.kind === 'encoded') current.file = result.file
          else if (result?.kind === 'refused') refusal = result.message
        }
        refusal ??= checkAudioFile(current.file)
        if (refusal) {
          await closeTask(current, { refusal })
          return
        }
        current.prepared = true
      }
      render(current, { preparing: undefined, sending: true, size: current.file.size })
      const wantsResume = canResumeUploads() && copies.size < transferLimit
      if (wantsResume) copies.add(current)
      const bytes = current.file.size + (current.submission?.cover?.size ?? 0)
      const resumable = wantsResume && (await hasUploadStorage(bytes))
      if (!stillCurrent(current)) return
      // Let creation return so a cancelled task can still discard a late draft.
      let data = await createDraft(current, resumable)
      if (resumable && stillCurrent(current)) {
        try {
          if (!(await lockUpload(data.track.id, current.lockController.signal))) {
            throw new Error(translate('manager.uploadLockUnavailable'))
          }
          await saveUpload(
            { id: data.track.id, owner: current.owner, file: current.file },
            current.controller.signal,
          )
          current.durable = true
        } catch {
          await discard(data.track.id, current.token)
          current.lockController.abort()
          if (!stillCurrent(current)) return
          data = await createDraft(current, false)
        }
      }
      if (!stillCurrent(current)) {
        await discard(data.track.id, current.token)
        if (current.durable) await removeSavedUpload(data.track.id).catch(() => undefined)
        current.durable = false
        return
      }
      current.draft = data
      render(current, {
        draftAt: Date.now(),
        notice:
          !current.durable && canResumeUploads()
            ? translate('manager.keepWatifyOpenToFinishThisUpload')
            : undefined,
      })
    } finally {
      if (!current.durable) copies.delete(current)
      current.creating = undefined
    }
  })()
  return current.creating
}

function sendAudio(current: Task, listed?: UploadParts) {
  if (current.audio) return current.audio
  if (current.audioDone) return Promise.resolve()
  const signal = current.controller.signal
  if (current.draft) render(current, { sending: true })
  current.audio = (async () => {
    const retry = !!current.draft
    await ensureDraft(current)
    if (!current.draft || !stillCurrent(current)) return
    const progress = (loaded: number) => {
      render(current, { percent: Math.min(100, Math.floor((100 * loaded) / current.file.size)) })
    }
    if (!current.draft.upload) {
      await sendMultipart(current.draft.track.id, current.file, signal, progress, listed)
    } else {
      await sendSingle({ draft: current.draft, file: current.file, signal, retry, progress })
    }
    current.audioDone = true
    render(current, { percent: 100 })
  })().finally(() => {
    current.audio = undefined
    render(current, { sending: false })
  })
  return current.audio
}

export function retryUpload(id: string) {
  const current = tasks.get(id)
  if (!current || running.has(current) || !current.view.error) return
  render(current, { queued: true, error: undefined })
  pump()
}

export function submitUploads(submission: BatchSubmission) {
  const pending = [...tasks.values()].filter((current) => !current.submission)
  if (!pending.length || pending.some(({ view }) => !view.title.trim())) return
  for (const current of pending) {
    const cover = submission.cover ? { file: submission.cover, picked: true } : current.view.cover
    current.submission = {
      details: { ...submission.details, title: current.view.title.trim() },
      cover: cover?.file ?? null,
    }
    render(current, {
      cover,
      submitted: true,
      queued: !running.has(current),
      error: undefined,
    })
  }
  for (const current of pending) {
    writeWaiting(current.owner)
    // `run` awaits the operation, so its failure is handled there.
    if (running.has(current) && current.submission) void finish(current, current.submission)
  }
  pump()
}

function pump() {
  for (const current of tasks.values()) {
    if (running.size >= transferLimit) return
    if (!current.view.queued || !stillCurrent(current) || running.has(current)) continue
    running.add(current)
    render(current, { started: true, queued: false })
    writeWaiting(current.owner)
    void run(current).finally(() => {
      running.delete(current)
      pump()
    })
  }
}

async function run(current: Task) {
  try {
    if (current.submission) await finish(current, current.submission)
    else {
      try {
        await sendAudio(current)
      } catch (error) {
        if (!current.operation) throw error
      }
      await current.operation
    }
  } catch (error) {
    await fail(current, error)
  }
}

function finish(current: Task, submission: Submission) {
  if (current.operation) return current.operation
  render(current, { saving: true })
  const signal = current.controller.signal
  const sending = current.audio ?? (current.draft ? undefined : sendAudio(current))
  // Handle a concurrent audio failure even if saving details takes longer.
  void sending?.catch(() => undefined)
  current.operation = (async () => {
    try {
      await ensureDraft(current)
      if (!current.draft || !stillCurrent(current)) return
      const draft = current.draft
      const path = { track_id: draft.track.id }
      if (current.durable && !current.checkpointed) {
        try {
          await saveUpload(
            { id: draft.track.id, owner: current.owner, file: current.file, submission },
            signal,
          )
          current.checkpointed = true
        } catch (error) {
          if (!stillCurrent(current)) return
          if (current.resumed) throw error
          await removeSavedUpload(draft.track.id).catch(() => undefined)
          current.durable = false
          copies.delete(current)
          render(current, { notice: translate('manager.keepWatifyOpenToFinishThisUpload') })
        }
      }
      let listed: UploadParts | undefined
      if (current.resumed && !current.audioDone) {
        listed = await listUploadParts(draft.track.id, signal)
      }
      if (submission.cover && !current.coverDone) {
        // Audio and cover share this task's slot. Store the cover before releasing the draft.
        await sending?.catch(() => undefined)
        const cover = submission.cover
        const { cover_upload } = await renew(draft, current.file, signal, cover)
        if (!cover_upload) throw new Error(translate('manager.watifyDidNotReturnACoverUpload'))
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
        render(current, { saving: false, detailsSaved: true }, true)
      }
      if (sending) await sending.catch(() => undefined)
      else if (listed) await sendAudio(current, listed)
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
      await closeTask(current, { resultId: draft.track.id, percent: 100 }, true)
    } catch (error) {
      if (!stillCurrent(current)) return
      // A failed save must release the slot even when audio is still sending.
      current.controller.abort()
      await sending?.catch(() => undefined)
      if (!tasks.has(current.view.id) || getSessionOwner() !== current.owner) return
      current.controller = new AbortController()
      await fail(current, error)
    } finally {
      current.operation = undefined
      render(current, { saving: false, sending: false })
    }
  })()
  return current.operation
}

async function closeTask(current: Task, changes: Partial<TaskView>, handedOff = false) {
  if (current.draft && current.durable) {
    await removeSavedUpload(current.draft.track.id).catch(() => undefined)
  }
  if (!stillCurrent(current)) return
  // Render the outcome while the task still has its draft ID for the handoff.
  const row = {
    ...current.view,
    ...changes,
    submitted: true,
    closed: true,
    saving: false,
    sending: false,
    preparing: undefined,
  }
  render(current, row, handedOff)
  tasks.delete(row.id)
  copies.delete(current)
  current.controller.abort()
  current.lockController.abort()
  sync(useUpload.getState().tasks)
}

async function fail(current: Task, error: unknown) {
  if (!stillCurrent(current)) return
  const id = current.draft?.track.id
  if (!id && (problemType(error, 'upload-quota-exceeded') || hasStatus(error, 429))) {
    const reset =
      typeof error === 'object' && error && 'resets_at' in error ? error.resets_at : null
    await closeTask(current, { refusal: quotaRefusal(typeof reset === 'string' ? reset : null) })
  } else if (
    id &&
    (problemType(error, 'upload-too-large') || problemType(error, 'upload-not-audio'))
  ) {
    await closeTask(current, { resultId: id, notice: uploadError(error), turnedDown: true }, true)
  } else if (id && problemType(error, 'illegal-transition')) {
    await closeTask(current, { resultId: id, notice: alreadyFinished() }, true)
  } else if (id && (problemType(error, 'upload-draft-expired') || hasStatus(error, 404))) {
    await closeTask(current, {
      notice: translate('manager.thisUploadIsUnavailableChooseTheFile'),
    })
  } else {
    render(current, { error })
  }
}

function restoreWaiting(owner: string) {
  try {
    const raw = sessionStorage.getItem(queueKey(owner))
    if (!raw) return
    sessionStorage.removeItem(queueKey(owner))
    const waiting = JSON.parse(raw) as Pick<TaskView, 'name' | 'size' | 'title'>[]
    const rows = waiting.map(({ name, size, title }) => ({
      ...newView(name, size),
      title,
      queued: false,
      submitted: true,
      closed: true,
      notice: translate('manager.notStartedPickThisFileAgain'),
    }))
    sync([...useUpload.getState().tasks, ...rows])
  } catch {
    // Session storage is optional and its contents can be cleared by the browser.
  }
}

let restoring: AbortController | undefined

async function restoreUploads(owner: string, token: string, signal: AbortSignal) {
  if (!canResumeUploads()) return
  for (const id of await ownerUploadIds(owner)) {
    if (signal.aborted || getSessionOwner() !== owner) return
    if (typeof id !== 'string' || [...tasks.values()].some((task) => task.draft?.track.id === id))
      continue
    const lockController = new AbortController()
    const abort = () => {
      lockController.abort()
    }
    signal.addEventListener('abort', abort, { once: true })
    let adopted = false
    try {
      if (!(await lockUpload(id, lockController.signal))) continue
      // Another tab may have finished it after the first read.
      const saved = await readSavedUpload(id)
      signal.throwIfAborted()
      if (!saved || saved.owner !== owner || getSessionOwner() !== owner) continue
      if (!saved.submission) {
        await discard(id, token)
        await removeSavedUpload(id)
        continue
      }
      const view = {
        ...newView(saved.file.name, saved.file.size),
        title: saved.submission.details.title ?? saved.file.name,
        started: true,
        submitted: true,
        draftAt: 0, // Older than any quota answer, so it is already counted there.
      }
      const restored = newTask(view, saved.file, owner, token)
      restored.draft = { track: { id } }
      restored.durable = true
      restored.resumed = true
      restored.checkpointed = true
      restored.submission = saved.submission
      restored.lockController = lockController
      adopted = true
      copies.add(restored)
      tasks.set(view.id, restored)
      sync([...useUpload.getState().tasks, view])
      pump()
    } catch {
      // A broken record must not prevent the rest of the owner's drafts from restoring.
    } finally {
      signal.removeEventListener('abort', abort)
      if (!adopted) lockController.abort()
    }
  }
}

export function clearUploadResult() {
  sync(useUpload.getState().tasks.filter((row) => !row.closed))
}

export function monitorUploads() {
  let owner = getSessionOwner()
  let token = accessTokenNow()
  const resume = () => {
    restoring?.abort()
    if (!owner || !token) return
    restoring = new AbortController()
    restoreWaiting(owner)
    void restoreUploads(owner, token, restoring.signal).catch(() => undefined)
  }
  function forgetOwner(id: string, previousToken: string | null) {
    if (owner === id) restoring?.abort()
    for (const current of tasks.values()) {
      if (current.owner !== id) continue
      tasks.delete(current.view.id)
      current.controller.abort()
      if (!current.submission && current.draft && previousToken) {
        void discard(current.draft.track.id, previousToken)
      }
      current.lockController.abort()
      copies.delete(current)
    }
    if (owner === id) useUpload.setState(empty, true)
    writeWaiting(id)
    if (typeof indexedDB !== 'undefined' || canResumeUploads()) {
      return removeOwnerUploads(id).catch(() => undefined)
    }
  }
  /**
   * A session can end without a sign-out: a refresh that fails offline clears it. Stop the
   * transfers but keep the saved copies and the drafts, so that signing in again as the same
   * user resumes them (D-078). Only a sign-out, or another user signing in, forgets them.
   */
  let paused: string | null = null
  function pauseOwner(id: string) {
    restoring?.abort()
    for (const current of tasks.values()) {
      if (current.owner !== id) continue
      tasks.delete(current.view.id)
      current.controller.abort()
      current.lockController.abort()
      copies.delete(current)
    }
    useUpload.setState(empty, true)
  }
  resume()
  const unsubscribe = subscribeSession(() => {
    const next = getSessionOwner()
    const nextToken = accessTokenNow()
    if (owner === next) {
      if (nextToken) for (const current of tasks.values()) current.token = nextToken
    } else if (owner && !next) {
      pauseOwner(owner)
      paused = owner
      owner = null
    } else {
      if (owner) void forgetOwner(owner, token)
      else if (paused && paused !== next) void forgetOwner(paused, null)
      paused = null
      owner = next
      token = nextToken
      resume()
    }
    token = nextToken
  })
  const channel =
    typeof BroadcastChannel === 'undefined'
      ? undefined
      : new BroadcastChannel('watify-upload-signout')
  if (channel) {
    channel.onmessage = (event: MessageEvent<unknown>) => {
      if (typeof event.data === 'string') {
        if (paused === event.data) paused = null
        void forgetOwner(event.data, owner === event.data ? token : null)
      }
    }
  }
  const onSignOut = subscribeSignOut(async () => {
    const id = owner ?? paused
    if (!id) return
    channel?.postMessage(id)
    const forgetting = forgetOwner(id, owner === id ? token : null)
    // The session is cleared after this: that is a sign-out, not a pause.
    owner = null
    paused = null
    await forgetting
  })
  const warn = (event: BeforeUnloadEvent) => {
    if (
      useUpload
        .getState()
        .tasks.some(
          (row) =>
            row.preparing !== undefined ||
            row.sending ||
            row.saving ||
            (row.submitted && row.queued),
        )
    ) {
      event.preventDefault()
    }
  }
  const retryOnline = () => {
    for (const { view } of tasks.values()) retryUpload(view.id)
  }
  window.addEventListener('beforeunload', warn)
  window.addEventListener('pagehide', abandonUnsubmitted)
  window.addEventListener('online', retryOnline)
  return () => {
    restoring?.abort()
    unsubscribe()
    onSignOut()
    channel?.close()
    window.removeEventListener('beforeunload', warn)
    window.removeEventListener('pagehide', abandonUnsubmitted)
    window.removeEventListener('online', retryOnline)
  }
}
