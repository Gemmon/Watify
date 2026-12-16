import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useEffect, useState, type DragEvent, type SubmitEvent } from 'react'
import { acceptTerms, currentTerms, getTrack, publishTrack, type Track } from '../api/generated'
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
import {
  abandonUnsubmitted,
  cancelUpload,
  clearUploadResult,
  pickAudio,
  problemType,
  retryUpload,
  submitUpload,
  uploadError,
  useUpload,
} from '../upload/manager'
import { checkAudioFile, checkCoverFile, formatBytes } from '../upload/validate'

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
  const { file, error, submitted, saving, resultId } = useUpload()
  const [autoPublish, setAutoPublish] = useState(true)
  const [fileError, setFileError] = useState<string | null>(null)
  const [cover, setCover] = useState<File | null>(null)
  const [coverError, setCoverError] = useState<string | null>(null)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [tags, setTags] = useState('')
  const [tagsError, setTagsError] = useState<string | null>(null)
  const [dragging, setDragging] = useState(false)
  const needsTerms = problemType(error, 'terms-not-accepted')

  const chooseFile = (candidate: File | undefined) => {
    if (!candidate) return
    const problem = checkAudioFile(candidate)
    setFileError(problem)
    if (!problem && !submitted) {
      pickAudio(candidate)
      if (!title) setTitle(candidate.name.replace(/\.[^.]+$/, '').slice(0, 200))
    }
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

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    if (file && title.trim()) {
      const trackTags = parseTags(tags).slice(0, MAX_TAGS)
      if (trackTags.some((tag) => Array.from(tag).length > MAX_TAG_LENGTH)) {
        setTagsError(`Use ${String(MAX_TAG_LENGTH)} characters or fewer per tag.`)
        return
      }
      submitUpload({
        details: {
          title: title.trim(),
          description: description.trim() || null,
          tags: trackTags,
          publish_when_ready: autoPublish,
        },
        cover,
      })
    }
  }

  if (resultId) {
    return (
      <Result
        trackId={resultId}
        onNewUpload={() => {
          setTitle('')
          setDescription('')
          setTags('')
          setTagsError(null)
          setAutoPublish(true)
          setCover(null)
          setCoverError(null)
          setFileError(null)
          clearUploadResult()
        }}
      />
    )
  }

  const busy = submitted
  return (
    <>
      <h1 className="text-3xl font-bold">Upload a track</h1>
      {needsTerms ? (
        <TermsGate onAccepted={retryUpload} />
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
              setTagsError(null)
            }}
          />
          <FormError message={tagsError} />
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
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={autoPublish}
              disabled={busy}
              onChange={(event) => {
                setAutoPublish(event.target.checked)
              }}
            />
            Publish when ready
          </label>
          {!submitted && file && (
            <Button type="button" variant="outline" onClick={abandonUnsubmitted}>
              Remove audio file
            </Button>
          )}
          <FormError message={error ? uploadError(error) : null} />
          {submitted && Boolean(error) && (
            <div className="flex flex-wrap gap-2">
              <Button type="button" onClick={retryUpload}>
                Retry upload
              </Button>
              <Button type="button" variant="outline" onClick={cancelUpload}>
                Cancel upload
              </Button>
            </div>
          )}
          <Button type="submit" disabled={!file || !title.trim() || busy}>
            {saving ? 'Saving…' : busy ? 'Upload started' : 'Upload'}
          </Button>
        </form>
      )}
    </>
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
