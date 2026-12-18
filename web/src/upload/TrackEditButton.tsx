import { useTranslation } from 'react-i18next'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { updateTrack, type Track, type TrackChanges, type Visibility } from '../api/generated'
import { Field, FormError } from '../components/form'
import { TermsPrompt } from '../components/TermsPrompt'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { Textarea } from '../components/ui/textarea'
import { isTermsProblem } from '../lib/terms'
import { useCanEditTrack } from './can-edit'
import { problemType } from './manager'
import { myTracksKey, trackEditError } from './my-uploads'
import { canChangeCover, CoverError, sendCoverChange, type CoverChange } from './track-manage'
import { CorrectionForm } from './corrections'
import { CoverEditor } from './TrackManage'

export function TrackEditButton({ track }: { track: Track }) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  const canEdit = useCanEditTrack(track)
  if (!canEdit && !open) return null

  return (
    <>
      {canEdit && (
        <Button
          variant="outline"
          className="px-3 py-1.5"
          aria-haspopup="dialog"
          onClick={() => {
            setOpen(true)
          }}
        >
          {t('common.edit')}
        </Button>
      )}
      {open && (
        <TrackEditDialog
          track={track}
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}

export function TrackEditDialog({ track, onClose }: { track: Track; onClose: () => void }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const id = useId()
  const [original] = useState(track)
  const [title, setTitle] = useState(original.title)
  const [description, setDescription] = useState(original.description ?? '')
  const [tags, setTags] = useState(original.tags)
  const [visibility, setVisibility] = useState(original.visibility)
  const [cover, setCover] = useState<CoverChange | null>(null)
  const pickCover = (next: CoverChange | null) => {
    if (cover?.kind === 'replace') URL.revokeObjectURL(cover.preview)
    setCover(next)
  }
  const cancel = () => {
    pickCover(null)
    onClose()
  }
  // Details first, then the cover: a refused cover leaves saved details, and the dialog says why.
  const save = useMutation({
    mutationFn: async (body: TrackChanges) => {
      const changed =
        Object.keys(body).length > 0 || !cover
          ? (await updateTrack({ path: { track_id: track.id }, body, throwOnError: true })).data
          : null
      if (!cover) return changed
      return (await sendCoverChange(track.id, cover)) ?? changed
    },
    onSuccess: async (updated) => {
      const queryKey = ['track', track.id]
      await queryClient.cancelQueries({ queryKey, exact: true })
      if (updated) queryClient.setQueryData(queryKey, updated)
      pickCover(null)
      onClose()
      await queryClient.invalidateQueries({ queryKey, exact: true })
      await queryClient.invalidateQueries({ queryKey: myTracksKey(track.owner_id) })
    },
  })

  return (
    <Dialog title={t('trackEditButton.editTrack')} onClose={cancel}>
      <form
        id={`${id}-details`}
        className="space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          if (!title.trim() || save.isPending) return
          const nextTitle = title.trim()
          const nextDescription = description.trim() || null
          const nextTags = tags.map((tag) => tag.trim()).filter(Boolean)
          const body: TrackChanges = {}
          if (nextTitle !== original.title) body.title = nextTitle
          if (nextDescription !== original.description) body.description = nextDescription
          if (
            original.tags.length !== nextTags.length ||
            original.tags.some((tag, index) => tag !== nextTags[index])
          ) {
            body.tags = nextTags
          }
          if (visibility !== original.visibility) body.visibility = visibility
          save.mutate(body)
        }}
      >
        <fieldset disabled={save.isPending} className="space-y-3">
          {canChangeCover(track.status) && (
            <CoverEditor
              track={track}
              change={cover}
              onChange={pickCover}
              disabled={save.isPending}
            />
          )}
          <Field
            label={t('common.title')}
            value={title}
            required
            maxLength={200}
            onChange={(event) => {
              setTitle(event.target.value)
            }}
          />
          <div>
            <Label htmlFor={`${id}-description`}>{t('trackEditButton.description')}</Label>
            <Textarea
              id={`${id}-description`}
              value={description}
              rows={3}
              maxLength={5000}
              onChange={(event) => {
                setDescription(event.target.value)
              }}
            />
          </div>
          <fieldset className="space-y-2">
            <legend>{t('trackEditButton.tags')}</legend>
            {tags.map((tag, index) => (
              <Field
                key={index}
                label={t('trackEditButton.tag', { value: String(index + 1) })}
                value={tag}
                maxLength={40}
                onChange={(event) => {
                  setTags(tags.map((value, at) => (at === index ? event.target.value : value)))
                }}
              />
            ))}
            {tags.length < 10 && (
              <Button
                type="button"
                variant="outline"
                onClick={() => {
                  setTags([...tags, ''])
                }}
              >
                {t('trackEditButton.addTag')}
              </Button>
            )}
          </fieldset>
          <div>
            <Label htmlFor={`${id}-visibility`}>{t('common.visibility')}</Label>
            <Select
              id={`${id}-visibility`}
              value={visibility}
              onChange={(event) => {
                setVisibility(event.target.value as Visibility)
              }}
            >
              <option value="public">{t('common.public')}</option>
              <option value="private">{t('common.private')}</option>
            </Select>
          </div>
        </fieldset>
        {isTermsProblem(save.error) ? (
          <TermsPrompt onAccepted={save.reset} />
        ) : (
          <FormError
            message={
              save.error instanceof CoverError
                ? save.error.message
                : save.isError
                  ? trackEditError(save.error)
                  : null
            }
          />
        )}
      </form>
      {/* Its own form (forms cannot nest), saved on its own: the genre, style and BPM the
          analysis found, corrected by the owner (D-055). */}
      {canChangeCover(track.status) && (
        <CorrectionForm
          track={track}
          onChanged={(updated) => {
            queryClient.setQueryData(['track', track.id], updated)
            void queryClient.invalidateQueries({ queryKey: myTracksKey(track.owner_id) })
          }}
        />
      )}
      {/* Last, below the corrections too, so the way out is at the end of the dialog. The
          buttons belong to the details form through the `form` attribute. */}
      <div className="flex gap-2 pt-1">
        <Button
          type="submit"
          form={`${id}-details`}
          disabled={!title.trim() || save.isPending || problemType(save.error, 'upload-banned')}
        >
          {save.isPending ? t('common.saving') : t('trackEditButton.saveChanges')}
        </Button>
        <Button type="button" variant="outline" onClick={cancel}>
          {t('common.cancel')}
        </Button>
      </div>
    </Dialog>
  )
}
