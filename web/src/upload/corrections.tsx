import { useTranslation } from 'react-i18next'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useEffect, useId, useState, type SubmitEvent } from 'react'
import { listGenres, putTrackOverrides, type OverridesRequest, type Track } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Input } from '../components/ui/input'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { problemMessage } from '../lib/problem'
import { formatBpm } from './bpm'

/** The buttons to double or halve the BPM, for a track whose analysis may be off by an octave. */
export function BpmButtons({
  track,
  onChanged,
}: {
  track: Track
  onChanged: (track: Track) => void
}) {
  const { t } = useTranslation()
  const correct = useCorrections(track.id, onChanged)
  const disabled = correct.isPending || track.effective.bpm == null
  return (
    <span className="ml-2 inline-flex gap-2">
      <Button
        type="button"
        variant="outline"
        className="px-3 py-1"
        disabled={disabled}
        onClick={() => {
          correct.mutate({ bpm_action: 'half' })
        }}
      >
        {t('corrections.halfBpm')}
      </Button>
      <Button
        type="button"
        variant="outline"
        className="px-3 py-1"
        disabled={disabled}
        onClick={() => {
          correct.mutate({ bpm_action: 'double' })
        }}
      >
        {t('corrections.doubleBpm')}
      </Button>
      {correct.isError && <FormError message={problemMessage(correct.error)} />}
    </span>
  )
}

type StyleChoice = 'analysis' | 'none' | 'own'

/** What the form shows for a track as it is saved now. */
function startingPoint(track: Track) {
  const overrides = track.overrides
  const styleChoice: StyleChoice = overrides?.no_style
    ? 'none'
    : overrides?.style
      ? 'own'
      : 'analysis'
  return {
    genre: track.effective.genre ?? '',
    styleChoice,
    ownStyle: styleChoice === 'own' ? (overrides?.style ?? '') : '',
    bpm: track.effective.bpm != null ? formatBpm(track.effective.bpm) : '',
  }
}

/** Genre, style and BPM corrections; an empty field clears its correction. */
export function CorrectionForm({
  track,
  onChanged,
  onDirtyChange,
}: {
  track: Track
  onChanged: (track: Track) => void
  /** Told whether the form holds edits that are not saved yet. */
  onDirtyChange?: (dirty: boolean) => void
}) {
  const { t } = useTranslation()
  const ids = { genre: useId(), style: useId(), bpm: useId() }
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
    staleTime: 5 * 60_000,
  })
  const [saved, setSaved] = useState(() => startingPoint(track))
  const [genre, setGenre] = useState(saved.genre)
  const [styleChoice, setStyleChoice] = useState<StyleChoice>(saved.styleChoice)
  const [ownStyle, setOwnStyle] = useState(saved.ownStyle)
  const [bpm, setBpm] = useState(saved.bpm)
  const correct = useCorrections(track.id, (updated) => {
    const next = startingPoint(updated)
    setSaved(next)
    setGenre(next.genre)
    setStyleChoice(next.styleChoice)
    setOwnStyle(next.ownStyle)
    setBpm(next.bpm)
    onChanged(updated)
  })

  const dirty =
    genre !== saved.genre ||
    styleChoice !== saved.styleChoice ||
    (styleChoice === 'own' && ownStyle.trim() !== saved.ownStyle) ||
    bpm.trim() !== saved.bpm
  useEffect(() => {
    onDirtyChange?.(dirty)
  }, [dirty, onDirtyChange])

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    const body: OverridesRequest = {}
    // Only what differs from what is shown now is a correction; clearing a corrected field
    // sends null, which brings the analysis back.
    const analysis = track.analysis
    const wantedBpm = bpm.trim() === '' ? null : Number(bpm)
    if (genre !== (track.effective.genre ?? '')) body.genre = genre || null
    const overrides = track.overrides
    if (styleChoice === 'analysis') {
      if (overrides?.style != null || overrides?.no_style) body.style = null
    } else if (styleChoice === 'none') {
      if (!overrides?.no_style) body.no_style = true
    } else if (ownStyle.trim() && (overrides?.no_style || ownStyle.trim() !== overrides?.style)) {
      body.style = ownStyle.trim()
    }
    if (wantedBpm !== (track.effective.bpm ?? null)) body.bpm = wantedBpm
    if (analysis && wantedBpm === analysis.bpm && track.overrides?.bpm != null) body.bpm = null
    if (Object.keys(body).length > 0) correct.mutate(body)
  }

  const suggestions = genres.data?.find((entry) => entry.genre === genre)?.styles ?? []
  const found = track.analysis?.top_style ?? t('corrections.noStyleFound')

  // A genre outside the 15 (none today) still shows as the current value.
  const names = genres.data?.map((entry) => entry.genre) ?? []
  const options = genre && !names.includes(genre) ? [genre, ...names] : names

  return (
    <form
      onSubmit={onSubmit}
      aria-label={t('corrections.correctGenreAndBpm')}
      className="mt-4 space-y-3 rounded-2xl border border-border bg-surface p-4"
    >
      <p className="text-sm font-medium">{t('corrections.notRightCorrectIt')}</p>
      <div>
        <Label htmlFor={ids.genre}>{t('common.genre')}</Label>
        <Select
          id={ids.genre}
          value={genre}
          onChange={(event) => {
            setGenre(event.target.value)
          }}
        >
          <option value="">{t('corrections.notSet')}</option>
          {options.map((name) => (
            <option key={name} value={name}>
              {name}
            </option>
          ))}
        </Select>
      </div>
      <div className="space-y-2">
        <Label htmlFor={ids.style}>{t('corrections.style')}</Label>
        <Select
          id={ids.style}
          value={styleChoice}
          onChange={(event) => {
            setStyleChoice(event.target.value as StyleChoice)
          }}
        >
          <option value="analysis">{t('corrections.styleAsFound', { value: found })}</option>
          <option value="none">{t('corrections.noStyle')}</option>
          <option value="own">{t('corrections.ownStyle')}</option>
        </Select>
        {styleChoice === 'own' && (
          <>
            <Input
              aria-label={t('corrections.ownStyle')}
              list={`${ids.style}-list`}
              maxLength={60}
              value={ownStyle}
              onChange={(event) => {
                setOwnStyle(event.target.value)
              }}
            />
            <datalist id={`${ids.style}-list`}>
              {suggestions.map((entry) => (
                <option key={entry.style} value={entry.style} />
              ))}
            </datalist>
          </>
        )}
      </div>
      <div>
        <Label htmlFor={ids.bpm}>{t('corrections.bpm')}</Label>
        <Input
          id={ids.bpm}
          type="number"
          inputMode="decimal"
          min={1}
          max={400}
          step="any"
          value={bpm}
          onChange={(event) => {
            setBpm(event.target.value)
          }}
        />
      </div>
      {correct.isError && <FormError message={problemMessage(correct.error)} />}
      <Button type="submit" disabled={correct.isPending}>
        {correct.isPending ? t('common.saving') : t('corrections.saveCorrections')}
      </Button>
    </form>
  )
}

function useCorrections(trackId: string, onChanged: (track: Track) => void) {
  return useMutation({
    mutationFn: async (body: OverridesRequest) =>
      (await putTrackOverrides({ path: { track_id: trackId }, body, throwOnError: true })).data,
    onSuccess: onChanged,
  })
}
