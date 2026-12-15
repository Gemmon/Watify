import { Link, type LinkProps } from '@tanstack/react-router'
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
  return (
    // The space below lets the page scroll clear of the light over the player (D-065).
    <footer className="px-4 pt-4 pb-28 sm:px-8">
      <nav
        aria-label="Legal"
        className="mx-auto flex max-w-4xl flex-wrap gap-x-5 gap-y-2 border-t border-border pt-4 text-sm text-muted-foreground"
      >
        <LegalLink to="/legal/$doc" params={{ doc: 'terms' }}>
          Terms
        </LegalLink>
        <LegalLink to="/legal/$doc" params={{ doc: 'privacy' }}>
          Privacy
        </LegalLink>
        <LegalLink to="/legal/$doc" params={{ doc: 'copyright' }}>
          Copyright
        </LegalLink>
        <LegalLink to="/account-deletion">Delete your account</LegalLink>
      </nav>
    </footer>
  )
}
