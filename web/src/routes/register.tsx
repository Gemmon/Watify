import { currentLanguage } from '../i18n'
import { useTranslation } from 'react-i18next'
import { useMutation, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, redirect, useNavigate } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { currentTerms, register } from '../api/generated'
import { GoogleButton } from '../auth/GoogleButton'
import { Field, FormError, PasswordRules } from '../components/form'
import { Button } from '../components/ui/button'
import { MAX_PASSWORD_LENGTH, passwordIsValid } from '../lib/password'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/register')({
  beforeLoad: () => {
    if (isSignedIn()) redirect({ to: '/', throw: true })
  },
  component: Register,
})

function Register() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [password, setPassword] = useState('')
  const [accepted, setAccepted] = useState(false)

  const terms = useQuery({
    queryKey: ['terms'],
    queryFn: async () => (await currentTerms({ throwOnError: true })).data,
  })

  const signUp = useMutation({
    mutationFn: async (termsVersion: string) =>
      register({
        body: {
          email,
          password,
          display_name: displayName,
          terms_version: termsVersion,
          locale: currentLanguage(),
        },
        throwOnError: true,
      }),
    onSuccess: () => navigate({ to: '/check-email', search: { email } }),
  })

  const canSubmit = passwordIsValid(password) && accepted && terms.data !== undefined

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault()
    if (terms.data && canSubmit) signUp.mutate(terms.data.version)
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">{t('register.createAnAccount')}</h1>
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
          label={t('register.displayName')}
          type="text"
          autoComplete="nickname"
          required
          maxLength={50}
          value={displayName}
          onChange={(e) => {
            setDisplayName(e.target.value)
          }}
        />
        <Field
          label={t('register.password')}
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
        <div>
          <label className="flex items-start gap-2 text-sm">
            <input
              type="checkbox"
              className="mt-1"
              checked={accepted}
              disabled={terms.data === undefined}
              onChange={(e) => {
                setAccepted(e.target.checked)
              }}
            />
            <span>
              {t('register.iAcceptTheTermsOfUse')}
              {terms.data ? t('register.termsVersion', { value: terms.data.version }) : ''}
            </span>
          </label>
          {terms.isError ? (
            <p role="alert" className="mt-1 text-sm text-danger">
              {t('register.theTermsCouldNotBeLoadedSo')}
            </p>
          ) : null}
        </div>
        <FormError message={signUp.isError ? problemMessage(signUp.error) : null} />
        <Button type="submit" className="w-full" disabled={!canSubmit || signUp.isPending}>
          {signUp.isPending ? t('register.creatingAccount') : t('common.createAccount')}
        </Button>
      </form>
      <GoogleButton />
      <p className="mt-6 text-sm">
        {t('register.alreadyHaveAnAccount')}{' '}
        <Link to="/login" className="text-primary underline">
          {t('common.logIn')}
        </Link>
      </p>
    </div>
  )
}
