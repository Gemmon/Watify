import { useTranslation } from 'react-i18next'
import { translate } from '../i18n'
import { useEffect, useId, useRef, useState, type SyntheticEvent } from 'react'
import { rangeAround, rangeLabel, tempoOf } from '../lib/bpm-range'
import { SEARCH_SORTS, type SearchParams } from '../lib/search-params'
import { TYPING_PAUSE_MS } from '../lib/typing'
import { cn } from '../lib/utils'
import { SelectField, TempoField } from './filters'
import { Icon } from './icons'
import { Button } from './ui/button'
import { Input } from './ui/input'
import { Label } from './ui/label'
import { Select } from './ui/select'

const NOTES = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B']

/** What the fields show. The words become the address once typing pauses, the rest on submit. */
interface Draft {
  q: string
  genre: string
  note: string
  scale: string
  /** null is any tempo. */
  tempo: number | null
}

function toDraft(params: SearchParams): Draft {
  const [note = '', scale = ''] = (params.key ?? '').split(' ')
  return {
    q: params.q ?? '',
    genre: params.genre ?? '',
    note: note.toUpperCase(),
    scale: scale.toLowerCase(),
    tempo: tempoOf(params.bpm_min, params.bpm_max),
  }
}

function toParams(draft: Draft, sort: SearchParams['sort']): SearchParams {
  const params: SearchParams = {}
  if (draft.q.trim()) params.q = draft.q.trim()
  if (draft.genre) params.genre = draft.genre
  if (draft.note) params.key = draft.scale ? `${draft.note} ${draft.scale}` : draft.note
  if (draft.tempo !== null) {
    const { min, max } = rangeAround(draft.tempo)
    params.bpm_min = min
    params.bpm_max = max
  }
  if (sort) params.sort = sort
  return params
}

/** The filters at work, each with the address parameters that removing it drops. */
function activeFilters(params: SearchParams) {
  const filters: { label: string; names: (keyof SearchParams)[] }[] = []
  if (params.genre) filters.push({ label: params.genre, names: ['genre'] })
  const tempo = tempoOf(params.bpm_min, params.bpm_max)
  if (tempo !== null) filters.push({ label: rangeLabel(tempo), names: ['bpm_min', 'bpm_max'] })
  if (params.key)
    filters.push({
      label: translate('searchForm.key', {
        value: params.key.replace(
          / (major|minor)$/i,
          (_, scale: string) => ' ' + translate('music.' + scale.toLowerCase()),
        ),
      }),
      names: ['key'],
    })
  return filters
}

function without(params: SearchParams, names: (keyof SearchParams)[]): SearchParams {
  const rest = { ...params }
  for (const name of names) Reflect.deleteProperty(rest, name)
  return rest
}

/** How the form asks for a search: typing replaces the address entry instead of adding one. */
export type OnSearch = (params: SearchParams, options?: { replace?: boolean }) => void

/**
 * The search field, the sort order and the filters, which are folded until asked for (D-066).
 * The words search once typing pauses (#167). Filters in the panel wait for "Show results";
 * removing one and sorting work at once.
 */
