import { LanguagePicker } from '../i18n/LanguagePicker'
import { SOURCE_CODE_URL } from '../lib/links'
import { useSignedIn } from '../lib/session'
import { useTranslation } from 'react-i18next'
import { Link, useLocation, type LinkProps } from '@tanstack/react-router'
import type { ReactNode } from 'react'

function LegalLink({ children, ...link }: { children: ReactNode } & LinkProps) {
  return (
    <Link {...link} className="underline-offset-4 hover:text-foreground hover:underline">
      {children}
    </Link>
  )
}

/** The legal links at the end of every page: they must be in reach without an account. */
export function Footer() {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  const onSettings = useLocation({ select: (location) => location.pathname === '/settings' })
  return (
    // The space below lets the page scroll clear of the light over the player (D-065).
    <footer className="px-4 pt-4 pb-28 sm:px-8">
      <nav
        aria-label={t('footer.legal')}
        className="mx-auto flex max-w-4xl flex-wrap gap-x-5 gap-y-2 border-t border-border pt-4 text-sm text-muted-foreground"
      >
        <LegalLink to="/legal/$doc" params={{ doc: 'terms' }}>
          {t('footer.terms')}
        </LegalLink>
        <LegalLink to="/legal/$doc" params={{ doc: 'privacy' }}>
          {t('footer.privacy')}
        </LegalLink>
        <LegalLink to="/legal/$doc" params={{ doc: 'copyright' }}>
          {t('footer.copyright')}
        </LegalLink>
        <LegalLink to="/legal/licenses">{t('footer.licenses')}</LegalLink>
        <a
          href={SOURCE_CODE_URL}
          rel="noopener noreferrer"
          className="underline-offset-4 hover:text-foreground hover:underline"
        >
          {t('footer.sourceCode')}
        </a>
        <LegalLink to="/account-deletion">{t('common.deleteYourAccount')}</LegalLink>
        <LegalLink to="/download">{t('footer.androidApp')}</LegalLink>
      </nav>
      {!signedIn && !onSettings && (
        <div className="mx-auto mt-3 max-w-4xl text-sm text-muted-foreground">
          <LanguagePicker />
        </div>
      )}
    </footer>
  )
}
