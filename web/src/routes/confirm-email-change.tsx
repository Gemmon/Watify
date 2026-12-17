import { useTranslation } from 'react-i18next'
import { useMutation } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useEffect, useRef } from 'react'
import { confirmEmailChange } from '../api/generated'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/confirm-email-change')({
  validateSearch: (search: Record<string, unknown>): { token?: string } =>
    typeof search.token === 'string' ? { token: search.token } : {},
  component: ConfirmEmailChange,
})

function ConfirmEmailChange() {
  const { t } = useTranslation()
  const { token } = Route.useSearch()
  const confirm = useMutation({
    mutationFn: async (value: string) =>
      confirmEmailChange({ body: { token: value }, throwOnError: true }),
  })
  // The token works once, so ask exactly once even when React runs the effect twice.
  const asked = useRef(false)
  useEffect(() => {
    if (token && !asked.current) {
      asked.current = true
      confirm.mutate(token)
    }
  }, [token, confirm])

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-3xl font-bold">{t('confirmEmailChange.confirmYourNewEmail')}</h1>
      <div className="mt-4" role="status">
        {!token ? (
          <p>{t('confirmEmailChange.thisLinkIsIncompleteOpenTheLink')}</p>
        ) : confirm.isSuccess ? (
          <p>
            {t('confirmEmailChange.yourEmailAddressWasChanged')}{' '}
            <Link to="/settings" className="text-primary underline">
              {t('confirmEmailChange.backToSettings')}
            </Link>
          </p>
        ) : confirm.isError ? (
          <p role="alert" className="text-danger">
            {problemMessage(confirm.error)} {t('confirmEmailChange.theLinkMayHaveExpiredOrBeen')}
          </p>
        ) : (
          <p>{t('confirmEmailChange.confirmingYourNewEmail')}</p>
        )}
      </div>
    </div>
  )
}
