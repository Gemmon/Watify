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
import { canChangeCover, canDelete } from './track-manage'
import { CoverEditor, DeleteTrack } from './TrackManage'

export function TrackEditButton({ track }: { track: Track }) {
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
          Edit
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
  const queryClient = useQueryClient()
  const id = useId()
  const [original] = useState(track)
  const [title, setTitle] = useState(original.title)
  const [description, setDescription] = useState(original.description ?? '')
  const [tags, setTags] = useState(original.tags)
  const [visibility, setVisibility] = useState(original.visibility)
  const save = useMutation({
    mutationFn: async (body: TrackChanges) =>
      (await updateTrack({ path: { track_id: track.id }, body, throwOnError: true })).data,
    onSuccess: async (updated) => {
      const queryKey = ['track', updated.id]
      await queryClient.cancelQueries({ queryKey, exact: true })
      queryClient.setQueryData(queryKey, updated)
      onClose()
      await queryClient.invalidateQueries({ queryKey: myTracksKey(updated.owner_id) })
    },
  })

  return (
    <Dialog title="Edit track" onClose={onClose}>
      <form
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
          <Field
            label="Title"
            value={title}
            required
            maxLength={200}
            onChange={(event) => {
              setTitle(event.target.value)
            }}
          />
          <div>
            <Label htmlFor={`${id}-description`}>Description</Label>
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
            <legend>Tags</legend>
            {tags.map((tag, index) => (
              <Field
                key={index}
                label={`Tag ${String(index + 1)}`}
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
                Add tag
              </Button>
            )}
          </fieldset>
          <div>
            <Label htmlFor={`${id}-visibility`}>Visibility</Label>
            <Select
              id={`${id}-visibility`}
              value={visibility}
              onChange={(event) => {
                setVisibility(event.target.value as Visibility)
              }}
            >
              <option value="public">Public</option>
              <option value="private">Private</option>
            </Select>
          </div>
        </fieldset>
        {isTermsProblem(save.error) ? (
          <TermsPrompt onAccepted={save.reset} />
        ) : (
          <FormError message={save.isError ? trackEditError(save.error) : null} />
        )}
        <div className="flex gap-2">
          <Button
            type="submit"
            disabled={!title.trim() || save.isPending || problemType(save.error, 'upload-banned')}
          >
            {save.isPending ? 'Saving…' : 'Save changes'}
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
          </Button>
        </div>
      </form>
      {canChangeCover(track.status) && <CoverEditor track={track} />}
      {canDelete(track.status) && <DeleteTrack track={track} onDeleted={onClose} />}
    </Dialog>
  )
}
