import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link, redirect, useNavigate } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { login } from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { accountRestriction, problemMessage } from '../lib/problem'
import { isSignedIn, setSession } from '../lib/session'

export const Route = createFileRoute('/login')({
  beforeLoad: () => {
    if (isSignedIn()) redirect({ to: '/', throw: true })
  },
  component: Login,
})

function Login() {
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')

  const signIn = useMutation({
    mutationFn: async () => (await login({ body: { email, password }, throwOnError: true })).data,
    onSuccess: async (tokens) => {
      setSession(tokens.access_token, tokens.expires_in)
      await navigate({ to: '/' })
    },
  })

  const restriction = accountRestriction(signIn.error)

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    signIn.mutate()
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">Log in</h1>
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
        <Field
          label="Password"
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(e) => {
            setPassword(e.target.value)
          }}
        />
        {restriction ? (
          <div
            role="alert"
            className="space-y-2 rounded-xl border border-danger px-3 py-2 text-sm text-danger"
          >
            <p>
              {restriction.until ? (
                <>
                  Your account is suspended until{' '}
                  <time dateTime={restriction.until}>
                    {new Date(restriction.until).toLocaleString()}
                  </time>
                  .
                </>
              ) : (
                'Your account is banned.'
              )}
            </p>
            {restriction.reason && (
              <p className="whitespace-pre-wrap wrap-anywhere">Reason: {restriction.reason}</p>
            )}
            <p>
              Contact Watify using the address in the{' '}
              <Link to="/legal/$doc" params={{ doc: 'terms' }} className="underline">
                Terms of Use
              </Link>
              .
            </p>
          </div>
        ) : (
          <FormError message={signIn.isError ? problemMessage(signIn.error) : null} />
        )}
        <Button type="submit" className="w-full" disabled={signIn.isPending}>
          {signIn.isPending ? 'Logging in…' : 'Log in'}
        </Button>
      </form>
      <p className="mt-6 space-y-1 text-sm">
        <Link to="/forgot-password" className="text-primary underline">
          Forgot your password?
        </Link>
        <br />
        No account yet?{' '}
        <Link to="/register" className="text-primary underline">
          Create one
        </Link>
      </p>
    </div>
  )
}
