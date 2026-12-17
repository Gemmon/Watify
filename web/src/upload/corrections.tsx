import { useTranslation } from 'react-i18next'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useId, useState, type SubmitEvent } from 'react'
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

/** Genre, style and BPM corrections; an empty field clears its correction. */
export function CorrectionForm({
  track,
  onChanged,
}: {
  track: Track
  onChanged: (track: Track) => void
}) {
  const { t } = useTranslation()
  const ids = { genre: useId(), style: useId(), bpm: useId() }
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
    staleTime: 5 * 60_000,
  })
  const [genre, setGenre] = useState(track.effective.genre ?? '')
  const [style, setStyle] = useState(track.effective.style ?? '')
  const [bpm, setBpm] = useState(track.effective.bpm != null ? formatBpm(track.effective.bpm) : '')
  const correct = useCorrections(track.id, (updated) => {
    setGenre(updated.effective.genre ?? '')
    setStyle(updated.effective.style ?? '')
    setBpm(updated.effective.bpm != null ? formatBpm(updated.effective.bpm) : '')
    onChanged(updated)
  })

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    const body: OverridesRequest = {}
    // Only what differs from what is shown now is a correction; clearing a corrected field
    // sends null, which brings the analysis back.
    const analysis = track.analysis
    const wantedBpm = bpm.trim() === '' ? null : Number(bpm)
    if (genre !== (track.effective.genre ?? '')) body.genre = genre || null
    if (style.trim() !== (track.effective.style ?? '')) body.style = style.trim() || null
    if (wantedBpm !== (track.effective.bpm ?? null)) body.bpm = wantedBpm
    if (analysis && wantedBpm === analysis.bpm && track.overrides?.bpm != null) body.bpm = null
    if (Object.keys(body).length > 0) correct.mutate(body)
  }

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
      <div>
        <Label htmlFor={ids.style}>{t('corrections.style')}</Label>
        <Input
          id={ids.style}
          maxLength={60}
          value={style}
          onChange={(event) => {
            setStyle(event.target.value)
          }}
        />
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
