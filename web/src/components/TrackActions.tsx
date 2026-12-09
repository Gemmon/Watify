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
import { Input } from './ui/input'
import { Label } from './ui/label'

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
      <Button
        variant="outline"
        aria-pressed={isLiked}
        disabled={liked.isPending || toggle.isPending}
        onClick={() => {
          toggle.mutate()
        }}
      >
        {isLiked ? 'Liked' : 'Like'}
      </Button>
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
      <Button
        variant="outline"
        aria-pressed={following}
        disabled={profile.isPending || toggle.isPending}
        onClick={() => {
          toggle.mutate()
        }}
      >
        {following ? 'Following' : 'Follow'}
      </Button>
      {toggle.isError && (
        <p role="alert" className="mt-1 text-sm text-danger">
          {problemMessage(toggle.error)}
        </p>
      )}
    </div>
  )
}

const NEW_PLAYLIST = '__new'

/** Add a track to one of the caller's playlists, or to a new one made on the spot. */
export function AddToPlaylist({ trackId }: { trackId: string }) {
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
      setChosen(playlistId)
      setName('')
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
  return (
    <form onSubmit={submit} className="space-y-2" aria-label="Add to a playlist">
      <div>
        <Label htmlFor={selectId}>Playlist</Label>
        <select
          id={selectId}
          value={selected}
          onChange={(event) => {
            setChosen(event.target.value)
            add.reset()
          }}
          className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
        >
          {own.map((playlist) => (
            <option key={playlist.id} value={playlist.id}>
              {playlist.title}
            </option>
          ))}
          <option value={NEW_PLAYLIST}>New playlist…</option>
        </select>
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
      <Button type="submit" variant="outline" disabled={add.isPending || playlists.isPending}>
        Add to playlist
      </Button>
      {add.isSuccess && (
        <p role="status" className="text-sm">
          Added to {add.data.title}.
        </p>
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
    </form>
  )
}
