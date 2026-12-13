import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useEffect, useState, type DragEvent, type SubmitEvent } from 'react'
import {
  acceptTerms,
  completeTrackUpload,
  createTrack,
  currentTerms,
  getTrack,
  publishTrack,
  type Track,
} from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Label } from '../components/ui/label'
import { Textarea } from '../components/ui/textarea'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'
import { formatTime } from '../player/format'
import { AnalysisNote } from '../components/analysis-note'
import { isAnalysing, isSettled, needsPolling, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { formatBpm } from '../upload/bpm'
import { BpmButtons, CorrectionForm } from '../upload/corrections'
import { putFile } from '../upload/put'
import { checkAudioFile, checkCoverFile, formatBytes } from '../upload/validate'

export const Route = createFileRoute('/upload')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Upload,
})

const MAX_TAGS = 10

/** True when the API refused because the user has not accepted the current terms (D-029). */
function isTermsNotAccepted(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    'type' in error &&
    typeof error.type === 'string' &&
    error.type.endsWith('terms-not-accepted')
  )
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : problemMessage(error)
}

function parseTags(text: string): string[] {
  return text
    .split(',')
    .map((tag) => tag.trim())
    .filter(Boolean)
}

function Upload() {
  const [file, setFile] = useState<File | null>(null)
  const [fileError, setFileError] = useState<string | null>(null)
  const [cover, setCover] = useState<File | null>(null)
  const [coverError, setCoverError] = useState<string | null>(null)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [tags, setTags] = useState('')
  const [dragging, setDragging] = useState(false)
  const [percent, setPercent] = useState(0)
  const [trackId, setTrackId] = useState<string | null>(null)
  const [needsTerms, setNeedsTerms] = useState(false)

  const chooseFile = (candidate: File | undefined) => {
    if (!candidate) return
    const problem = checkAudioFile(candidate)
    setFileError(problem)
    setFile(problem ? null : candidate)
    // A new file's name is a fair first title.
    if (!problem && !title) setTitle(candidate.name.replace(/\.[^.]+$/, ''))
  }

  const chooseCover = (candidate: File | undefined) => {
    if (!candidate) {
      setCover(null)
      setCoverError(null)
      return
    }
    const problem = checkCoverFile(candidate)
    setCoverError(problem)
    setCover(problem ? null : candidate)
  }

  const onDrop = (event: DragEvent) => {
    event.preventDefault()
    setDragging(false)
    chooseFile(event.dataTransfer.files[0])
  }

  const start = useMutation({
    mutationFn: async () => {
      if (!file) throw new Error('Choose an audio file first.')
      setPercent(0)
      const draft = (
        await createTrack({
          body: {
            title,
            description: description.trim() || null,
            tags: parseTags(tags).slice(0, MAX_TAGS),
            content_type: file.type,
            cover_content_type: cover
              ? (cover.type as 'image/jpeg' | 'image/png' | 'image/webp')
              : null,
          },
          throwOnError: true,
        })
      ).data
      if (cover && draft.cover_upload) await putFile(draft.cover_upload, cover)
      await putFile(draft.upload, file, (loaded, total) => {
        setPercent(Math.floor((loaded / total) * 100))
      })
      await completeTrackUpload({ path: { track_id: draft.track.id }, throwOnError: true })
      return draft.track.id
    },
    onSuccess: (id) => {
      setNeedsTerms(false)
      setTrackId(id)
    },
    onError: (error) => {
      if (isTermsNotAccepted(error)) setNeedsTerms(true)
    },
  })

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    if (file && title.trim()) start.mutate()
  }

  if (trackId) return <Result trackId={trackId} />

  const busy = start.isPending
  return (
    <>
      <h1 className="text-3xl font-bold">Upload a track</h1>
      {needsTerms ? (
        <TermsGate
          onAccepted={() => {
            setNeedsTerms(false)
            start.mutate()
          }}
        />
      ) : (
        <form
          onSubmit={onSubmit}
          className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <div
            onDragOver={(event) => {
              event.preventDefault()
              setDragging(true)
            }}
            onDragLeave={() => {
              setDragging(false)
            }}
            onDrop={onDrop}
            data-testid="drop-zone"
            className={`rounded-2xl border-2 border-dashed p-6 text-center focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary ${
              dragging ? 'border-primary bg-muted' : 'border-input bg-surface'
            }`}
          >
            <p className="text-sm">
              {file
                ? `${file.name} (${formatBytes(file.size)})`
                : 'Drop an audio file here, or use the button. Up to 200 MB.'}
            </p>
            <label className="mt-3 inline-flex cursor-pointer items-center rounded-full border border-border bg-surface px-4 py-2 text-sm font-medium hover:bg-muted">
              {file ? 'Choose another audio file' : 'Choose audio file'}
              <input
                type="file"
                accept="audio/*,.mp3,.wav,.flac,.ogg,.m4a,.aac,.opus"
                className="sr-only"
                disabled={busy}
                onChange={(event) => {
                  chooseFile(event.target.files?.[0])
                }}
              />
            </label>
          </div>
          <FormError message={fileError} />
          <Field
            label="Title"
            required
            maxLength={200}
            value={title}
            disabled={busy}
            onChange={(event) => {
              setTitle(event.target.value)
            }}
          />
          <div>
            <Label htmlFor="upload-description">Description (optional)</Label>
            <Textarea
              id="upload-description"
              rows={3}
              maxLength={5000}
              value={description}
              disabled={busy}
              onChange={(event) => {
                setDescription(event.target.value)
              }}
            />
          </div>
          <Field
            label="Tags (optional)"
            hint="Separate tags with commas; up to 10."
            value={tags}
            disabled={busy}
            onChange={(event) => {
              setTags(event.target.value)
            }}
          />
          <Field
            label="Cover image (optional)"
            type="file"
            accept="image/jpeg,image/png,image/webp"
            disabled={busy}
            hint="JPEG, PNG or WebP, up to 10 MB."
            onChange={(event) => {
              chooseCover(event.target.files?.[0])
            }}
          />
          <FormError message={coverError} />
          <FormError message={start.isError ? errorText(start.error) : null} />
          {busy && <UploadProgress percent={percent} />}
          <Button type="submit" disabled={!file || !title.trim() || busy}>
            {busy ? 'Uploading…' : 'Upload'}
          </Button>
        </form>
      )}
    </>
  )
}

/** Visible bar plus a polite announcement every 10 %, so a screen reader is not flooded. */
function UploadProgress({ percent }: { percent: number }) {
  const step = Math.min(100, Math.floor(percent / 10) * 10)
  return (
    <div>
      <progress
        max={100}
        value={percent}
        aria-label="Upload progress"
        className="w-full"
        data-testid="upload-progress"
      />
      <p className="text-sm text-muted-foreground" aria-hidden="true">
        {percent} %
      </p>
      <p role="status" aria-live="polite" className="sr-only">
        {`Uploading, ${String(step)} percent`}
      </p>
    </div>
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
function Result({ trackId }: { trackId: string }) {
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
        <Link to="/upload" reloadDocument className="text-sm text-primary underline">
          Upload another file
        </Link>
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
