import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { forgotPassword } from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/forgot-password')({ component: ForgotPassword })

function ForgotPassword() {
  const [email, setEmail] = useState('')
  const send = useMutation({
    mutationFn: async () => forgotPassword({ body: { email }, throwOnError: true }),
  })

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    send.mutate()
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Forgot your password?</h1>
      {send.isSuccess ? (
        <p className="mt-4" role="status">
          If an account uses {email}, an email with a link to choose a new password is on its way.
        </p>
      ) : (
        <form
          onSubmit={onSubmit}
          className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <Field
            label="Email"
            type="email"
            autoComplete="email"
            required
            value={email}
            onChange={(e) => {
              setEmail(e.target.value)
            }}
          />
          <FormError message={send.isError ? problemMessage(send.error) : null} />
          <Button type="submit" className="w-full" disabled={send.isPending}>
            {send.isPending ? 'Sending…' : 'Send reset link'}
          </Button>
        </form>
      )}
      <p className="mt-6 text-sm">
        <Link to="/login" className="text-primary underline">
          Back to log in
        </Link>
      </p>
    </div>
  )
}
