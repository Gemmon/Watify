import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { IconButton } from '../components/ui/icon-button'
import { playlistLink } from './visibility'

/**
 * Copies the playlist's address (D-087). Where the clipboard is refused (an old browser, a
 * page without permission) the address is shown, selected, to copy by hand.
 */
export function ShareButton({ playlistId }: { playlistId: string }) {
  const { t } = useTranslation()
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
        label={t('playlists.copyLink')}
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
        {state === 'copied' && t('playlists.linkCopied')}
      </span>
      {state === 'manual' && (
        <input
          readOnly
          aria-label={t('playlists.playlistLink')}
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
