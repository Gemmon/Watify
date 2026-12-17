import { useTranslation } from 'react-i18next'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { blockUser } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { IconButton } from '../components/ui/icon-button'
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
  const { t } = useTranslation()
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
    <Dialog title={t('blockDialog.block', { value: displayName })} onClose={onClose}>
      <p>{t('blockDialog.youWillNotSeeEachOtherApos')}</p>
      <FormError message={block.isError ? problemMessage(block.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          disabled={block.isPending}
          onClick={() => {
            block.mutate()
          }}
        >
          {t('blockDialog.block2')}
        </Button>
        <Button type="button" variant="outline" onClick={onClose}>
          {t('common.cancel')}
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
}: {
  userId: string
  displayName: string
  onBlocked?: () => void
}) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  return (
    <>
      <IconButton
        icon="block"
        label={t('blockDialog.block3', { value: displayName })}
        aria-haspopup="dialog"
        onClick={() => {
          setOpen(true)
        }}
      />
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
