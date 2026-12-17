import { useTranslation } from 'react-i18next'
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
  const { t } = useTranslation()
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
      <h1 className="text-3xl font-bold">{t('verifyEmail.confirmYourEmail')}</h1>
      <div className="mt-4" role="status">
        {!token ? (
          <p>{t('verifyEmail.thisLinkIsIncompleteOpenTheLink')}</p>
        ) : verify.isSuccess ? (
          <p>
            {t('verifyEmail.yourEmailIsConfirmed')}{' '}
            <Link to="/login" className="text-primary underline">
              {t('common.logIn')}
            </Link>
          </p>
        ) : verify.isError ? (
          <p role="alert" className="text-danger">
            {problemMessage(verify.error)} {t('verifyEmail.theLinkMayHaveExpiredOrBeen')}
          </p>
        ) : (
          <p>{t('verifyEmail.confirmingYourEmail')}</p>
        )}
      </div>
    </div>
  )
}
