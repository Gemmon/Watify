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
    <Dialog title="Delete your account?" onClose={onClose}>
      <form onSubmit={onSubmit} className="space-y-3">
        <p>
          This deletes your profile, tracks, playlists, comments and likes. It cannot be undone.
          Enter your password to confirm.
        </p>
        <Field
          label="Your password"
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
            {remove.isPending ? 'Deleting…' : 'Delete my account'}
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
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
  const signedIn = useSignedIn()
  const [open, setOpen] = useState(false)
  if (!signedIn) {
    return (
      <p>
        <Link to="/login" className="text-primary underline">
          Log in
        </Link>{' '}
        to delete your account, then come back to this page.
      </p>
    )
  }
  if (!hasPassword) {
    return (
      <p>
        Your account has no password yet. Use{' '}
        <Link to="/forgot-password" className="text-primary underline">
          Forgot your password
        </Link>{' '}
        to set one, then delete your account.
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
        Delete account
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
