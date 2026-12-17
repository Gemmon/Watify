import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { useId, useState } from 'react'
import {
  completeTrackCover,
  createTrackCoverUpload,
  deleteTrackCover,
  discardTrackUpload,
  type Track,
} from '../api/generated'
import { Cover } from '../components/Cover'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { myTracksKey } from './my-uploads'

const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const
type CoverType = (typeof COVER_TYPES)[number]
const MAX_COVER_BYTES = 10 * 1024 * 1024

/** A problem found here, before or after the image is sent, worded for the person. */
class CoverError extends Error {}

function isCoverType(type: string): type is CoverType {
  return (COVER_TYPES as readonly string[]).includes(type)
}

/**
 * The cover of a processed track: pick a new image or remove it. It changes at once, not
 * with "Save changes"; the worker resizes a new one and the track answers
 * `cover_processing` until it is done.
 */
export function CoverEditor({ track }: { track: Track }) {
  const queryClient = useQueryClient()
  const inputId = useId()
  const [local, setLocal] = useState<string | null>(null)
  const setTrack = (updated: Track) => {
    queryClient.setQueryData(['track', updated.id], updated)
  }
  const refresh = async () => {
    await queryClient.invalidateQueries({ queryKey: ['track', track.id], exact: true })
    await queryClient.invalidateQueries({ queryKey: myTracksKey(track.owner_id) })
  }

  const replace = useMutation({
    mutationFn: async (file: File) => {
      if (!isCoverType(file.type)) throw new CoverError('Pick a JPEG, PNG or WebP image.')
      if (file.size > MAX_COVER_BYTES) throw new CoverError('The image is larger than 10 MB.')
      const target = (
        await createTrackCoverUpload({
          path: { track_id: track.id },
          body: { content_type: file.type },
          throwOnError: true,
        })
      ).data
      const sent = await fetch(target.url, {
        method: target.method,
        headers: target.headers,
        body: file,
      })
      if (!sent.ok) throw new CoverError('The image could not be sent. Try again.')
      return (await completeTrackCover({ path: { track_id: track.id }, throwOnError: true })).data
    },
    onSuccess: async (updated) => {
      setTrack(updated)
      await refresh()
    },
    onError: () => {
      setLocal(null)
    },
  })
  const remove = useMutation({
    mutationFn: async () => {
      await deleteTrackCover({ path: { track_id: track.id }, throwOnError: true })
    },
    onSuccess: async () => {
      setLocal(null)
      await refresh()
    },
  })
  const busy = replace.isPending || remove.isPending
  const error = replace.error ?? remove.error
  const hasCover = local !== null || Boolean(track.media?.cover_256_url)

  return (
    <section aria-labelledby={`${inputId}-heading`} className="space-y-2">
      <h3 id={`${inputId}-heading`} className="font-medium">
        Cover
      </h3>
      <div className="flex items-center gap-4">
        {local ? (
          <img src={local} alt="" className="size-20 rounded-lg object-cover" />
        ) : (
          <Cover
            trackId={track.id}
            url={track.media?.cover_256_url}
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
              accept={COVER_TYPES.join(',')}
              className="sr-only"
              disabled={busy}
              onChange={(event) => {
                const file = event.target.files?.[0]
                event.target.value = ''
                if (!file) return
                setLocal(URL.createObjectURL(file))
                remove.reset()
                replace.mutate(file)
              }}
            />
          </label>
          {hasCover && (
            <Button
              type="button"
              variant="outline"
              className="px-3 py-1.5"
              disabled={busy}
              onClick={() => {
                replace.reset()
                remove.mutate()
              }}
            >
              Remove cover
            </Button>
          )}
        </div>
      </div>
      {(replace.isPending || track.cover_processing) && (
        <p role="status" className="text-sm text-muted-foreground">
          Preparing the new cover…
        </p>
      )}
      <FormError
        message={error instanceof CoverError ? error.message : error ? problemMessage(error) : null}
      />
    </section>
  )
}

/** Delete the track for good, after a second click that names it. */
export function DeleteTrack({ track, onDeleted }: { track: Track; onDeleted: () => void }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [confirming, setConfirming] = useState(false)
  const remove = useMutation({
    mutationFn: async () => {
      await discardTrackUpload({ path: { track_id: track.id }, throwOnError: true })
    },
    onSuccess: async () => {
      queryClient.removeQueries({ queryKey: ['track', track.id], exact: true })
      onDeleted()
      await queryClient.invalidateQueries({ queryKey: myTracksKey(track.owner_id) })
      await navigate({ to: '/uploads' })
    },
  })
  return (
    <section aria-label="Delete track" className="space-y-2 border-t border-border pt-3">
      {confirming ? (
        <>
          <p role="alert">
            Delete “{track.title}”? Its likes, comments and places in playlists go too. This cannot
            be undone.
          </p>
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
            <Button
              type="button"
              variant="outline"
              disabled={remove.isPending}
              onClick={() => {
                setConfirming(false)
                remove.reset()
              }}
            >
              Keep it
            </Button>
          </div>
        </>
      ) : (
        <Button
          type="button"
          variant="outline"
          className="text-danger"
          onClick={() => {
            setConfirming(true)
          }}
        >
          Delete track
        </Button>
      )}
      <FormError message={remove.isError ? problemMessage(remove.error) : null} />
    </section>
  )
}
