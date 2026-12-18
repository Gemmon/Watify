import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState, type SyntheticEvent } from 'react'
import {
  getMyFeed,
  getOnboardingGenres,
  getRecommendations,
  listGenres,
  listTracks,
  setOnboardingGenres,
  type RecommendationShelfName,
} from '../api/generated'
import { Shelf } from '../components/Shelf'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'

export const Route = createFileRoute('/')({ component: Home })

/** The API asks for at least this many onboarding genres (D-058). */
const MIN_GENRES = 3
const SHELF_SIZE = 20
/** A shelf is fetched when it is shown, not on every focus: each fetch logs impressions (D-058). */
const SHELF_STALE_MS = 5 * 60_000

function Home() {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  return signedIn ? (
    <>
      <h1 className="text-3xl font-bold">{t('common.home')}</h1>
      <SignedInShelves />
    </>
  ) : (
    <>
      <Welcome />
      <NewTracks />
    </>
  )
}

/** What a visitor sees first: what Watify is and the way in. */
function Welcome() {
  const { t } = useTranslation()
  return (
    <section
      aria-labelledby="welcome-title"
      className="relative isolate overflow-hidden rounded-3xl border border-border bg-surface p-6 sm:p-10"
    >
      {/* The waves of the logo, running out of the corner. */}
      <svg
        viewBox="0 0 100 100"
        aria-hidden="true"
        focusable="false"
        className="absolute -top-16 -right-16 -z-10 size-72 text-action opacity-40 max-sm:opacity-20"
      >
        <g fill="none" stroke="currentColor" strokeWidth="5">
          <circle cx="50" cy="50" r="18" />
          <circle cx="50" cy="50" r="32" strokeOpacity=".7" />
          <circle cx="50" cy="50" r="46" strokeOpacity=".4" />
        </g>
        <circle cx="50" cy="50" r="7" fill="currentColor" />
      </svg>
      <h1 id="welcome-title" className="max-w-md text-4xl leading-tight font-bold sm:text-5xl">
        {t('home.shareAndListenToMusic')}
      </h1>
      <p className="mt-3 max-w-md">{t('home.uploadYourTracksFindOthersByGenre')}</p>
      <div className="mt-6 flex flex-wrap gap-3">
        <Button asChild>
          <Link to="/register">{t('common.createAccount')}</Link>
        </Button>
        <Button asChild variant="outline">
          <Link to="/login">{t('common.logIn')}</Link>
        </Button>
      </div>
    </section>
  )
}

function NewTracks() {
  const { t } = useTranslation()
  const tracks = useQuery({
    queryKey: ['browse-new'],
    queryFn: async () =>
      (await listTracks({ query: { sort: 'new', limit: SHELF_SIZE }, throwOnError: true })).data
        .items,
  })
  return (
    <Shelf
      title={t('home.newTracks')}
      tracks={tracks.data}
      loading={tracks.isPending}
      error={tracks.error}
      source="search"
      empty={t('home.nothingHasBeenPublishedYet')}
    />
  )
}

function useShelf(shelf: RecommendationShelfName) {
  return useQuery({
    queryKey: ['recs', shelf],
    queryFn: async () =>
      (await getRecommendations({ query: { shelf, limit: SHELF_SIZE }, throwOnError: true })).data,
    staleTime: SHELF_STALE_MS,
    refetchOnWindowFocus: false,
  })
}

function SignedInShelves() {
  const { t } = useTranslation()
  const onboarding = useQuery({
    queryKey: ['me', 'onboarding-genres'],
    queryFn: async () => (await getOnboardingGenres({ throwOnError: true })).data.genres,
  })
  const forYou = useShelf('for_you')
  const because = useShelf('because_you_listened')
  const popular = useShelf('popular_in_genres')
  const feed = useQuery({
    queryKey: ['feed'],
    queryFn: async () =>
      (await getMyFeed({ query: { limit: SHELF_SIZE }, throwOnError: true })).data,
    staleTime: 0,
  })

  return (
    <>
      {onboarding.data && onboarding.data.length < MIN_GENRES && <OnboardingPicker />}
      <Shelf
        title={t('home.forYou')}
        tracks={forYou.data?.items.map((item) => item.track)}
        loading={forYou.isPending}
        error={forYou.error}
        source="recs:for_you"
        empty={t('home.nothingToRecommendYetPickSomeGenres')}
      />
      {because.data && because.data.items.length > 0 && (
        <Shelf
          title={t('home.becauseListened', {
            value: because.data.because?.title ?? t('home.aTrack'),
          })}
          tracks={because.data.items.map((item) => item.track)}
          loading={false}
          error={null}
          source="recs:because_you_listened"
          empty=""
        />
      )}
      <Shelf
        title={t('home.newFromPeopleYouFollow')}
        tracks={feed.data?.items}
        loading={feed.isPending}
        error={feed.error}
        source="feed"
        empty={t('home.followUploadersOnTheirProfileOrTrack')}
      />
      <Shelf
        title={t('home.popularInYourGenres')}
        tracks={popular.data?.items.map((item) => item.track)}
        loading={popular.isPending}
        error={popular.error}
        source="recs:popular_in_genres"
        empty={t('home.nothingHereYet')}
      />
    </>
  )
}

/** New listeners pick the genres For you starts from (D-021, D-058). */
function OnboardingPicker() {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
  })
  const [picked, setPicked] = useState<string[]>([])
  const save = useMutation({
    mutationFn: async () =>
      (await setOnboardingGenres({ body: { genres: picked }, throwOnError: true })).data,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['me', 'onboarding-genres'] })
      await queryClient.invalidateQueries({ queryKey: ['recs'] })
    },
  })

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (picked.length >= MIN_GENRES) save.mutate()
  }

  return (
    <form
      onSubmit={submit}
      aria-label={t('home.pickYourGenres')}
      className="mt-6 rounded-2xl border border-border bg-surface p-5"
    >
      <fieldset>
        <legend className="font-semibold">{t('home.whatDoYouLikeToListenTo')}</legend>
        <p className="mt-1 text-sm text-muted-foreground">
          {t('home.chooseGenres', { value: formatNumber(MIN_GENRES) })}
        </p>
        <div className="mt-3 flex flex-wrap gap-2 text-sm">
          {(genres.data ?? []).map(({ genre }) => (
            <label
              key={genre}
              className="relative cursor-pointer rounded-full border border-border bg-surface px-3 py-1 transition-colors hover:bg-muted has-checked:border-foreground has-checked:bg-foreground has-checked:text-background has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-primary"
            >
              <input
                type="checkbox"
                className="sr-only"
                checked={picked.includes(genre)}
                onChange={(event) => {
                  setPicked((now) =>
                    event.target.checked ? [...now, genre] : now.filter((name) => name !== genre),
                  )
                }}
              />
              {genre}
            </label>
          ))}
        </div>
      </fieldset>
      <Button
        type="submit"
        className="mt-4"
        disabled={picked.length < MIN_GENRES || save.isPending}
      >
        {t('home.saveGenres')}
      </Button>
      {save.isError && (
        <p role="alert" className="mt-2 text-sm text-danger">
          {problemMessage(save.error)}
        </p>
      )}
    </form>
  )
}
