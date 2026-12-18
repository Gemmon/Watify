import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import { useId, type ReactNode } from 'react'
import { useProfile } from '../lib/queries'

/**
 * The panel at the top of a track, a playlist or a profile: picture, title, a line and facts over the
 * blurred cover. The veil keeps the text contrast (D-065).
 */
export function Hero({
  title,
  byline,
  cover,
  backdrop,
  facts,
  menu,
  children,
}: {
  title: string
  /** The line under the title. */
  byline: ReactNode
  cover: ReactNode
  /** The picture to blur behind the panel; decorative. */
  backdrop: ReactNode
  facts?: ReactNode
  /** Secondary actions in the top right corner, such as a `Menu`. */
  menu?: ReactNode
  children: ReactNode
}) {
  const titleId = useId()
  return (
    <section
      aria-labelledby={titleId}
      className="relative isolate overflow-hidden rounded-3xl border border-border bg-surface"
    >
      <div
        aria-hidden="true"
        className="absolute inset-0 -z-10 scale-125 opacity-25 blur-3xl saturate-150"
      >
        {backdrop}
      </div>
      <div className="absolute inset-0 -z-10 bg-linear-to-b from-surface/40 to-surface" />
      {menu && <div className="absolute top-3 right-3 z-10 sm:top-4 sm:right-4">{menu}</div>}
      <div className="space-y-6 p-5 sm:p-8">
        <div className="flex flex-col gap-5 sm:flex-row sm:items-end sm:gap-6">
          {cover}
          <div className="min-w-0 flex-1">
            <h1 id={titleId} className="text-3xl leading-tight font-bold break-words sm:text-4xl">
              {title}
            </h1>
            <div className="mt-1 text-sm">{byline}</div>
            {facts && <dl className="mt-4 flex flex-wrap gap-2 text-sm">{facts}</dl>}
          </div>
        </div>
        {children}
      </div>
    </section>
  )
}

export function Fact({
  name,
  testId,
  children,
}: {
  name: string
  testId?: string
  children: ReactNode
}) {
  return (
    <div className="flex gap-1.5 rounded-full border border-border bg-surface px-3 py-1">
      <dt className="text-muted-foreground">{name}</dt>
      <dd className="font-medium" data-testid={testId}>
        {children}
      </dd>
    </div>
  )
}

/** "By <name>", linked to the profile. */
export function Owner({ userId }: { userId: string }) {
  const { t } = useTranslation()
  const profile = useProfile(userId)
  if (!profile.data) return null
  return (
    <p>
      {t('hero.by')}{' '}
      <Link
        to="/users/$userId"
        params={{ userId }}
        className="font-medium underline underline-offset-4"
      >
        {profile.data.display_name}
      </Link>
    </p>
  )
}
