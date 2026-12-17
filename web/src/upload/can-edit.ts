import type { Track } from '../api/generated'
import { useCurrentUserId } from '../lib/current-user'
import { useUpload } from './manager'
import { trackActions } from './my-uploads'

/** Whether the signed-in user may open the editor for this track now. */
export function useCanEditTrack(track: Track) {
  const owner = useCurrentUserId()
  const managed = useUpload((view) =>
    view.activeDrafts.some((draft) => draft.id === track.id && draft.owner === owner),
  )
  return owner === track.owner_id && trackActions(track.status, managed).edit
}
