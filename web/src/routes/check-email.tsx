import { useTranslation } from 'react-i18next'
import { createFileRoute, Link } from '@tanstack/react-router'

export const Route = createFileRoute('/check-email')({
  validateSearch: (search: Record<string, unknown>): { email?: string } =>
    typeof search.email === 'string' ? { email: search.email } : {},
  component: CheckEmail,
})

function CheckEmail() {
  const { t } = useTranslation()
  const { email } = Route.useSearch()
  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">{t('checkEmail.checkYourEmail')}</h1>
      <p className="mt-4" role="status">
        {t('checkEmail.if')} {email ? <strong>{email}</strong> : t('checkEmail.theAddress')}{' '}
        {t('checkEmail.canBeUsedAnEmailWithA')}
      </p>
      <p className="mt-4 text-sm">
        {t('checkEmail.nothingArrivedLookInYourSpamFolder')}{' '}
        <Link to="/register" className="text-primary underline">
          {t('checkEmail.signUpAgain')}
        </Link>
        .
      </p>
    </div>
  )
}
