import type { PlaylistVisibility } from '../api/generated'
import { translate } from '../i18n'

/** Who may open a playlist (D-087), in the words the pages use. */
export function visibilityOptions(): readonly {
  value: PlaylistVisibility
  label: string
  hint: string
}[] {
  return [
    {
      value: 'public',
      label: translate('common.public'),
      hint: translate('playlists.visibilityPublicHint'),
    },
    {
      value: 'unlisted',
      label: translate('playlists.linkOnly'),
      hint: translate('playlists.visibilityUnlistedHint'),
    },
    {
      value: 'private',
      label: translate('common.private'),
      hint: translate('playlists.visibilityPrivateHint'),
    },
  ]
}

export function visibilityLabel(visibility: PlaylistVisibility): string {
  return visibilityOptions().find((option) => option.value === visibility)?.label ?? visibility
}

/** The address to share: the playlist's own page on this site. */
export function playlistLink(playlistId: string, origin = window.location.origin): string {
  return `${origin}/playlists/${playlistId}`
}
