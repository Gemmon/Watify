import { useRouter } from '@tanstack/react-router'
import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import { TermsPrompt } from '../components/TermsPrompt'
import { Dialog } from '../components/ui/dialog'
import { parseGoogleReturn } from '../lib/google'
import { useSignedIn } from '../lib/session'

/**
 * Handles the page the API returns to after Google sign-in (`?google=signed-in` or
 * `new-account`). The refresh cookie is already set and the silent refresh on load made the
 * session, so only two things are left: take the marker out of the address, and ask a
 * brand-new account to accept the terms right away (D-029).
 */
export function GoogleReturn() {
  const { t } = useTranslation()
  const router = useRouter()
  const signedIn = useSignedIn()
  const [outcome] = useState(() =>
    parseGoogleReturn(new URLSearchParams(location.search).get('google')),
  )
  const [dismissed, setDismissed] = useState(false)

  useEffect(() => {
    const params = new URLSearchParams(location.search)
    if (!params.has('google')) return
    params.delete('google')
    const search = params.size > 0 ? `?${params.toString()}` : ''
    router.history.replace(location.pathname + search + location.hash)
  }, [router])

  if (outcome !== 'new-account' || !signedIn || dismissed) return null
  const close = () => {
    setDismissed(true)
  }
  return (
    <Dialog title={t('google.welcomeTitle')} onClose={close}>
      <p>
        {t('google.termsIntro')}{' '}
        <Link
          to="/legal/$doc"
          params={{ doc: 'terms' }}
          className="text-primary underline"
          onClick={close}
        >
          {t('login.termsOfUse')}
        </Link>
        .
      </p>
      <TermsPrompt onAccepted={close} />
    </Dialog>
  )
}
