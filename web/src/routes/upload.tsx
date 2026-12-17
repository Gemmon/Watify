import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useEffect, useState, type DragEvent, type SubmitEvent } from 'react'
import {
  acceptTerms,
  currentTerms,
  getTrack,
  getUploadQuota,
  publishTrack,
  type Track,
  type Visibility,
} from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { useCurrentUserId } from '../lib/current-user'
import { Textarea } from '../components/ui/textarea'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'
import { formatTime } from '../player/format'
import { AnalysisNote } from '../components/analysis-note'
import { isAnalysing, isSettled, needsPolling, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { formatBpm } from '../upload/bpm'
import { BpmButtons, CorrectionForm } from '../upload/corrections'
import {
  cancelUpload,
  clearUploadResult,
  pickAudio,
  problemType,
  retryUpload,
  setUploadTitle,
  submitUploads,
  uploadError,
  useUpload,
  type TaskView,
} from '../upload/manager'
import { checkCoverFile, formatBytes } from '../upload/validate'

export const Route = createFileRoute('/upload')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Upload,
})

const MAX_TAGS = 10
const MAX_TAG_LENGTH = 40

function parseTags(text: string): string[] {
  return text
    .split(',')
    .map((tag) => tag.trim())
    .filter(Boolean)
}

function Upload() {
  const owner = useCurrentUserId()
  return <UploadForm key={owner} owner={owner} />
}

