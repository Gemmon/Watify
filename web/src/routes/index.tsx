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
  const signedIn = useSignedIn()
  return (
    <>
      <h1 className="text-2xl font-semibold">Watify</h1>
      <p className="mt-2">Share and listen to music.</p>
      <p className="mt-2 text-sm">
        <Link to="/search" className="text-primary underline underline-offset-4">
          Search
        </Link>{' '}
        or{' '}
        <Link to="/browse" className="text-primary underline underline-offset-4">
          browse by genre and BPM
        </Link>
        .
      </p>
      {signedIn ? (
        <SignedInShelves />
      ) : (
        <>
          <p className="mt-4">
            <Link to="/login" className="text-primary underline">
              Log in
            </Link>{' '}
            or{' '}
            <Link to="/register" className="text-primary underline">
              create an account
            </Link>
            .
          </p>
          <NewTracks />
        </>
      )}
    </>
  )
}

function NewTracks() {
  const tracks = useQuery({
    queryKey: ['browse-new'],
    queryFn: async () =>
      (await listTracks({ query: { sort: 'new', limit: SHELF_SIZE }, throwOnError: true })).data
        .items,
  })
  return (
    <Shelf
      title="New tracks"
      tracks={tracks.data}
      loading={tracks.isPending}
      error={tracks.error}
      source="search"
      empty="Nothing has been published yet."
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
      <p className="mt-4" role="status">
        You are signed in.
      </p>
      {onboarding.data && onboarding.data.length < MIN_GENRES && <OnboardingPicker />}
      <Shelf
        title="For you"
        tracks={forYou.data?.items.map((item) => item.track)}
        loading={forYou.isPending}
        error={forYou.error}
        source="recs:for_you"
        empty="Nothing to recommend yet. Pick some genres, follow people or listen to a few tracks."
      />
      {because.data && because.data.items.length > 0 && (
        <Shelf
          title={`Because you listened to ${because.data.because?.title ?? 'a track'}`}
          tracks={because.data.items.map((item) => item.track)}
          loading={false}
          error={null}
          source="recs:because_you_listened"
          empty=""
        />
      )}
      <Shelf
        title="New from people you follow"
        tracks={feed.data?.items}
        loading={feed.isPending}
        error={feed.error}
        source="feed"
        empty="Follow uploaders on their profile or track page to see their new tracks here."
      />
      <Shelf
        title="Popular in your genres"
        tracks={popular.data?.items.map((item) => item.track)}
        loading={popular.isPending}
        error={popular.error}
        source="recs:popular_in_genres"
        empty="Nothing here yet."
      />
    </>
  )
}

/** New listeners pick the genres For you starts from (D-021, D-058). */
function OnboardingPicker() {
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
      aria-label="Pick your genres"
      className="mt-6 rounded-2xl border border-border bg-surface p-5"
    >
      <fieldset>
        <legend className="font-semibold">What do you like to listen to?</legend>
        <p className="mt-1 text-sm text-muted-foreground">
          Pick at least {MIN_GENRES} genres; For you starts from them.
        </p>
        <div className="mt-3 grid grid-cols-2 gap-2 text-sm">
          {(genres.data ?? []).map(({ genre }) => (
            <label key={genre} className="flex items-center gap-2">
              <input
                type="checkbox"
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
        Save genres
      </Button>
      {save.isError && (
        <p role="alert" className="mt-2 text-sm text-danger">
          {problemMessage(save.error)}
        </p>
      )}
    </form>
  )
}
