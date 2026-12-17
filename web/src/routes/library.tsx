import { useTranslation } from 'react-i18next'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useId, useState, type SyntheticEvent } from 'react'
import { createPlaylist, listMyPlaylists } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { PlaylistGrid } from '../components/PlaylistGrid'
import { TermsPrompt } from '../components/TermsPrompt'
import { IconButton } from '../components/ui/icon-button'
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
  const { t } = useTranslation()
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
      <h1 className="text-3xl font-bold">{t('library.library')}</h1>
      <Link to="/uploads" className="mt-3 inline-block text-primary underline">
        {t('library.myUploads')}
      </Link>
      <form
        onSubmit={submit}
        aria-label={t('library.newPlaylist')}
        className="mt-6 space-y-3 rounded-2xl border border-border bg-surface p-5"
      >
        <div>
          <Label htmlFor={nameId}>{t('library.newPlaylistName')}</Label>
          <div className="flex items-center gap-2">
            <Input
              id={nameId}
              value={name}
              maxLength={100}
              required
              onChange={(event) => {
                setName(event.target.value)
              }}
            />
            <IconButton
              type="submit"
              variant="primary"
              icon="plus"
              label={t('library.createPlaylist')}
              disabled={create.isPending}
            />
          </div>
        </div>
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
      <section aria-labelledby="my-playlists" className="mt-8">
        <h2 id="my-playlists" className="text-xl font-semibold">
          {t('library.yourPlaylists')}
        </h2>
        {playlists.isPending ? (
          <p className="mt-2" role="status">
            {t('common.loading')}
          </p>
        ) : playlists.isError ? (
          <p className="mt-2 text-danger" role="alert">
            {problemMessage(playlists.error)}
          </p>
        ) : (
          <div className="mt-3 space-y-3">
            <PlaylistGrid playlists={playlists.data} label={t('library.yourPlaylists')} withLikes />
            {playlists.data.length === 0 && (
              <EmptyState icon="playlistAdd" text={t('library.empty')} />
            )}
          </div>
        )}
      </section>
    </>
  )
}
