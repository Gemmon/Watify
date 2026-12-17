import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { useId, useState } from 'react'
import { discardTrackUpload, type Track } from '../api/generated'
import { Cover } from '../components/Cover'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { problemMessage } from '../lib/problem'
import { removeFromQueue } from '../player/controller'
import { myTracksKey } from './my-uploads'
import { COVER_ACCEPT, coverProblem, type CoverChange } from './track-manage'

/**
 * The cover in the track editor: pick a new image or remove it. Nothing is sent here; the
 * editor sends the change with "Save changes", and "Cancel" drops it (#122).
 */
export function CoverEditor({
  track,
  change,
  onChange,
  disabled,
}: {
  track: Track
  change: CoverChange | null
  onChange: (change: CoverChange | null) => void
  disabled?: boolean
}) {
  const inputId = useId()
  const [problem, setProblem] = useState<string | null>(null)
  const preview = change?.kind === 'replace' ? change.preview : null
  const hasCover =
    change?.kind === 'replace' || (change?.kind !== 'remove' && Boolean(track.media?.cover_256_url))

  return (
    <section aria-labelledby={`${inputId}-heading`} className="space-y-2">
      <h3 id={`${inputId}-heading`} className="font-medium">
        Cover
      </h3>
      <div className="flex items-center gap-4">
        {preview ? (
          <img src={preview} alt="" className="size-20 rounded-lg object-cover" />
        ) : (
          <Cover
            trackId={track.id}
            url={change?.kind === 'remove' ? null : track.media?.cover_256_url}
            className="size-20 rounded-lg"
          />
        )}
        <div className="flex flex-wrap gap-2">
          <label
            htmlFor={inputId}
            className="inline-flex cursor-pointer items-center rounded-md border border-border px-3 py-1.5 text-sm hover:bg-muted has-[:disabled]:cursor-not-allowed has-[:disabled]:opacity-50"
          >
            {hasCover ? 'Change cover' : 'Add cover'}
            <input
              id={inputId}
              type="file"
              accept={COVER_ACCEPT}
              className="sr-only"
              disabled={disabled}
              onChange={(event) => {
                const file = event.target.files?.[0]
                event.target.value = ''
                if (!file) return
                const found = coverProblem(file)
                setProblem(found)
                if (found) return
                onChange({ kind: 'replace', file, preview: URL.createObjectURL(file) })
              }}
            />
          </label>
          {hasCover && (
            <Button
              type="button"
              variant="outline"
              className="px-3 py-1.5"
              disabled={disabled}
              onClick={() => {
                setProblem(null)
                onChange({ kind: 'remove' })
              }}
            >
              Remove cover
            </Button>
          )}
          {change && (
            <Button
              type="button"
              variant="link"
              className="py-1.5"
              disabled={disabled}
              onClick={() => {
                onChange(null)
              }}
            >
              Keep the current cover
            </Button>
          )}
        </div>
      </div>
      {change && (
        <p className="text-sm text-muted-foreground">
          {change.kind === 'remove'
            ? 'The cover goes when you save.'
            : 'The new cover is used when you save.'}
        </p>
      )}
      {track.cover_processing && (
        <p role="status" className="text-sm text-muted-foreground">
          Preparing the new cover…
        </p>
      )}
      <FormError message={problem} />
    </section>
  )
}

/** "Delete track" from the track menu: asks first, then deletes and goes to My uploads (D-088). */
export function DeleteTrackDialog({ track, onClose }: { track: Track; onClose: () => void }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const remove = useMutation({
    mutationFn: async () => {
      await discardTrackUpload({ path: { track_id: track.id }, throwOnError: true })
    },
    onSuccess: async () => {
      queryClient.removeQueries({ queryKey: ['track', track.id], exact: true })
      removeFromQueue(track.id)
      onClose()
      await queryClient.invalidateQueries({ queryKey: myTracksKey(track.owner_id) })
      await navigate({ to: '/uploads' })
    },
  })
  return (
    <Dialog title={`Delete “${track.title}”?`} onClose={onClose}>
      <p>Its likes, comments and places in playlists go too. This cannot be undone.</p>
      <FormError message={remove.isError ? problemMessage(remove.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          className="bg-danger text-white hover:bg-danger/90"
          disabled={remove.isPending}
          onClick={() => {
            remove.mutate()
          }}
        >
          {remove.isPending ? 'Deleting…' : 'Delete for good'}
        </Button>
        <Button type="button" variant="outline" disabled={remove.isPending} onClick={onClose}>
          Keep it
        </Button>
      </div>
    </Dialog>
  )
}
