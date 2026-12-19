import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import {
  useId,
  useState,
  type KeyboardEvent,
  type MouseEvent,
  type ReactNode,
  type SyntheticEvent,
} from 'react'
import { useTranslation } from 'react-i18next'
import { search, type SearchUser, type Track } from '../api/generated'
import { trackMeta } from '../lib/tracks'
import { QUICK_SEARCH_MIN_CHARS, useSettled } from '../lib/typing'
import { cn } from '../lib/utils'
import { Avatar } from './Avatar'
import { Cover } from './Cover'
import { Icon } from './icons'
import { Input } from './ui/input'

const QUICK_TRACKS = 5
const QUICK_PEOPLE = 3

type Row =
  | { key: string; kind: 'track'; track: Track }
  | { key: string; kind: 'user'; user: SearchUser }
  | { key: 'all'; kind: 'all' }

/**
 * The quick search above every page (#167). Once typing pauses it lists the best matches, up to
 * five tracks and three people, as an ARIA combobox. Enter with no row highlighted opens the
 * search page, which has the filters.
 */
export function SearchBox() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const listId = useId()
  const [value, setValue] = useState('')
  const [open, setOpen] = useState(false)
  /** The highlighted row's key; a key the current rows lack highlights nothing. */
  const [active, setActive] = useState<string | null>(null)
  const typed = value.trim()
  const phrase = useSettled(typed)
  const ready = phrase.length >= QUICK_SEARCH_MIN_CHARS && typed.length >= QUICK_SEARCH_MIN_CHARS

  // One query per settled phrase: an answer to an older phrase lands in its own cache entry and
  // never replaces the list. The previous list stays while the next one loads.
  const results = useQuery({
    queryKey: ['quickSearch', phrase],
    queryFn: async ({ signal }) =>
      (
        await search({
          query: { q: phrase, sort: 'relevance', limit: QUICK_TRACKS },
          signal,
          throwOnError: true,
        })
      ).data,
    enabled: ready,
    placeholderData: keepPreviousData,
  })

  const trackRows = (ready ? (results.data?.tracks.items ?? []) : [])
    .slice(0, QUICK_TRACKS)
    .map((track) => ({ key: `track-${track.id}`, kind: 'track' as const, track }))
  const peopleRows = (ready ? (results.data?.users ?? []) : [])
    .slice(0, QUICK_PEOPLE)
    .map((user) => ({ key: `user-${user.id}`, kind: 'user' as const, user }))
  const allRow: Row = { key: 'all', kind: 'all' }
  const rows: Row[] = [...trackRows, ...peopleRows, allRow]
  const expanded = open && ready && (results.data !== undefined || results.isError)
  const activeRow = expanded ? rows.find((row) => row.key === active) : undefined
  const optionId = (row: Row) => `${listId}-${row.key}`

  function close() {
    setOpen(false)
    setActive(null)
  }

  function seeAll() {
    close()
    if (!typed) return
    setValue('')
    void navigate({ to: '/search', search: { q: typed } })
  }

  function choose(row: Row) {
    if (row.kind === 'all') {
      seeAll()
      return
    }
    close()
    setValue('')
    if (row.kind === 'track') {
      void navigate({ to: '/tracks/$trackId', params: { trackId: row.track.id } })
    } else {
      void navigate({ to: '/users/$userId', params: { userId: row.user.id } })
    }
  }

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (activeRow) choose(activeRow)
    else seeAll()
  }

  function move(step: 1 | -1) {
    const from = activeRow ? rows.indexOf(activeRow) : step === 1 ? -1 : rows.length
    setActive(rows[(from + step + rows.length) % rows.length]?.key ?? null)
  }

  function onKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      if (expanded) move(event.key === 'ArrowDown' ? 1 : -1)
      else setOpen(true)
    } else if (event.key === 'Escape' && expanded) {
      // A search field empties itself on Escape: with the list open, Escape only closes it.
      event.preventDefault()
      close()
    }
  }

  function option(row: Row, children: ReactNode, className?: string) {
    return (
      <div
        key={row.key}
        id={optionId(row)}
        role="option"
        aria-selected={activeRow === row}
        onClick={() => {
          choose(row)
        }}
        className={cn(
          'flex cursor-pointer items-center gap-3 rounded-lg px-3 py-2 transition-colors hover:bg-muted',
          activeRow === row && 'bg-muted',
          className,
        )}
      >
        {children}
      </div>
    )
  }

  return (
    <form
      role="search"
      aria-label={t('searchBox.quickSearch')}
      onSubmit={submit}
      className="relative"
    >
      <Icon
        name="search"
        className="pointer-events-none absolute top-1/2 left-3.5 size-4 -translate-y-1/2 text-muted-foreground"
      />
      <Input
        type="search"
        role="combobox"
        aria-label={t('searchBox.searchForTracksAndPeople')}
        aria-autocomplete="list"
        aria-expanded={expanded}
        aria-controls={listId}
        aria-activedescendant={activeRow ? optionId(activeRow) : undefined}
        autoComplete="off"
        placeholder={t('searchBox.searchForTracksAndPeople')}
        value={value}
        onChange={(event) => {
          setValue(event.target.value)
          setOpen(true)
          setActive(null)
        }}
        onFocus={() => {
          setOpen(true)
        }}
        onBlur={close}
        onKeyDown={onKeyDown}
        className="rounded-full pl-10 placeholder:text-muted-foreground"
      />
      <div
        id={listId}
        role="listbox"
        aria-label={t('searchBox.bestMatches')}
        aria-busy={results.isFetching}
        hidden={!expanded}
        // The options take no focus: a click on one must not blur the field and close the list.
        onMouseDown={(event: MouseEvent) => {
          event.preventDefault()
        }}
        className="absolute inset-x-0 top-full z-30 mt-2 max-h-[70dvh] overflow-y-auto rounded-2xl border border-border bg-surface p-1 shadow-xl"
      >
        {results.isError ? (
          <p role="alert" className="px-3 py-2 text-danger">
            {t('searchBox.couldNotSearch')}
          </p>
        ) : (
          trackRows.length === 0 &&
          peopleRows.length === 0 && (
            <p role="status" className="px-3 py-2 text-muted-foreground">
              {t('searchBox.noMatches')}
            </p>
          )
        )}
        {trackRows.length > 0 && (
          <Group label={t('common.tracks')} id={`${listId}-tracks`}>
            {trackRows.map((row) => {
              const meta = trackMeta(row.track)
              return option(
                row,
                <>
                  <Cover
                    trackId={row.track.id}
                    url={row.track.media?.cover_256_url}
                    className="size-9 shrink-0 rounded-lg"
                  />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-semibold">{row.track.title}</span>
                    {meta && (
                      <span className="block truncate text-sm text-muted-foreground">{meta}</span>
                    )}
                  </span>
                </>,
              )
            })}
          </Group>
        )}
        {peopleRows.length > 0 && (
          <Group label={t('search.people')} id={`${listId}-people`}>
            {peopleRows.map((row) =>
              option(
                row,
                <>
                  <Avatar name={row.user.display_name} className="size-9" />
                  <span className="min-w-0 flex-1 truncate font-semibold">
                    {row.user.display_name}
                  </span>
                </>,
              ),
            )}
          </Group>
        )}
        <div role="none" className="mt-1 border-t border-border pt-1">
          {option(
            allRow,
            <>
              <Icon name="search" className="size-4 shrink-0" />
              <span className="min-w-0 flex-1 truncate">{t('searchBox.seeAllResults')}</span>
            </>,
            'text-primary',
          )}
        </div>
      </div>
    </form>
  )
}

function Group({ label, id, children }: { label: string; id: string; children: ReactNode }) {
  return (
    <div role="group" aria-labelledby={id} className="py-1">
      <div
        id={id}
        role="presentation"
        className="px-3 py-1 text-xs font-semibold tracking-wide text-muted-foreground uppercase"
      >
        {label}
      </div>
      {children}
    </div>
  )
}