function UploadForm({ owner }: { owner: string | null }) {
  const tasks = useUpload((view) => view.tasks)
  const [autoPublish, setAutoPublish] = useState(true)
  const [cover, setCover] = useState<File | null>(null)
  const [coverError, setCoverError] = useState<string | null>(null)
  const [description, setDescription] = useState('')
  const [tags, setTags] = useState('')
  const [tagsError, setTagsError] = useState<string | null>(null)
  const [visibility, setVisibility] = useState<Visibility>('public')
  const [dragging, setDragging] = useState(false)
  const quota = useQuery({
    queryKey: ['me', 'upload-quota', owner],
    enabled: owner !== null,
    queryFn: async ({ signal }) => {
      const requestedAt = Date.now()
      const { data } = await getUploadQuota({ signal, throwOnError: true })
      return { ...data, requestedAt }
    },
  })
  const pending = tasks.filter((row) => !row.submitted && !row.closed)
  const submitted = tasks.filter((row) => row.submitted && !row.refusal)
  const needsTerms = tasks.filter(({ error }) => problemType(error, 'terms-not-accepted'))
  const busy = submitted.some((row) => !row.closed)
  const finished = submitted.length > 0 && !busy
  const single = finished && submitted.length === 1 ? submitted[0] : undefined
  const resultId = single?.resultId

  // The snapshot includes older drafts. Reserve slots for queued picks and writes since then.
  const snapshot = quota.data
  const remaining = snapshot
    ? Math.max(
        0,
        snapshot.remaining -
          tasks.filter(
            (row) =>
              !row.refusal &&
              (row.draftAt ?? Infinity) >= snapshot.requestedAt &&
              (!row.closed || row.resultId !== undefined),
          ).length,
      )
    : 0

  const chooseFiles = (files: FileList | null) => {
    if (!files || !snapshot || busy || finished) return
    pickAudio(Array.from(files), { remaining, resets_at: snapshot.resets_at })
  }

  const chooseCover = (candidate: File | undefined) => {
    const problem = candidate ? checkCoverFile(candidate) : null
    setCoverError(problem)
    setCover(problem ? null : (candidate ?? null))
  }

  const onDrop = (event: DragEvent) => {
    event.preventDefault()
    setDragging(false)
    chooseFiles(event.dataTransfer.files)
  }

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    if (busy || !pending.length || pending.some(({ title }) => !title.trim())) return
    const trackTags = parseTags(tags).slice(0, MAX_TAGS)
    if (trackTags.some((tag) => Array.from(tag).length > MAX_TAG_LENGTH)) {
      setTagsError(`Use ${String(MAX_TAG_LENGTH)} characters or fewer per tag.`)
      return
    }
    submitUploads({
      details: {
        description: description.trim() || null,
        tags: trackTags,
        visibility,
        publish_when_ready: autoPublish,
      },
      cover,
    })
  }

  const newUpload = () => {
    setDescription('')
    setTags('')
    setTagsError(null)
    setAutoPublish(true)
    setVisibility('public')
    setCover(null)
    setCoverError(null)
    clearUploadResult()
    void quota.refetch()
  }

  const rows = (items: TaskView[]) =>
    items.length > 0 && (
      <ul aria-label="Selected audio files" className="divide-y divide-border">
        {items.map((row) => (
          <UploadRow
            key={row.id}
            row={row}
            single={pending.length === 1}
            onCancel={() => {
              void cancelUpload(row.id).then(() => quota.refetch())
            }}
          />
        ))}
      </ul>
    )

  if (resultId) {
    return (
      <>
        <Result trackId={resultId} onNewUpload={newUpload} />
        {rows(tasks.filter((row) => row.id !== single.id))}
      </>
    )
  }

  return (
    <>
      <h1 className="text-3xl font-bold">Upload a track</h1>
      {needsTerms.length > 0 && (
        <TermsGate
          onAccepted={() => {
            for (const { id } of useUpload
              .getState()
              .tasks.filter(({ error }) => problemType(error, 'terms-not-accepted')))
              retryUpload(id)
          }}
        />
      )}
      <form
        onSubmit={onSubmit}
        className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-4 sm:p-5"
      >
        <div data-testid="drop-zone">
          {!busy && !finished && (
            <div
              onDragOver={(event) => {
                event.preventDefault()
                setDragging(true)
              }}
              onDragLeave={() => {
                setDragging(false)
              }}
              onDrop={onDrop}
              className={`rounded-2xl border-2 border-dashed p-4 text-center sm:p-6 focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary ${
                dragging ? 'border-primary bg-muted' : 'border-input bg-surface'
              }`}
            >
              <p className="text-sm">
                Drop audio files here, or use the button. Up to 200 MB per upload after preparation.
              </p>
              {snapshot && (
                <label className="mt-3 inline-flex cursor-pointer items-center rounded-full border border-border bg-surface px-4 py-2 text-sm font-medium hover:bg-muted">
                  Choose audio file
                  <input
                    type="file"
                    multiple
                    accept="audio/*,.mp3,.wav,.aif,.aiff,.aifc,.flac,.ogg,.m4a,.aac,.opus"
                    className="sr-only"
                    onChange={(event) => {
                      chooseFiles(event.currentTarget.files)
                      event.currentTarget.value = ''
                    }}
                  />
                </label>
              )}
              {snapshot && (
                <p className="mt-2 text-sm text-muted-foreground" role="status">
                  {remaining} {remaining === 1 ? 'upload' : 'uploads'} left today
                </p>
              )}
              {quota.isFetching && !snapshot && <p role="status">Checking upload quota…</p>}
              {quota.isError && (
                <>
                  <FormError message={problemMessage(quota.error)} />
                  <Button type="button" variant="outline" onClick={() => void quota.refetch()}>
                    Check quota again
                  </Button>
                </>
              )}
            </div>
          )}
          {rows(tasks)}
        </div>
        {busy || finished ? (
          <div className="flex flex-wrap gap-3">
            <Button asChild variant="outline">
              <Link to="/uploads">My uploads</Link>
            </Button>
            {finished && (
              <Button type="button" onClick={newUpload}>
                Upload more files
              </Button>
            )}
          </div>
        ) : (
          <fieldset className="space-y-4">
            <legend className="font-medium">Track details</legend>
            <div>
              <Label htmlFor="upload-description">Description (optional)</Label>
              <Textarea
                id="upload-description"
                rows={3}
                maxLength={5000}
                value={description}
                onChange={(event) => {
                  setDescription(event.target.value)
                }}
              />
            </div>
            <Field
              label="Tags (optional)"
              hint="Separate tags with commas; up to 10."
              value={tags}
              onChange={(event) => {
                setTags(event.target.value)
                setTagsError(null)
              }}
            />
            <FormError message={tagsError} />
            <div>
              <Label htmlFor="upload-visibility">Visibility</Label>
              <Select
                id="upload-visibility"
                value={visibility}
                onChange={(event) => {
                  setVisibility(event.target.value as Visibility)
                }}
              >
                <option value="public">Public</option>
                <option value="private">Private</option>
              </Select>
            </div>
            <Field
              label="Cover image (optional)"
              type="file"
              accept="image/jpeg,image/png,image/webp"
              hint="JPEG, PNG or WebP, up to 10 MB."
              onChange={(event) => {
                chooseCover(event.target.files?.[0])
              }}
            />
            <FormError message={coverError} />
            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                checked={autoPublish}
                onChange={(event) => {
                  setAutoPublish(event.target.checked)
                }}
              />
              Publish when ready
            </label>
            <Button
              type="submit"
              disabled={!pending.length || pending.some(({ title }) => !title.trim())}
            >
              Upload
            </Button>
          </fieldset>
        )}
      </form>
    </>
  )
}

