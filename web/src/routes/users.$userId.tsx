import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { listUserPlaylists, listUserTracks } from '../api/generated'
import { FollowButton } from '../components/TrackActions'
import { Avatar } from '../components/Avatar'
import { Cover } from '../components/Cover'
import { EmptyState } from '../components/EmptyState'
import { Hero } from '../components/Hero'
import { PlaylistGrid } from '../components/PlaylistGrid'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { useProfile } from '../lib/queries'
import { useSignedIn } from '../lib/session'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'

export const Route = createFileRoute('/users/$userId')({ component: Profile })

const PAGE_SIZE = 20

function Profile() {
  const { t } = useTranslation()
  const { userId } = Route.useParams()
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  const own = me === userId
  const account = useMe()
  const profile = useProfile(userId)

  if (profile.isPending) return <p role="status">{t('common.loading')}</p>
  if (profile.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(profile.error)}
      </p>
    )
  }
  const data = profile.data
  return (
    <>
      <Hero
        title={data.display_name}
        byline={
          <p data-testid="profile-counts">
            {t('users.followerCount', {
              count: data.followers,
              number: formatNumber(data.followers),
            })}{' '}
            {t('users.following')} {data.following}
          </p>
        }
        cover={
          <Avatar
            name={data.display_name}
            // Only your own answer carries the picture; other profiles show the initial.
            url={own ? account.data?.avatar_url : null}
            className="size-28 text-5xl shadow-xl sm:size-36 sm:text-6xl"
          />
        }
        backdrop={<Cover trackId={data.id} url={null} className="size-full" />}
      >
        {signedIn && !own ? (
          <div className="flex items-start gap-2">
            <FollowButton userId={userId} />
            <div className="ml-auto flex gap-2">
              <ReportButton targetType="user" targetId={userId} />
              <BlockButton userId={userId} displayName={data.display_name} />
            </div>
          </div>
        ) : !signedIn ? (
          <p className="text-sm">
            <Link to="/login" className="text-primary underline underline-offset-4">
              {t('common.signIn')}
            </Link>{' '}
            {t('users.toFollow')}
          </p>
        ) : null}
      </Hero>
      {account.data?.role === 'admin' && (
        <Link
          to="/admin/users/$userId"
          params={{ userId }}
          className="mt-4 inline-block text-primary underline"
        >
          {t('users.manageUser')}
        </Link>
      )}
      <Uploads userId={userId} own={own} />
      <Playlists userId={userId} own={own} />
    </>
  )
}

function Uploads({ userId, own }: { userId: string; own: boolean }) {
  const { t } = useTranslation()
  const uploads = useInfiniteQuery({
    queryKey: ['user-tracks', userId],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listUserTracks({
          path: { user_id: userId },
          query: { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const tracks = uploads.data?.pages.flatMap((page) => page.items) ?? []
  return (
    <section aria-labelledby="uploads-heading" className="mt-8">
      <h2 id="uploads-heading" className="text-xl font-semibold">
        {t('users.uploads')}
      </h2>
      {uploads.isPending ? (
        <p className="mt-2" role="status">
          {t('common.loading')}
        </p>
      ) : uploads.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(uploads.error)}
        </p>
      ) : tracks.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="upload" text={t('users.emptyUploads')}>
            {own && (
              <Button asChild>
                <Link to="/upload">{t('users.uploadATrack')}</Link>
              </Button>
            )}
          </EmptyState>
        </div>
      ) : (
        <div className="mt-2">
          <TrackList tracks={tracks} label={t('users.uploads')} source="track" />
        </div>
      )}
      {uploads.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={uploads.isFetchingNextPage}
          onClick={() => {
            void uploads.fetchNextPage()
          }}
        >
          {t('common.showMore')}
        </Button>
      )}
    </section>
  )
}

function Playlists({ userId, own }: { userId: string; own: boolean }) {
  const { t } = useTranslation()
  const playlists = useQuery({
    queryKey: ['user-playlists', userId],
    queryFn: async () =>
      (
        await listUserPlaylists({
          path: { user_id: userId },
          query: { limit: 50 },
          throwOnError: true,
        })
      ).data.items,
  })
  return (
    <section aria-labelledby="playlists-heading" className="mt-8">
      <h2 id="playlists-heading" className="text-xl font-semibold">
        {t('users.playlists')}
      </h2>
      {playlists.isPending ? (
        <p className="mt-2" role="status">
          {t('common.loading')}
        </p>
      ) : playlists.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(playlists.error)}
        </p>
      ) : playlists.data.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="library" text={t('users.emptyPlaylists')}>
            {own && (
              <Button asChild variant="outline">
                <Link to="/library">{t('users.goToYourLibrary')}</Link>
              </Button>
            )}
          </EmptyState>
        </div>
      ) : (
        <div className="mt-3">
          <PlaylistGrid playlists={playlists.data} label={t('users.playlists')} />
        </div>
      )}
    </section>
  )
}
