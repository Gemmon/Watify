import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { blockUser } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { problemMessage } from '../lib/problem'

/**
 * Block a user (D-043): content is hidden both ways and follows end. Everything the app
 * has cached may now be stale, so a successful block refreshes all queries.
 */
export function BlockDialog({
  userId,
  displayName,
  onClose,
  onBlocked,
}: {
  userId: string
  displayName: string
  onClose: () => void
  onBlocked?: () => void
}) {
  const queryClient = useQueryClient()
  const block = useMutation({
    mutationFn: async () => blockUser({ path: { user_id: userId }, throwOnError: true }),
    onSuccess: async () => {
      await queryClient.invalidateQueries()
      onBlocked?.()
      onClose()
    },
  })
  return (
    <Dialog title={`Block ${displayName}?`} onClose={onClose}>
      <p>
        You will not see each other&apos;s tracks, playlists and comments, and any follows between
        you end. You can unblock later.
      </p>
      <FormError message={block.isError ? problemMessage(block.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          disabled={block.isPending}
          onClick={() => {
            block.mutate()
          }}
        >
          Block
        </Button>
        <Button type="button" variant="outline" onClick={onClose}>
          Cancel
        </Button>
      </div>
    </Dialog>
  )
}

/** A "Block <name>" button that owns its dialog. */
export function BlockButton({
  userId,
  displayName,
  onBlocked,
  className,
}: {
  userId: string
  displayName: string
  onBlocked?: () => void
  className?: string
}) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button
        type="button"
        variant="link"
        className={className ?? 'h-auto py-0'}
        onClick={() => {
          setOpen(true)
        }}
      >
        Block {displayName}
      </Button>
      {open && (
        <BlockDialog
          userId={userId}
          displayName={displayName}
          onBlocked={onBlocked}
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}
