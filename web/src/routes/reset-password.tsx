import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { resetPassword } from '../api/generated'
import { Field, FormError, PasswordRules } from '../components/form'
import { Button } from '../components/ui/button'
import { MAX_PASSWORD_LENGTH, passwordIsValid } from '../lib/password'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/reset-password')({
  validateSearch: (search: Record<string, unknown>): { token?: string } =>
    typeof search.token === 'string' ? { token: search.token } : {},
  component: ResetPassword,
})

function ResetPassword() {
  const { token } = Route.useSearch()
  const [password, setPassword] = useState('')
  const reset = useMutation({
    mutationFn: async (value: string) =>
      resetPassword({ body: { token: value, password }, throwOnError: true }),
  })

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    if (token && passwordIsValid(password)) reset.mutate(token)
  }

  if (!token) {
    return (
      <div className="mx-auto max-w-sm">
        <h1 className="text-3xl font-bold">Choose a new password</h1>
        <p className="mt-4" role="alert">
          This link is incomplete.{' '}
          <Link to="/forgot-password" className="text-primary underline">
            Ask for a new reset link
          </Link>
        </p>
      </div>
    )
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Choose a new password</h1>
      {reset.isSuccess ? (
        <p className="mt-4" role="status">
          Your password is changed and every device is signed out.{' '}
          <Link to="/login" className="text-primary underline">
            Log in
          </Link>
        </p>
      ) : (
        <form
          onSubmit={onSubmit}
          className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <Field
            label="New password"
            type="password"
            autoComplete="new-password"
            required
            maxLength={MAX_PASSWORD_LENGTH}
            value={password}
            onChange={(e) => {
              setPassword(e.target.value)
            }}
            hint={<PasswordRules password={password} />}
          />
          <FormError message={reset.isError ? problemMessage(reset.error) : null} />
          <Button
            type="submit"
            className="w-full"
            disabled={!passwordIsValid(password) || reset.isPending}
          >
            {reset.isPending ? 'Saving…' : 'Set new password'}
          </Button>
        </form>
      )}
    </div>
  )
}
