import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useId, useState, type SyntheticEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { updatePlaylist, type Playlist, type PlaylistVisibility } from '../api/generated'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { IconButton } from '../components/ui/icon-button'
import { Input } from '../components/ui/input'
import { Label } from '../components/ui/label'
import { problemMessage } from '../lib/problem'
import { isTermsProblem } from '../lib/terms'
import { TermsPrompt } from '../components/TermsPrompt'
import { visibilityOptions } from './visibility'

/** The owner's button that opens the playlist's name and visibility (D-087). */
export function PlaylistSettingsButton({ playlist }: { playlist: Playlist }) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  return (
    <>
      <IconButton
        icon="edit"
        label={t('playlistSettings.editPlaylist')}
        aria-haspopup="dialog"
        onClick={() => {
          setOpen(true)
        }}
      />
      {open && (
        <Dialog
          title={t('playlistSettings.editPlaylist')}
          onClose={() => {
            setOpen(false)
          }}
        >
          <PlaylistSettings
            playlist={playlist}
            onClose={() => {
              setOpen(false)
            }}
          />
        </Dialog>
      )}
    </>
  )
}

function PlaylistSettings({ playlist, onClose }: { playlist: Playlist; onClose: () => void }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const nameId = useId()
  const [title, setTitle] = useState(playlist.title)
  const [visibility, setVisibility] = useState<PlaylistVisibility>(playlist.visibility)
  const save = useMutation({
    mutationFn: async () => {
      const changedTitle = title.trim() !== playlist.title ? title.trim() : undefined
      const changedVisibility = visibility !== playlist.visibility ? visibility : undefined
      if (changedTitle === undefined && changedVisibility === undefined) return
      await updatePlaylist({
        path: { playlist_id: playlist.id },
        body: { title: changedTitle, visibility: changedVisibility },
        throwOnError: true,
      })
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['playlist', playlist.id] }),
        queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] }),
      ])
      onClose()
    },
  })

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (title.trim()) save.mutate()
  }

  return (
    <form onSubmit={submit} className="space-y-4" aria-label={t('playlistSettings.editPlaylist')}>
      <div>
        <Label htmlFor={nameId}>{t('playlistSettings.name')}</Label>
        <Input
          id={nameId}
          value={title}
          maxLength={100}
          required
          onChange={(event) => {
            setTitle(event.target.value)
          }}
        />
      </div>
      <fieldset className="space-y-2">
        <legend className="mb-1 text-sm font-medium">{t('playlistSettings.whoCanOpenIt')}</legend>
        {visibilityOptions().map((option) => (
          <label
            key={option.value}
            className="flex cursor-pointer gap-3 rounded-xl border border-border p-3 has-checked:border-primary has-focus-visible:outline-2 has-focus-visible:outline-primary"
          >
            <input
              type="radio"
              name={`${nameId}-visibility`}
              value={option.value}
              checked={visibility === option.value}
              onChange={() => {
                setVisibility(option.value)
              }}
              className="mt-1 accent-primary"
            />
            <span>
              <span className="block font-medium">{option.label}</span>
              <span className="block text-muted-foreground">{option.hint}</span>
            </span>
          </label>
        ))}
      </fieldset>
      {save.isError &&
        (isTermsProblem(save.error) ? (
          <TermsPrompt
            onAccepted={() => {
              save.reset()
            }}
          />
        ) : (
          <p role="alert" className="text-sm text-danger">
            {problemMessage(save.error)}
          </p>
        ))}
      <div className="flex justify-end gap-2">
        <Button type="button" variant="outline" onClick={onClose}>
          {t('common.cancel')}
        </Button>
        <Button type="submit" disabled={save.isPending || !title.trim()}>
          {t('playlistSettings.save')}
        </Button>
      </div>
    </form>
  )
}
