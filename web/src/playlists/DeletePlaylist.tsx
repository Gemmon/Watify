import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { deletePlaylist, type Playlist } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { IconButton } from '../components/ui/icon-button'
import { problemMessage } from '../lib/problem'

/** The owner's button that deletes the playlist: asks first, then goes to the library. */
export function DeletePlaylistButton({ playlist }: { playlist: Playlist }) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  return (
    <>
      <IconButton
        icon="remove"
        label={t('playlists.deletePlaylist')}
        aria-haspopup="dialog"
        onClick={() => {
          setOpen(true)
        }}
      />
      {open && (
        <DeletePlaylistDialog
          playlist={playlist}
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}

function DeletePlaylistDialog({ playlist, onClose }: { playlist: Playlist; onClose: () => void }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const remove = useMutation({
    mutationFn: async () => {
      await deletePlaylist({ path: { playlist_id: playlist.id }, throwOnError: true })
    },
    onSuccess: async () => {
      // Leave first: the page must not read the playlist again once it is gone.
      await navigate({ to: '/library' })
      queryClient.removeQueries({ queryKey: ['playlist', playlist.id] })
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] }),
        queryClient.invalidateQueries({ queryKey: ['user-playlists', playlist.owner_id] }),
      ])
    },
  })
  return (
    <Dialog title={t('trackManage.deleteTitle', { title: playlist.title })} onClose={onClose}>
      <p>{t('playlists.deleteWarning')}</p>
      <FormError message={remove.isError ? problemMessage(remove.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          variant="danger"
          disabled={remove.isPending}
          onClick={() => {
            remove.mutate()
          }}
        >
          {remove.isPending ? t('trackManage.deleting') : t('trackManage.deleteForGood')}
        </Button>
        <Button type="button" variant="outline" disabled={remove.isPending} onClick={onClose}>
          {t('trackManage.keepIt')}
        </Button>
      </div>
    </Dialog>
  )
}
