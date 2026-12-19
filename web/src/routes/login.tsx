import { dateTimeOptions, formatDate } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link, redirect, useNavigate } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { login } from '../api/generated'
import { GoogleButton } from '../auth/GoogleButton'
import { googleErrorKey } from '../lib/google'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { accountRestriction, problemMessage } from '../lib/problem'
import { isSignedIn, setSession } from '../lib/session'

export const Route = createFileRoute('/login')({
  beforeLoad: () => {
    if (isSignedIn()) redirect({ to: '/', throw: true })
  },
  validateSearch: (search: Record<string, unknown>): { google_error?: string } =>
    typeof search.google_error === 'string' ? { google_error: search.google_error } : {},
  component: Login,
})

function Login() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { google_error: googleError } = Route.useSearch()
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
      <h1 className="text-3xl font-bold">{t('common.logIn')}</h1>
      <form
        onSubmit={onSubmit}
        className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-5"
      >
        <Field
          label={t('common.email')}
          type="email"
          autoComplete="email"
          required
          value={email}
          onChange={(e) => {
            setEmail(e.target.value)
          }}
        />
        <Field
          label={t('login.password')}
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
                  {t('login.yourAccountIsSuspendedUntil')}{' '}
                  <time dateTime={restriction.until}>
                    {formatDate(restriction.until, dateTimeOptions)}
                  </time>
                  .
                </>
              ) : (
                t('login.yourAccountIsBanned')
              )}
            </p>
            {restriction.reason && (
              <p className="whitespace-pre-wrap wrap-anywhere">
                {t('login.reason')} {restriction.reason}
              </p>
            )}
            <p>
              {t('login.contactWatifyUsingTheAddressInThe')}{' '}
              <Link to="/legal/$doc" params={{ doc: 'terms' }} className="underline">
                {t('login.termsOfUse')}
              </Link>
              .
            </p>
          </div>
        ) : (
          <FormError
            message={
              signIn.isError
                ? problemMessage(signIn.error)
                : googleError
                  ? t(googleErrorKey(googleError))
                  : null
            }
          />
        )}
        <Button type="submit" className="w-full" disabled={signIn.isPending}>
          {signIn.isPending ? t('login.loggingIn') : t('common.logIn')}
        </Button>
      </form>
      <GoogleButton />
      <p className="mt-6 space-y-1 text-sm">
        <Link to="/forgot-password" className="text-primary underline">
          {t('common.forgotYourPassword')}
        </Link>
        <br />
        {t('login.noAccountYet')}{' '}
        <Link to="/register" className="text-primary underline">
          {t('login.createOne')}
        </Link>
      </p>
    </div>
  )
}