export function SearchForm({
  params,
  genres,
  onSearch,
}: {
  params: SearchParams
  genres: string[]
  onSearch: OnSearch
}) {
  const { t } = useTranslation()
  const panelId = useId()
  const sortId = useId()
  const toggleRef = useRef<HTMLButtonElement>(null)
  const [open, setOpen] = useState(false)
  const [draft, setDraft] = useState(() => toDraft(params))
  const [applied, setApplied] = useState(params)
  /** The words typing last put in the address, so their arrival does not undo later typing. */
  const [sent, setSent] = useState<string | null>(null)
  const timer = useRef<number | undefined>(undefined)
  const latest = useRef({ params, onSearch })
  useEffect(() => {
    latest.current = { params, onSearch }
  })
  useEffect(
    () => () => {
      window.clearTimeout(timer.current)
    },
    [],
  )

  // The address changed: the fields it changed follow it, what is being typed elsewhere stays.
  // A remount would do, but it would drop the keyboard focus.
  if (applied !== params) {
    const before = toDraft(applied)
    const after = toDraft(params)
    const typed = after.q === sent
    setApplied(params)
    if (typed) setSent(null)
    setDraft({
      q: before.q === after.q || typed ? draft.q : after.q,
      genre: before.genre === after.genre ? draft.genre : after.genre,
      note: before.note === after.note ? draft.note : after.note,
      scale: before.scale === after.scale ? draft.scale : after.scale,
      tempo: before.tempo === after.tempo ? draft.tempo : after.tempo,
    })
  }

  const filters = activeFilters(params)

  function change(part: Partial<Draft>) {
    setDraft((now) => ({ ...now, ...part }))
  }

  /** One search per pause in typing, with the filters as they are applied, not as drafted. */
  function type(q: string) {
    change({ q })
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => {
      const { params: now, onSearch: search } = latest.current
      const words = q.trim()
      if (words === (now.q ?? '')) return
      setSent(words)
      search(words ? { ...now, q: words } : without(now, ['q']), { replace: true })
    }, TYPING_PAUSE_MS)
  }

  function toggle() {
    // Folding without "Show results" forgets the changes, so no hidden filter is applied later.
    if (open) setDraft({ ...toDraft(params), q: draft.q })
    setOpen(!open)
  }

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    window.clearTimeout(timer.current)
    // "Show results" disappears with the panel: keep the keyboard focus in the form.
    const panel = document.getElementById(panelId)
    if (panel?.contains(document.activeElement)) toggleRef.current?.focus()
    setOpen(false)
    onSearch(toParams(draft, params.sort))
  }

  function remove(names: (keyof SearchParams)[]) {
    toggleRef.current?.focus()
    onSearch(without(params, names))
  }

  return (
    <form
      onSubmit={submit}
      role="search"
      aria-label={t('searchForm.searchAndFilters')}
      className="mt-4 space-y-3"
    >
      <div className="flex gap-2">
        <div className="relative min-w-0 flex-1">
          <Icon
            name="search"
            className="pointer-events-none absolute top-1/2 left-3.5 size-4 -translate-y-1/2 text-muted-foreground"
          />
          <Input
            type="search"
            aria-label={t('searchForm.searchWords')}
            placeholder={t('searchForm.titleArtistOrTag')}
            value={draft.q}
            onChange={(event) => {
              type(event.target.value)
            }}
            className="rounded-full pl-10 placeholder:text-muted-foreground"
          />
        </div>
        <Button type="submit">{t('common.search')}</Button>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2">
        <Button
          ref={toggleRef}
          type="button"
          variant="outline"
          aria-expanded={open}
          aria-controls={panelId}
          onClick={toggle}
          className="gap-1.5"
        >
          {filters.length > 0
            ? t('searchForm.filterCount', { value: String(filters.length) })
            : t('searchForm.filters')}
          <Icon
            name="chevron"
            className={cn('size-4 transition-transform', open && 'rotate-180')}
          />
        </Button>
        <div className="flex items-center gap-2">
          <Label htmlFor={sortId} className="mb-0 shrink-0">
            {t('searchForm.sortBy')}
          </Label>
          <Select
            id={sortId}
            value={params.sort ?? 'relevance'}
            onChange={(event) => {
              const sort = SEARCH_SORTS.find((name) => name === event.target.value)
              const rest = without(params, ['sort'])
              onSearch(sort && sort !== 'relevance' ? { ...rest, sort } : rest)
            }}
            className="w-auto"
          >
            <option value="relevance">{t('searchForm.bestMatch')}</option>
            <option value="new">{t('searchForm.newest')}</option>
            <option value="popular">{t('searchForm.mostPlayed')}</option>
          </Select>
        </div>
      </div>

      <div
        id={panelId}
        role="group"
        aria-label={t('searchForm.filters')}
        hidden={!open}
        className="space-y-3 rounded-2xl border border-border bg-surface p-4"
      >
        <SelectField
          label={t('common.genre')}
          value={draft.genre}
          onChange={(genre) => {
            change({ genre })
          }}
          options={[
            { value: '', label: t('searchForm.anyGenre') },
            ...genres.map((name) => ({ value: name, label: name })),
          ]}
        />
        <TempoField
          tempo={draft.tempo}
          onChange={(tempo) => {
            change({ tempo })
          }}
        />
        <div className="grid grid-cols-2 gap-3">
          <SelectField
            label={t('common.key')}
            value={draft.note}
            onChange={(note) => {
              change({ note })
            }}
            options={[
              { value: '', label: t('searchForm.anyKey') },
              ...NOTES.map((name) => ({ value: name, label: name })),
            ]}
          />
          <SelectField
            label={t('searchForm.scale')}
            value={draft.scale}
            onChange={(scale) => {
              change({ scale })
            }}
            disabled={!draft.note}
            options={[
              { value: '', label: t('searchForm.majorOrMinor') },
              { value: 'major', label: t('searchForm.major') },
              { value: 'minor', label: t('searchForm.minor') },
            ]}
          />
        </div>
        <Button type="submit">{t('searchForm.showResults')}</Button>
      </div>

      {filters.length > 0 && (
        <div className="flex flex-wrap items-center gap-2">
          <ul aria-label={t('searchForm.activeFilters')} className="flex flex-wrap gap-2">
            {filters.map(({ label, names }) => (
              <li key={names[0]}>
                <button
                  type="button"
                  aria-label={t('searchForm.removeFilter', { value: label })}
                  onClick={() => {
                    remove(names)
                  }}
                  className="inline-flex items-center gap-1.5 rounded-full bg-muted px-3 py-1 text-sm transition-colors hover:bg-border"
                >
                  {label}
                  <Icon name="close" className="size-3.5" />
                </button>
              </li>
            ))}
          </ul>
          <Button
            type="button"
            variant="link"
            className="py-1"
            onClick={() => {
              remove(filters.flatMap((filter) => filter.names))
            }}
          >
            {t('searchForm.clearAll')}
          </Button>
        </div>
      )}
    </form>
  )
}
