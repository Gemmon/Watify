import { usePlayer } from './store'

/** Where playback is in this list, or -1 when the player's queue is another one. */
export function useQueueRow(tracks: { id: string }[], source: string): number {
  return usePlayer((state) =>
    state.source === source &&
    state.tracks.length === tracks.length &&
    state.tracks.every((queued, index) => queued.id === tracks[index]?.id)
      ? (state.order[state.position] ?? -1)
      : -1,
  )
}
