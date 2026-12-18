import { useTranslation } from 'react-i18next'
import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState, type SubmitEvent } from 'react'
import { forgotPassword } from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/forgot-password')({ component: ForgotPassword })

function ForgotPassword() {
  const { t } = useTranslation()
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
      <h1 className="text-3xl font-bold">{t('common.forgotYourPassword')}</h1>
      {send.isSuccess ? (
        <p className="mt-4" role="status">
          {t('forgotPassword.ifAnAccountUses')} {email}
          {t('forgotPassword.anEmailWithALinkToChoose')}
        </p>
      ) : (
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
          <FormError message={send.isError ? problemMessage(send.error) : null} />
          <Button type="submit" className="w-full" disabled={send.isPending}>
            {send.isPending ? t('common.sending') : t('forgotPassword.sendResetLink')}
          </Button>
        </form>
      )}
      <p className="mt-6 text-sm">
        <Link to="/login" className="text-primary underline">
          {t('forgotPassword.backToLogIn')}
        </Link>
      </p>
    </div>
  )
}
