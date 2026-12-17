import type { PlaylistVisibility } from '../api/generated'

/** Who may open a playlist (D-087), in the words the pages use. */
export const VISIBILITY_OPTIONS: readonly {
  value: PlaylistVisibility
  label: string
  hint: string
}[] = [
  { value: 'public', label: 'Public', hint: 'On your profile; anyone can open it.' },
  {
    value: 'unlisted',
    label: 'Link only',
    hint: 'Not on your profile; anyone with the link can open it.',
  },
  { value: 'private', label: 'Private', hint: 'Only you can open it.' },
]

export function visibilityLabel(visibility: PlaylistVisibility): string {
  return VISIBILITY_OPTIONS.find((option) => option.value === visibility)?.label ?? visibility
}

/** The address to share: the playlist's own page on this site. */
export function playlistLink(playlistId: string, origin = window.location.origin): string {
  return `${origin}/playlists/${playlistId}`
}
