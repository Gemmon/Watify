import { createFileRoute, Link } from '@tanstack/react-router'

export const Route = createFileRoute('/check-email')({
  validateSearch: (search: Record<string, unknown>): { email?: string } =>
    typeof search.email === 'string' ? { email: search.email } : {},
  component: CheckEmail,
})

function CheckEmail() {
  const { email } = Route.useSearch()
  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Check your email</h1>
      <p className="mt-4" role="status">
        If {email ? <strong>{email}</strong> : 'the address'} can be used, an email with a link to
        confirm it is on its way. Open the link to finish creating your account.
      </p>
      <p className="mt-4 text-sm">
        Nothing arrived? Look in your spam folder, or{' '}
        <Link to="/register" className="text-primary underline">
          sign up again
        </Link>
        .
      </p>
    </div>
  )
}