function UploadRow({
  row,
  single,
  onCancel,
}: {
  row: TaskView
  single: boolean
  onCancel: () => void
}) {
  const editable = !row.submitted && !row.closed
  const status = row.refusal
    ? 'Refused'
    : row.resultId
      ? 'Sent'
      : row.closed
        ? 'Stopped'
        : row.error
          ? 'Needs attention'
          : row.queued
            ? 'Queued'
            : row.preparing !== undefined
              ? `Preparing… ${String(row.preparing)} %`
              : row.sending
                ? 'Sending audio…'
                : row.saving
                  ? 'Saving upload…'
                  : 'Audio sent'
  return (
    <li
      className="grid gap-3 py-3 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]"
      aria-label={row.name}
    >
      <div className="min-w-0">
        <p className="font-medium break-words">{row.name}</p>
        <p className="text-sm text-muted-foreground">{formatBytes(row.size)}</p>
        {editable && (
          <Field
            label={single ? 'Title' : `Title for ${row.name}`}
            required
            maxLength={200}
            value={row.title}
            onChange={(event) => {
              setUploadTitle(row.id, event.target.value)
            }}
          />
        )}
        {!editable && !row.refusal && <p className="break-words">{row.title}</p>}
      </div>
      <div className="min-w-0 space-y-2 text-sm">
        <p role="status">
          <span className="sr-only">{row.name} </span>
          {status}
        </p>
        {row.sending && (
          <progress
            max={100}
            value={row.percent}
            aria-label={`Progress for ${row.name}`}
            className="w-full"
          />
        )}
        {row.refusal && <FormError message={`${row.name}: ${row.refusal}`} />}
        {row.notice && <p>{row.notice}</p>}
        {Boolean(row.error) && <FormError message={`${row.name}: ${uploadError(row.error)}`} />}
        <div className="flex flex-wrap gap-2">
          {row.resultId && (
            <Link
              to="/tracks/$trackId"
              params={{ trackId: row.resultId }}
              className="text-primary underline"
            >
              View track
            </Link>
          )}
          {!row.closed && Boolean(row.error) && (
            <Button
              type="button"
              variant="outline"
              aria-label={`Retry ${row.name}`}
              onClick={() => {
                retryUpload(row.id)
              }}
            >
              Retry
            </Button>
          )}
          {!row.resultId && (row.closed || !row.detailsSaved) && (
            <Button
              type="button"
              variant="outline"
              aria-label={`${row.closed ? 'Remove' : 'Cancel'} ${row.name}`}
              onClick={onCancel}
            >
              {row.closed ? 'Remove' : 'Cancel'}
            </Button>
          )}
        </div>
      </div>
    </li>
  )
}

