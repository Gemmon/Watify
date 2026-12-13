import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useEffect, useRef } from 'react'
import { confirmEmailChange } from '../api/generated'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/confirm-email-change')({
  validateSearch: (search: Record<string, unknown>): { token?: string } =>
    typeof search.token === 'string' ? { token: search.token } : {},
  component: ConfirmEmailChange,
})

function ConfirmEmailChange() {
  const { token } = Route.useSearch()
  const confirm = useMutation({
    mutationFn: async (value: string) =>
      confirmEmailChange({ body: { token: value }, throwOnError: true }),
  })
  // The token works once, so ask exactly once even when React runs the effect twice.
  const asked = useRef(false)
  useEffect(() => {
    if (token && !asked.current) {
      asked.current = true
      confirm.mutate(token)
    }
  }, [token, confirm])

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Confirm your new email</h1>
      <div className="mt-4" role="status">
        {!token ? (
          <p>This link is incomplete. Open the link from the email again.</p>
        ) : confirm.isSuccess ? (
          <p>
            Your email address was changed.{' '}
            <Link to="/settings" className="text-primary underline">
              Back to settings
            </Link>
          </p>
        ) : confirm.isError ? (
          <p role="alert" className="text-danger">
            {problemMessage(confirm.error)} The link may have expired or been used already; ask for
            a new one in your settings.
          </p>
        ) : (
          <p>Confirming your new email…</p>
        )}
      </div>
    </div>
  )
}
