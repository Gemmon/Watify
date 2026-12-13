import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useEffect, useRef } from 'react'
import { verifyEmail } from '../api/generated'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/verify-email')({
  validateSearch: (search: Record<string, unknown>): { token?: string } =>
    typeof search.token === 'string' ? { token: search.token } : {},
  component: VerifyEmail,
})

function VerifyEmail() {
  const { token } = Route.useSearch()
  const verify = useMutation({
    mutationFn: async (value: string) =>
      verifyEmail({ body: { token: value }, throwOnError: true }),
  })
  // The token works once, so ask exactly once even when React runs the effect twice.
  const asked = useRef(false)
  useEffect(() => {
    if (token && !asked.current) {
      asked.current = true
      verify.mutate(token)
    }
  }, [token, verify])

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Confirm your email</h1>
      <div className="mt-4" role="status">
        {!token ? (
          <p>This link is incomplete. Open the link from the email again.</p>
        ) : verify.isSuccess ? (
          <p>
            Your email is confirmed.{' '}
            <Link to="/login" className="text-primary underline">
              Log in
            </Link>
          </p>
        ) : verify.isError ? (
          <p role="alert" className="text-danger">
            {problemMessage(verify.error)} The link may have expired or been used already; sign up
            again to get a new one.
          </p>
        ) : (
          <p>Confirming your email…</p>
        )}
      </div>
    </div>
  )
}
