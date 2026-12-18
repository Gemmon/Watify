import { useTranslation } from 'react-i18next'
import { useMutation } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { deleteMe } from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { problemMessage } from '../lib/problem'
import { endSession, useSignedIn } from '../lib/session'

function DeleteDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [password, setPassword] = useState('')
  const remove = useMutation({
    mutationFn: async () => deleteMe({ body: { password }, throwOnError: true }),
    onSuccess: async () => {
      // The account is closed at once (D-059): its tokens are revoked, so drop the session.
      await endSession()
      await navigate({ to: '/account-deletion', search: { deleted: true } })
    },
  })
  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    remove.mutate()
  }
  return (
    <Dialog title={t('deleteAccount.confirmTitle')} onClose={onClose}>
      <form onSubmit={onSubmit} className="space-y-3">
        <p>{t('deleteAccount.confirmDescription')}</p>
        <Field
          label={t('deleteAccount.yourPassword')}
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(event) => {
            setPassword(event.target.value)
          }}
        />
        <FormError message={remove.isError ? problemMessage(remove.error) : null} />
        <div className="flex gap-2">
          <Button type="submit" disabled={remove.isPending || !password}>
            {remove.isPending ? t('deleteAccount.deleting') : t('deleteAccount.deleteMyAccount')}
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            {t('common.cancel')}
          </Button>
        </div>
      </form>
    </Dialog>
  )
}

/**
 * The deletion button with its password confirmation (D-059), shared by the settings page
 * and the public deletion page. Signed out, it sends the visitor to log in first.
 */
export function DeleteAccount({ hasPassword = true }: { hasPassword?: boolean }) {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  const [open, setOpen] = useState(false)
  if (!signedIn) {
    return (
      <p>
        <Link to="/login" className="text-primary underline">
          {t('common.logIn')}
        </Link>{' '}
        {t('deleteAccount.toDeleteYourAccountThenComeBack')}
      </p>
    )
  }
  if (!hasPassword) {
    return (
      <p>
        {t('deleteAccount.yourAccountHasNoPasswordYetUse')}{' '}
        <Link to="/forgot-password" className="text-primary underline">
          {t('deleteAccount.forgotYourPassword')}
        </Link>{' '}
        {t('deleteAccount.toSetOneThenDeleteYourAccount')}
      </p>
    )
  }
  return (
    <>
      <Button
        type="button"
        onClick={() => {
          setOpen(true)
        }}
      >
        {t('deleteAccount.deleteAccount')}
      </Button>
      {open && (
        <DeleteDialog
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}
