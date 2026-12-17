import { useTranslation } from 'react-i18next'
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
  const { t } = useTranslation()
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
        <h1 className="text-3xl font-bold">{t('resetPassword.chooseANewPassword')}</h1>
        <p className="mt-4" role="alert">
          {t('resetPassword.thisLinkIsIncomplete')}{' '}
          <Link to="/forgot-password" className="text-primary underline">
            {t('resetPassword.askForANewResetLink')}
          </Link>
        </p>
      </div>
    )
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">{t('resetPassword.chooseANewPassword')}</h1>
      {reset.isSuccess ? (
        <p className="mt-4" role="status">
          {t('resetPassword.yourPasswordIsChangedAndEveryDevice')}{' '}
          <Link to="/login" className="text-primary underline">
            {t('common.logIn')}
          </Link>
        </p>
      ) : (
        <form
          onSubmit={onSubmit}
          className="mt-6 space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <Field
            label={t('resetPassword.newPassword')}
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
            {reset.isPending ? t('common.saving') : t('resetPassword.setNewPassword')}
          </Button>
        </form>
      )}
    </div>
  )
}
