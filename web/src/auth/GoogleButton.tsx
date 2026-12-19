import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { googleConfig } from '../api/generated'
import { Button } from '../components/ui/button'
import { googleStartHref } from '../lib/google'

/**
 * "Continue with Google", shown only when the API says Google sign-in is on. It is a link:
 * the browser leaves for Google and comes back through the API's callback.
 */
export function GoogleButton({ next }: { next?: string }) {
  const { t } = useTranslation()
  const config = useQuery({
    queryKey: ['google-config'],
    queryFn: async () => (await googleConfig({ throwOnError: true })).data,
    staleTime: 5 * 60_000,
    retry: false,
  })
  if (!config.data?.enabled) return null
  return (
    <div className="mt-4 space-y-4">
      <p className="flex items-center gap-3 text-sm text-muted-foreground" aria-hidden="true">
        <span className="h-px flex-1 bg-border" />
        {t('google.or')}
        <span className="h-px flex-1 bg-border" />
      </p>
      <Button asChild variant="outline" className="w-full">
        <a href={googleStartHref(next)}>{t('google.continueWithGoogle')}</a>
      </Button>
    </div>
  )
}
