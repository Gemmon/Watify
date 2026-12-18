import { useTranslation } from 'react-i18next'
import { useState } from 'react'
import type { Track } from '../api/generated'
import { toQueueTrack } from '../lib/tracks'
import { playQueue, togglePlay } from '../player/controller'
import { useQueueRow } from '../player/queue-row'
import { usePlayer } from '../player/store'
import { IconButton } from './ui/icon-button'

/** Plays a list from its start; while that list is in the player it pauses and resumes. */
export function PlayAllButton({
  tracks,
  source,
  loadAll,
}: {
  tracks: Track[]
  source: string
  /** Gives the whole list when only its first pages are loaded. */
  loadAll?: () => Promise<Track[]>
}) {
  const { t } = useTranslation()
  const [loading, setLoading] = useState(false)
  const current = useQueueRow(tracks, source) >= 0
  const playing = usePlayer((state) => state.playing) && current

  async function start() {
    if (current) {
      togglePlay()
      return
    }
    setLoading(true)
    const all = loadAll ? await loadAll() : tracks
    setLoading(false)
    playQueue(all.map(toQueueTrack), 0, source)
  }

  return (
    <IconButton
      variant="primary"
      icon={playing ? 'pause' : 'play'}
      label={playing ? t('common.pause') : t('playAllButton.playAll')}
      className="size-14"
      iconClassName="size-7"
      disabled={loading || tracks.length === 0}
      onClick={() => {
        void start()
      }}
    />
  )
}