/** Shown when the API says the terms changed or were never accepted: accept, then carry on. */
function TermsGate({ onAccepted }: { onAccepted: () => void }) {
  const [checked, setChecked] = useState(false)
  const terms = useQuery({
    queryKey: ['terms'],
    queryFn: async () => (await currentTerms({ throwOnError: true })).data,
  })
  const accept = useMutation({
    mutationFn: async (version: string) =>
      acceptTerms({ body: { terms_version: version }, throwOnError: true }),
    onSuccess: onAccepted,
  })
  return (
    <section aria-labelledby="terms-gate" className="mt-6 space-y-4">
      <h2 id="terms-gate" className="text-lg font-semibold">
        Accept the terms first
      </h2>
      <p className="text-sm">
        You need to accept the current terms of use before you can post. Your file is not lost: it
        uploads right after.
      </p>
      <label className="flex items-start gap-2 text-sm">
        <input
          type="checkbox"
          className="mt-1"
          checked={checked}
          disabled={terms.data === undefined}
          onChange={(event) => {
            setChecked(event.target.checked)
          }}
        />
        <span>I accept the terms of use{terms.data ? ` (version ${terms.data.version})` : ''}</span>
      </label>
      {terms.isError && <FormError message={problemMessage(terms.error)} />}
      <FormError message={accept.isError ? problemMessage(accept.error) : null} />
      <Button
        disabled={!checked || !terms.data || accept.isPending}
        onClick={() => {
          if (terms.data) accept.mutate(terms.data.version)
        }}
      >
        {accept.isPending ? 'Saving…' : 'Accept and upload'}
      </Button>
    </section>
  )
}

/**
 * Poll the track until the worker has made it playable, then offer Publish at once; keep
 * polling while the analysis, a job of its own (D-051), is still running.
 */
function Result({ trackId, onNewUpload }: { trackId: string; onNewUpload: () => void }) {
  const queryClient = useQueryClient()
  const [startedAt] = useState(() => Date.now())
  const [gaveUp, setGaveUp] = useState(false)
  const track = useQuery({
    queryKey: ['track', trackId],
    queryFn: async () => (await getTrack({ path: { track_id: trackId }, throwOnError: true })).data,
    refetchInterval: (query) => {
      const data = query.state.data
      if (data && !needsPolling(data)) return false
      if (Date.now() - startedAt > POLL_GIVE_UP_MS) return false
      return pollDelayMs(query.state.dataUpdateCount)
    },
  })
  const data = track.data
  const settled = data !== undefined && isSettled(data.status)
  const done = data !== undefined && !needsPolling(data)

  useEffect(() => {
    if (done) return
    const timer = setTimeout(
      () => {
        setGaveUp(true)
      },
      Math.max(0, POLL_GIVE_UP_MS - (Date.now() - startedAt) + 500),
    )
    return () => {
      clearTimeout(timer)
    }
  }, [done, startedAt])

  const publish = useMutation({
    mutationFn: async () =>
      (await publishTrack({ path: { track_id: trackId }, throwOnError: true })).data,
    onSuccess: (published) => {
      queryClient.setQueryData(['track', trackId], published)
    },
  })

  return (
    <>
      <h1 className="text-3xl font-bold">{data?.title ?? 'Your upload'}</h1>
      <Button variant="outline" className="mt-4" onClick={onNewUpload}>
        Upload another file
      </Button>
      {track.isError && !data ? (
        <FormError message={problemMessage(track.error)} />
      ) : !data || !settled ? (
        <p role="status" aria-live="polite" className="mt-4">
          {gaveUp
            ? 'Processing is taking longer than usual. You can leave this page; the track stays in your uploads.'
            : data?.status === 'processing'
              ? 'Preparing your track for playback…'
              : 'Upload received. Waiting for processing…'}
        </p>
      ) : (
        <Outcome
          track={data}
          analysisGaveUp={gaveUp}
          publishing={publish.isPending}
          publishError={publish.isError ? problemMessage(publish.error) : null}
          onPublish={() => {
            publish.mutate()
          }}
          onCorrected={(corrected) => {
            queryClient.setQueryData(['track', trackId], corrected)
          }}
        />
      )}
    </>
  )
}

