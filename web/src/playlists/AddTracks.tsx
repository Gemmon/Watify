import {
  keepPreviousData,
  useInfiniteQuery,
  useMutation,
  useQueryClient,
} from '@tanstack/react-query'
import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { addPlaylistTrack, type Playlist, type Track } from '../api/generated'
import { Cover } from '../components/Cover'
import { TempoField } from '../components/filters'
import { TermsPrompt } from '../components/TermsPrompt'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { Input } from '../components/ui/input'
import { Label } from '../components/ui/label'
import { rangeAround, rangeLabel } from '../lib/bpm-range'
import { formatNumber } from '../lib/format'
import { problemMessage } from '../lib/problem'
import { searchQuery } from '../lib/search-query'
import { isTermsProblem } from '../lib/terms'
import { trackMeta } from '../lib/tracks'
import { useSettled } from '../lib/typing'

/** The server's limit (409 above it). */
const MAX_TRACKS = 500

interface Props {
  playlist: Playlist
  /** Ids of the tracks the page shows in the playlist. */
  presentIds: ReadonlySet<string>
  onClose: () => void
}

/** Finds tracks and adds them without leaving the playlist (#165). The page mounts it, not the
 * button that opens it: an empty playlist's button goes away with the first track added. */
export function AddTracksDialog(props: Props) {
  const { t } = useTranslation()
  return (
    <Dialog title={t('addTracks.addTracks')} onClose={props.onClose}>
      <AddTracks {...props} />
    </Dialog>
  )
}

function AddTracks({ playlist, presentIds, onClose }: Props) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const inputId = useId()
  const [text, setText] = useState('')
  const phrase = useSettled(text.trim())
  // Null is any tempo. It stays while tracks are added one after another (#178).
  const [chosenTempo, setChosenTempo] = useState<number | null>(null)
  const tempo = useSettled(chosenTempo)
  const range = tempo === null ? null : rangeAround(tempo)
  // Also what was added here: on a long playlist the page has not loaded its end.
  const [addedIds, setAddedIds] = useState<ReadonlySet<string>>(new Set())
  const results = useInfiniteQuery({
    ...searchQuery({
      ...(phrase ? { q: phrase } : {}),
      ...(range ? { bpm_min: range.min, bpm_max: range.max } : {}),
    }),
    placeholderData: keepPreviousData,
  })
  const add = useMutation({
    mutationFn: async (track: Track) => {
      await addPlaylistTrack({
        path: { playlist_id: playlist.id },
        body: { track_id: track.id },
        throwOnError: true,
      })
    },
    onSuccess: (_data, track) => {
      setAddedIds((ids) => new Set(ids).add(track.id))
      // Not awaited: the next track can be added while the page behind reads the playlist.
      void queryClient.invalidateQueries({ queryKey: ['playlist', playlist.id] })
      void queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] })
    },
  })
  const full = playlist.track_count >= MAX_TRACKS
  const tracks = results.data?.pages.flatMap((page) => page.tracks.items) ?? []

  return (
    <>
      <div>
        <Label htmlFor={inputId}>{t('addTracks.searchForTracks')}</Label>
        <Input
          id={inputId}
          type="search"
          value={text}
          maxLength={100}
          placeholder={t('addTracks.titleTagOrCreator')}
          onChange={(event) => {
            setText(event.target.value)
          }}
        />
      </div>
      <TempoField tempo={chosenTempo} onChange={setChosenTempo} />
      {full && (
        <p className="text-danger">
          {t('addTracks.playlistIsFull', { value: formatNumber(MAX_TRACKS) })}
        </p>
      )}
      {add.isError &&
        (isTermsProblem(add.error) ? (
          <TermsPrompt
            onAccepted={() => {
              add.reset()
            }}
          />
        ) : (
          <p role="alert" className="text-danger">
            {problemMessage(add.error)}
          </p>
        ))}
      <p role="status" className="sr-only">
        {add.isSuccess && t('addTracks.added', { value: add.variables.title })}
      </p>
      <p className="text-muted-foreground">
        {phrase ? t('addTracks.resultsFor', { value: phrase }) : t('addTracks.newestTracks')}
        {tempo !== null && ` · ${rangeLabel(tempo)}`}
      </p>
      {/* A fixed height: the dialog is centred and would jump with every answer. */}
      <div className="h-[45dvh] overflow-y-auto" aria-busy={results.isFetching}>
        {results.isPending ? (
          <p role="status">{t('common.loading')}</p>
        ) : results.isError ? (
          <div className="space-y-3">
            <p role="alert" className="text-danger">
              {problemMessage(results.error)}
            </p>
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                void results.refetch()
              }}
            >
              {t('common.retry')}
            </Button>
          </div>
        ) : tracks.length === 0 ? (
          <p role="status">
            {tempo === null
              ? t('addTracks.nothingFound')
              : t('addTracks.nothingFoundInTempo', { value: rangeLabel(tempo) })}
          </p>
        ) : (
          <ul aria-label={t('addTracks.foundTracks')} className="divide-y divide-border">
            {tracks.map((track) => {
              const adding = add.isPending && add.variables.id === track.id
              const present = presentIds.has(track.id) || addedIds.has(track.id)
              const meta = trackMeta(track)
              return (
                <li key={track.id} className="flex items-center gap-3 py-2 pr-1">
                  <Cover
                    trackId={track.id}
                    url={track.media?.cover_256_url}
                    className="size-10 shrink-0 rounded-lg"
                  />
                  <div className="min-w-0 flex-1">
                    <p className="truncate font-semibold">{track.title}</p>
                    {meta && <p className="truncate text-muted-foreground">{meta}</p>}
                  </div>
                  <Button
                    type="button"
                    variant="outline"
                    className="shrink-0"
                    aria-label={t(present ? 'addTracks.addAgainTitle' : 'addTracks.addTitle', {
                      value: track.title,
                    })}
                    // The button just pressed stays enabled, or it would lose the focus.
                    disabled={full || (add.isPending && !adding)}
                    onClick={() => {
                      if (!add.isPending) add.mutate(track)
                    }}
                  >
                    {adding
                      ? t('addTracks.adding')
                      : present
                        ? t('addTracks.addAgain')
                        : t('trackActions.add')}
                  </Button>
                </li>
              )
            })}
          </ul>
        )}
        {results.hasNextPage && (
          <Button
            type="button"
            variant="outline"
            className="mt-3"
            disabled={results.isFetchingNextPage}
            onClick={() => {
              void results.fetchNextPage()
            }}
          >
            {t('common.showMore')}
          </Button>
        )}
      </div>
      <div className="flex justify-end">
        <Button type="button" onClick={onClose}>
          {t('addTracks.done')}
        </Button>
      </div>
    </>
  )
}
