import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, useNavigate } from '@tanstack/react-router'
import { useId, useState, type SyntheticEvent } from 'react'
import { listGenres, search as searchApi } from '../api/generated'
import { BpmRange, SelectField } from '../components/filters'
import { EmptyState } from '../components/EmptyState'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { Input } from '../components/ui/input'
import { Label } from '../components/ui/label'
import { BPM_DOMAIN } from '../lib/bpm-range'
import { problemMessage } from '../lib/problem'
import { parseSearch, SEARCH_SORTS, type SearchParams, type SearchSort } from '../lib/search-params'

const NOTES = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B']
const PAGE_SIZE = 20

export const Route = createFileRoute('/search')({
  validateSearch: parseSearch,
  component: SearchPage,
})

function SearchPage() {
  const params = Route.useSearch()
  return (
    <>
      <h1 className="text-3xl font-bold">Search</h1>
      {/* A new search remounts the form so its fields follow the address. */}
      <SearchForm key={JSON.stringify(params)} params={params} />
      <Results params={params} />
    </>
  )
}

function SearchForm({ params }: { params: SearchParams }) {
  const navigate = useNavigate()
  const queryId = useId()
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
  })
  const [q, setQ] = useState(params.q ?? '')
  const [genre, setGenre] = useState(params.genre ?? '')
  const [note, setNote] = useState(params.key?.split(' ')[0]?.toUpperCase() ?? '')
  const [scale, setScale] = useState(params.key?.split(' ')[1]?.toLowerCase() ?? '')
  const [min, setMin] = useState(params.bpm_min ?? BPM_DOMAIN.min)
  const [max, setMax] = useState(params.bpm_max ?? BPM_DOMAIN.max)
  const [sort, setSort] = useState<SearchSort>(params.sort ?? 'relevance')

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    const next: SearchParams = {}
    if (q.trim()) next.q = q.trim()
    if (genre) next.genre = genre
    if (note) next.key = scale ? `${note} ${scale}` : note
    if (min > BPM_DOMAIN.min) next.bpm_min = min
    if (max < BPM_DOMAIN.max) next.bpm_max = max
    if (sort !== 'relevance') next.sort = sort
    void navigate({ to: '/search', search: next })
  }

  return (
    <form
      onSubmit={submit}
      role="search"
      aria-label="Search and filters"
      className="mt-4 space-y-4"
    >
      <div>
        <Label htmlFor={queryId}>Search words</Label>
        <Input
          id={queryId}
          type="search"
          value={q}
          onChange={(event) => {
            setQ(event.target.value)
          }}
        />
      </div>
      <fieldset className="space-y-3 rounded-2xl border border-border p-4">
        <legend className="px-1 text-sm font-medium">Filters</legend>
        <SelectField
          label="Genre"
          value={genre}
          onChange={setGenre}
          options={[
            { value: '', label: 'Any genre' },
            ...(genres.data ?? []).map((entry) => ({ value: entry.genre, label: entry.genre })),
          ]}
        />
        <BpmRange min={min} max={max} onMin={setMin} onMax={setMax} />
        <div className="grid grid-cols-2 gap-3">
          <SelectField
            label="Key"
            value={note}
            onChange={setNote}
            options={[
              { value: '', label: 'Any key' },
              ...NOTES.map((name) => ({ value: name, label: name })),
            ]}
          />
          <SelectField
            label="Scale"
            value={scale}
            onChange={setScale}
            disabled={!note}
            options={[
              { value: '', label: 'Major or minor' },
              { value: 'major', label: 'Major' },
              { value: 'minor', label: 'Minor' },
            ]}
          />
        </div>
      </fieldset>
      <SelectField
        label="Sort by"
        value={sort}
        onChange={(value) => {
          setSort(SEARCH_SORTS.find((name) => name === value) ?? 'relevance')
        }}
        options={[
          { value: 'relevance', label: 'Best match' },
          { value: 'new', label: 'Newest' },
          { value: 'popular', label: 'Most played' },
        ]}
      />
      <Button type="submit">Search</Button>
    </form>
  )
}

function Results({ params }: { params: SearchParams }) {
  const results = useInfiniteQuery({
    queryKey: ['search', params],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await searchApi({
          query: {
            ...params,
            limit: PAGE_SIZE,
            ...(pageParam ? { cursor: pageParam } : {}),
          },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.tracks.next_cursor ?? null,
  })

  if (results.isPending) {
    return (
      <p className="mt-6" role="status">
        Searching…
      </p>
    )
  }
  if (results.isError) {
    return (
      <p className="mt-6 text-danger" role="alert">
        {problemMessage(results.error)}
      </p>
    )
  }
  const tracks = results.data.pages.flatMap((page) => page.tracks.items)
  const users = results.data.pages[0]?.users ?? []
  return (
    <section aria-label="Results" className="mt-6">
      {users.length > 0 && (
        <>
          <h2 className="text-xl font-semibold">People</h2>
          <ul aria-label="People" className="mt-2 flex flex-wrap gap-3">
            {users.map((user) => (
              <li key={user.id}>
                <Link
                  to="/users/$userId"
                  params={{ userId: user.id }}
                  className="text-primary underline underline-offset-4"
                >
                  {user.display_name}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
      <h2 className="mt-4 text-xl font-semibold">Tracks</h2>
      {tracks.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="search" text="No tracks match. Try other words or fewer filters." />
        </div>
      ) : (
        <>
          <p className="sr-only" role="status">
            {tracks.length} tracks shown.
          </p>
          <div className="mt-2">
            <TrackList tracks={tracks} label="Search results" source="search" />
          </div>
        </>
      )}
      {results.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={results.isFetchingNextPage}
          onClick={() => {
            void results.fetchNextPage()
          }}
        >
          Show more
        </Button>
      )}
    </section>
  )
}