function Outcome({
  track,
  analysisGaveUp,
  publishing,
  publishError,
  onPublish,
  onCorrected,
}: {
  track: Track
  analysisGaveUp: boolean
  publishing: boolean
  publishError: string | null
  onPublish: () => void
  onCorrected: (track: Track) => void
}) {
  if (track.status === 'rejected' || track.status === 'failed' || track.status === 'removed') {
    return (
      <div role="alert" className="mt-4 space-y-2 rounded-xl border border-danger px-3 py-2">
        <p className="font-medium text-danger">
          {track.status === 'rejected'
            ? 'This file was rejected.'
            : track.status === 'failed'
              ? 'Processing failed.'
              : 'This track was removed.'}
        </p>
        {track.status_reason && <p className="text-sm">{track.status_reason}</p>}
      </div>
    )
  }
  if (track.status === 'held_for_review') {
    return (
      <div
        role="status"
        className="mt-4 space-y-2 rounded-xl border border-border bg-surface px-3 py-2"
      >
        <p className="font-medium">Held for review.</p>
        <p className="text-sm">
          {track.status_reason ?? 'A moderator will look at this track before it can be published.'}
        </p>
      </div>
    )
  }

  const published = track.status === 'published'
  return (
    <section aria-label="Upload result" className="mt-4 space-y-4">
      <p role="status" aria-live="polite">
        {published ? 'Published.' : 'Your track is ready. You can publish it now.'}
      </p>
      {track.duration_ms !== null && (
        <p className="text-sm">
          <span className="text-muted-foreground">Length</span> {formatTime(track.duration_ms)}
        </p>
      )}
      <section aria-label="Analysis results" className="space-y-2">
        {track.analysis_status === 'done' ? (
          <AnalysisResults track={track} onCorrected={onCorrected} />
        ) : (
          <AnalysisNote
            status={track.analysis_status}
            analysing={isAnalysing(track)}
            gaveUp={analysisGaveUp}
          />
        )}
      </section>
      <FormError message={publishError} />
      {published ? (
        <p>
          <Link
            to="/tracks/$trackId"
            params={{ trackId: track.id }}
            className="text-primary underline"
          >
            Go to the track page
          </Link>
        </p>
      ) : (
        <Button disabled={publishing} onClick={onPublish}>
          {publishing ? 'Publishing…' : 'Publish'}
        </Button>
      )}
    </section>
  )
}

/** BPM, key, genre and style: the uploader's corrections where there are any, else the analysis. */
function AnalysisResults({
  track,
  onCorrected,
}: {
  track: Track
  onCorrected: (track: Track) => void
}) {
  const analysis = track.analysis
  const { bpm, genre, style } = track.effective
  const corrected = track.overrides?.bpm != null
  return (
    <>
      <p role="status" aria-live="polite" className="text-sm">
        Analysis finished.
      </p>
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-muted-foreground">BPM</dt>
        <dd data-testid="result-bpm" aria-live="polite">
          {bpm != null ? formatBpm(bpm) : 'Not detected'}
          {corrected && analysis?.bpm != null && (
            <span className="ml-2 text-xs text-muted-foreground">
              (corrected, detected {formatBpm(analysis.bpm)})
            </span>
          )}
          {analysis?.octave_flag && !corrected && (
            <span className="ml-2 rounded-full border border-border px-2 py-0.5 text-xs">
              May be half or double time
            </span>
          )}
          <BpmButtons track={track} onChanged={onCorrected} />
        </dd>
        <dt className="text-muted-foreground">Key</dt>
        <dd data-testid="result-key">
          {analysis?.key
            ? `${analysis.key}${analysis.scale ? ` ${analysis.scale}` : ''}`
            : 'Not detected'}
        </dd>
        <dt className="text-muted-foreground">Genre</dt>
        <dd aria-live="polite">
          <ul aria-label="Genre and style" className="flex flex-wrap gap-2">
            {genre && (
              <li
                data-testid="result-genre"
                className="rounded-full bg-muted px-3 py-0.5 text-xs font-medium"
              >
                {genre}
              </li>
            )}
            {style && (
              <li
                data-testid="result-style"
                className="rounded-full border border-border px-3 py-0.5 text-xs"
              >
                {style}
              </li>
            )}
            {!genre && !style && <li>Not detected</li>}
          </ul>
        </dd>
      </dl>
      <CorrectionForm
        key={`${String(bpm)}-${genre ?? ''}-${style ?? ''}`}
        track={track}
        onChanged={onCorrected}
      />
    </>
  )
}
