import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { listMyLikes } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { PlayAllButton } from '../components/PlayAllButton'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/likes')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Likes,
})

/** Listen-event source for a list the listener made (D-042 sources). */
const SOURCE = 'playlist'
const PAGE_SIZE = 50

function Likes() {
  const { t } = useTranslation()
  const likes = useQuery({
    queryKey: ['me', 'likes'],
    queryFn: async () =>
      (await listMyLikes({ query: { limit: PAGE_SIZE }, throwOnError: true })).data.items,
  })
  const liked = (likes.data ?? []).map((like) => like.track)

  return (
    <>
      <h1 className="text-3xl font-bold">{t('likes.likedTracks')}</h1>
      {likes.isPending ? (
        <p className="mt-4" role="status">
          {t('common.loading')}
        </p>
      ) : likes.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(likes.error)}
        </p>
      ) : liked.length === 0 ? (
        <div className="mt-4">
          <EmptyState icon="heart" text={t('likes.empty')}>
            <Button asChild variant="outline">
              <Link to="/browse">{t('likes.browseMusic')}</Link>
            </Button>
          </EmptyState>
        </div>
      ) : (
        <>
          <div className="mt-4">
            <PlayAllButton tracks={liked} source={SOURCE} />
          </div>
          <div className="mt-4">
            <TrackList tracks={liked} label={t('likes.likedTracks')} source={SOURCE} />
          </div>
        </>
      )}
    </>
  )
}
