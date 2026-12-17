import * as Sentry from '@sentry/react'

/** Error reporting is off unless VITE_SENTRY_DSN is set at build time (no provider SDK needed to run). */
export function initSentry() {
  const dsn = import.meta.env.VITE_SENTRY_DSN as string | undefined
  if (!dsn) return
  Sentry.init({
    dsn,
    environment: import.meta.env.MODE,
    beforeBreadcrumb(breadcrumb) {
      // The directory's fetch URL can contain an exact email search.
      const url: unknown = breadcrumb.data?.url
      if (typeof url === 'string' && /\/api\/admin\/users(?:[/?]|$)/.test(url)) return null
      return breadcrumb
    },
  })
}

export { Sentry }
