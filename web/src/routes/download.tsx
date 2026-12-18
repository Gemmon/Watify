import { createFileRoute } from '@tanstack/react-router'
import { DownloadPage } from '../download/DownloadPage'
import { safeNext } from '../lib/android-download'

/**
 * The Android app's page: the latest release, how to install it and how to check it. `next` is
 * the page a phone was on when it was sent here; only a path on this site is kept.
 */
export const Route = createFileRoute('/download')({
  validateSearch: (search: Record<string, unknown>): { next?: string } => {
    const next = safeNext(search.next)
    return next ? { next } : {}
  },
  component: Download,
})

function Download() {
  const { next } = Route.useSearch()
  return <DownloadPage next={next} />
}
