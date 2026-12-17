import { useEffect, useState } from 'react'
import { IconButton } from '../components/ui/icon-button'
import { playlistLink } from './visibility'

/**
 * Copies the playlist's address (D-087). Where the clipboard is refused (an old browser, a
 * page without permission) the address is shown, selected, to copy by hand.
 */
export function ShareButton({ playlistId }: { playlistId: string }) {
  const [state, setState] = useState<'idle' | 'copied' | 'manual'>('idle')
  const link = playlistLink(playlistId)
  useEffect(() => {
    if (state !== 'copied') return
    const timer = window.setTimeout(() => {
      setState('idle')
    }, 2500)
    return () => {
      window.clearTimeout(timer)
    }
  }, [state])
  return (
    <div className="flex items-center gap-2">
      <IconButton
        icon="link"
        label="Copy link"
        onClick={() => {
          navigator.clipboard.writeText(link).then(
            () => {
              setState('copied')
            },
            () => {
              setState('manual')
            },
          )
        }}
      />
      <span role="status" className="text-sm text-muted-foreground">
        {state === 'copied' && 'Link copied.'}
      </span>
      {state === 'manual' && (
        <input
          readOnly
          aria-label="Playlist link"
          value={link}
          ref={(element) => {
            element?.select()
          }}
          className="w-64 rounded-md border border-border bg-surface px-2 py-1 text-sm"
        />
      )}
    </div>
  )
}
