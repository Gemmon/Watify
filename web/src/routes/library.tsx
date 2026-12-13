import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useId, useState, type SyntheticEvent } from 'react'
import { createPlaylist, listMyPlaylists } from '../api/generated'
import { TermsPrompt } from '../components/TermsPrompt'
import { Button } from '../components/ui/button'
import { Input } from '../components/ui/input'
import { Label } from '../components/ui/label'
import { isTermsProblem } from '../lib/terms'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/library')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Library,
})

/** Your likes and your playlists. */
function Library() {
  const queryClient = useQueryClient()
  const nameId = useId()
  const [name, setName] = useState('')
  const playlists = useQuery({
    queryKey: ['me', 'playlists'],
    queryFn: async () =>
      (await listMyPlaylists({ query: { limit: 100 }, throwOnError: true })).data.items,
  })
  const create = useMutation({
    mutationFn: async () =>
      (await createPlaylist({ body: { title: name.trim() }, throwOnError: true })).data,
    onSuccess: async () => {
      setName('')
      await queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] })
    },
  })

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (name.trim()) create.mutate()
  }

  return (
    <>
      <h1 className="text-2xl font-semibold">Library</h1>
      <p className="mt-2">
        <Link to="/likes" className="text-primary underline underline-offset-4">
          Liked tracks
        </Link>
      </p>
      <section aria-labelledby="my-playlists" className="mt-8">
        <h2 id="my-playlists" className="text-xl font-semibold">
          Your playlists
        </h2>
        {playlists.isPending ? (
          <p className="mt-2" role="status">
            Loading…
          </p>
        ) : playlists.isError ? (
          <p className="mt-2 text-danger" role="alert">
            {problemMessage(playlists.error)}
          </p>
        ) : playlists.data.length === 0 ? (
          <p className="mt-2">No playlists yet.</p>
        ) : (
          <ul
            aria-label="Your playlists"
            className="mt-2 divide-y divide-border overflow-hidden rounded-2xl border border-border bg-surface"
          >
            {playlists.data.map((playlist) => (
              <li key={playlist.id} className="px-4 py-3">
                <Link
                  to="/playlists/$playlistId"
                  params={{ playlistId: playlist.id }}
                  className="underline-offset-4 hover:underline"
                >
                  {playlist.title}
                </Link>{' '}
                <span className="text-sm text-muted-foreground">
                  ({playlist.track_count} {playlist.track_count === 1 ? 'track' : 'tracks'}
                  {playlist.visibility === 'private' ? ', private' : ''})
                </span>
              </li>
            ))}
          </ul>
        )}
        <form onSubmit={submit} aria-label="New playlist" className="mt-4 space-y-2">
          <Label htmlFor={nameId}>Playlist name</Label>
          <Input
            id={nameId}
            value={name}
            maxLength={100}
            required
            onChange={(event) => {
              setName(event.target.value)
            }}
          />
          <Button type="submit" disabled={create.isPending}>
            Create playlist
          </Button>
          {create.isError &&
            (isTermsProblem(create.error) ? (
              <TermsPrompt
                onAccepted={() => {
                  create.reset()
                }}
              />
            ) : (
              <p role="alert" className="text-sm text-danger">
                {problemMessage(create.error)}
              </p>
            ))}
        </form>
      </section>
    </>
  )
}
