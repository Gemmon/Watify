import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState, type SyntheticEvent } from 'react'
import {
  addPlaylistTrack,
  createPlaylist,
  followUser,
  likeTrack,
  listMyPlaylists,
  unfollowUser,
  unlikeTrack,
} from '../api/generated'
import { problemMessage } from '../lib/problem'
import { useLikedIds, useProfile } from '../lib/queries'
import { isTermsProblem } from '../lib/terms'
import { TermsPrompt } from './TermsPrompt'
import { Button } from './ui/button'
import { Dialog } from './ui/dialog'
import { IconButton } from './ui/icon-button'
import { Input } from './ui/input'
import { Label } from './ui/label'
import { Select } from './ui/select'

export function LikeButton({ trackId }: { trackId: string }) {
  const queryClient = useQueryClient()
  const liked = useLikedIds()
  const isLiked = liked.data?.has(trackId) ?? false
  const toggle = useMutation({
    mutationFn: async () => {
      if (isLiked) await unlikeTrack({ path: { track_id: trackId }, throwOnError: true })
      else await likeTrack({ path: { track_id: trackId }, throwOnError: true })
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['me', 'liked-ids'] }),
        queryClient.invalidateQueries({ queryKey: ['me', 'likes'] }),
      ])
    },
  })
  return (
    <div>
      <IconButton
        icon="heart"
        label={isLiked ? 'Liked' : 'Like'}
        aria-pressed={isLiked}
        disabled={liked.isPending || toggle.isPending}
        onClick={() => {
          toggle.mutate()
        }}
      />
      {toggle.isError && (
        <p role="alert" className="mt-1 text-sm text-danger">
          {problemMessage(toggle.error)}
        </p>
      )}
    </div>
  )
}

export function FollowButton({ userId }: { userId: string }) {
  const queryClient = useQueryClient()
  const profile = useProfile(userId)
  const following = profile.data?.followed_by_me ?? false
  const toggle = useMutation({
    mutationFn: async () => {
      if (following) await unfollowUser({ path: { user_id: userId }, throwOnError: true })
      else await followUser({ path: { user_id: userId }, throwOnError: true })
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['user', userId] }),
        queryClient.invalidateQueries({ queryKey: ['feed'] }),
        queryClient.invalidateQueries({ queryKey: ['recs'] }),
      ])
    },
  })
  return (
    <div>
      <IconButton
        icon={following ? 'following' : 'follow'}
        label={following ? 'Following' : 'Follow'}
        aria-pressed={following}
        iconClassName="fill-none"
        disabled={profile.isPending || toggle.isPending}
        onClick={() => {
          toggle.mutate()
        }}
      />
      {toggle.isError && (
        <p role="alert" className="mt-1 text-sm text-danger">
          {problemMessage(toggle.error)}
        </p>
      )}
    </div>
  )
}

const NEW_PLAYLIST = '__new'

/** The button that opens the playlist choice in a dialog. */
export function AddToPlaylistButton({ trackId }: { trackId: string }) {
  const [open, setOpen] = useState(false)
  const close = () => {
    setOpen(false)
  }
  return (
    <>
      <IconButton
        icon="playlistAdd"
        label="Add to playlist"
        aria-haspopup="dialog"
        onClick={() => {
          setOpen(true)
        }}
      />
      {open && (
        <Dialog title="Add to a playlist" onClose={close}>
          <AddToPlaylist trackId={trackId} onClose={close} />
        </Dialog>
      )}
    </>
  )
}

/** Add a track to one of the caller's playlists, or to a new one made on the spot. */
function AddToPlaylist({ trackId, onClose }: { trackId: string; onClose: () => void }) {
  const queryClient = useQueryClient()
  const selectId = useId()
  const nameId = useId()
  const playlists = useQuery({
    queryKey: ['me', 'playlists'],
    queryFn: async () =>
      (await listMyPlaylists({ query: { limit: 100 }, throwOnError: true })).data.items,
  })
  const [chosen, setChosen] = useState<string | null>(null)
  const [name, setName] = useState('')
  const own = (playlists.data ?? []).filter((playlist) => !playlist.removed)
  // Until the person picks, the first playlist (or a new one when there are none).
  const selected = chosen ?? own[0]?.id ?? NEW_PLAYLIST
  const creating = selected === NEW_PLAYLIST

  const add = useMutation({
    mutationFn: async () => {
      let playlistId = selected
      let title = own.find((playlist) => playlist.id === selected)?.title ?? ''
      if (creating) {
        const made = (await createPlaylist({ body: { title: name.trim() }, throwOnError: true }))
          .data
        playlistId = made.id
        title = made.title
      }
      await addPlaylistTrack({
        path: { playlist_id: playlistId },
        body: { track_id: trackId },
        throwOnError: true,
      })
      return { playlistId, title }
    },
    onSuccess: async ({ playlistId }) => {
      await queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] })
      await queryClient.invalidateQueries({ queryKey: ['playlist', playlistId] })
    },
  })

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (!creating || name.trim()) add.mutate()
  }

  const conflict =
    add.isError &&
    typeof add.error === 'object' &&
    'status' in add.error &&
    add.error.status === 409
  if (add.isSuccess) {
    return (
      <>
        <p role="status">Added to {add.data.title}.</p>
        <Button type="button" onClick={onClose}>
          Close
        </Button>
      </>
    )
  }
  return (
    <form onSubmit={submit} className="space-y-3" aria-label="Add to a playlist">
      <div>
        <Label htmlFor={selectId}>Playlist</Label>
        <Select
          id={selectId}
          value={selected}
          onChange={(event) => {
            setChosen(event.target.value)
            add.reset()
          }}
        >
          {own.map((playlist) => (
            <option key={playlist.id} value={playlist.id}>
              {playlist.title}
            </option>
          ))}
          <option value={NEW_PLAYLIST}>New playlist…</option>
        </Select>
      </div>
      {creating && (
        <div>
          <Label htmlFor={nameId}>New playlist name</Label>
          <Input
            id={nameId}
            value={name}
            maxLength={100}
            required
            onChange={(event) => {
              setName(event.target.value)
            }}
          />
        </div>
      )}
      {add.isError &&
        (isTermsProblem(add.error) ? (
          <TermsPrompt
            onAccepted={() => {
              add.reset()
            }}
          />
        ) : (
          <p role="alert" className="text-sm text-danger">
            {conflict ? 'That track is already in this playlist.' : problemMessage(add.error)}
          </p>
        ))}
      <div className="flex gap-2">
        <Button type="submit" disabled={add.isPending || playlists.isPending}>
          Add
        </Button>
        <Button type="button" variant="outline" onClick={onClose}>
          Cancel
        </Button>
      </div>
    </form>
  )
}
