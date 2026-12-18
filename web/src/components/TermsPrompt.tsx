import { useTranslation } from 'react-i18next'
import { useMutation } from '@tanstack/react-query'
import { acceptTerms, currentTerms } from '../api/generated'
import { problemMessage } from '../lib/problem'
import { Button } from './ui/button'

/** Asks for the current terms to be accepted, then calls `onAccepted` so the action can be retried. */
export function TermsPrompt({ onAccepted }: { onAccepted: () => void }) {
  const { t } = useTranslation()
  const accept = useMutation({
    mutationFn: async () => {
      const terms = (await currentTerms({ throwOnError: true })).data
      await acceptTerms({ body: { terms_version: terms.version }, throwOnError: true })
    },
    onSuccess: onAccepted,
  })
  return (
    <div className="space-y-2 text-sm">
      <p className="text-danger">{t('termsPrompt.acceptTheCurrentTermsOfUseBefore')}</p>
      <Button
        type="button"
        variant="outline"
        disabled={accept.isPending}
        onClick={() => {
          accept.mutate()
        }}
      >
        {t('termsPrompt.acceptTheTerms')}
      </Button>
      {accept.isError && (
        <p role="alert" className="text-danger">
          {problemMessage(accept.error)}
        </p>
      )}
    </div>
  )
}
