/**
 * Who is sent to `/download`, and the choice that ends it (plan: android-website-distribution
 * § 7). Everything here is a pure function of its arguments, so each rule has a unit test; the
 * root route reads the real browser once (`readEnvironment`) and asks `decideRedirect`.
 */

export type Choice = 'browser' | 'app'

/** The localStorage key of the remembered choice, on this device, like the theme. */
export const CHOICE_KEY = 'watify.android-download'

/** What the check reads from the browser. */
export interface ClientEnvironment {
  userAgent: string
  /** `navigator.userAgentData` where the browser has User-Agent Client Hints. */
  userAgentData?: { mobile: boolean; platform: string }
  webdriver?: boolean
}

/**
 * Crawlers, link previews and automation. Googlebot's smartphone agent contains both `Android`
 * and `Mobile`, so this list is checked before anything else.
 */
const BOT = new RegExp(
  [
    // A generic "bot" only as a word or before a slash (`Googlebot/2.1`): `Cubot` is a phone brand.
    String.raw`\bbot\b|bot/|\+https?:`,
    'googlebot|bingbot|applebot|slackbot|twitterbot|linkedinbot|telegrambot|discordbot',
    'yandexbot|duckduckbot|petalbot|ahrefsbot|semrushbot|bytespider|baiduspider',
    'crawl|spider|slurp|mediapartners|facebookexternalhit|facebot|whatsapp|pinterest',
    'skype|embedly|quora|vkshare|w3c_validator|lighthouse|pagespeed|headlesschrome',
    'inspectiontool|apis-google|google-read-aloud',
  ].join('|'),
  'i',
)

export function isBot(environment: ClientEnvironment): boolean {
  return environment.webdriver === true || BOT.test(environment.userAgent)
}

/**
 * An Android phone, not a tablet. With Client Hints, `mobile` is true on a phone and false on a
 * tablet. Without them, Chrome's tablet agent leaves out `Mobile`, so a phone's agent has both
 * `Android` and `Mobile`. Never a bot.
 */
export function isAndroidPhone(environment: ClientEnvironment): boolean {
  if (isBot(environment)) return false
  const hints = environment.userAgentData
  if (hints?.platform) return hints.platform === 'Android' && hints.mobile
  const agent = environment.userAgent
  // Old Windows Phone agents claim Android for compatibility.
  return /Android/.test(agent) && /Mobile/.test(agent) && !/Windows Phone/i.test(agent)
}

/** Pages that open as they are: links from emails and the public pages the policies need (D-029). */
const EXCLUDED = [
  '/download',
  '/verify-email',
  '/reset-password',
  '/confirm-email-change',
  '/check-email',
  '/legal',
  '/account-deletion',
]

export function isExcludedPath(pathname: string): boolean {
  const path = pathname.toLowerCase().replace(/\/+$/, '')
  return EXCLUDED.some((excluded) => path === excluded || path.startsWith(excluded + '/'))
}

/**
 * `next` is accepted only as a path on this site, so `/download` cannot send anyone elsewhere:
 * it starts with a single `/`, has no backslash or control character (browsers drop a tab or a
 * newline and would read `/<tab>/evil.example` as `//evil.example`), and stays on the same
 * origin when parsed.
 */
export function safeNext(value: unknown): string | undefined {
  if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//')) {
    return undefined
  }
  // eslint-disable-next-line no-control-regex
  if (/[\\\u0000-\u001f\u007f]/.test(value)) return undefined
  try {
    const base = 'https://watify.invalid'
    return new URL(value, base).origin === base ? value : undefined
  } catch {
    return undefined
  }
}

export function parseChoice(raw: string | null): Choice | null {
  return raw === 'browser' || raw === 'app' ? raw : null
}

export function readChoice(): Choice | null {
  try {
    return parseChoice(localStorage.getItem(CHOICE_KEY))
  } catch {
    return null
  }
}

export function rememberChoice(choice: Choice): void {
  try {
    localStorage.setItem(CHOICE_KEY, choice)
  } catch {
    // No storage: the page will ask again on the next first load.
  }
}

export function readEnvironment(): ClientEnvironment {
  const { userAgentData } = navigator as Navigator & {
    userAgentData?: { mobile: boolean; platform: string }
  }
  return {
    userAgent: navigator.userAgent,
    userAgentData: userAgentData
      ? { mobile: userAgentData.mobile, platform: userAgentData.platform }
      : undefined,
    webdriver: navigator.webdriver,
  }
}

/** Whether the build switched the redirect on (`VITE_ANDROID_DOWNLOAD_REDIRECT=true`); off by default. */
export function redirectEnabled(): boolean {
  const flag = import.meta.env.VITE_ANDROID_DOWNLOAD_REDIRECT as string | undefined
  return flag === 'true' || flag === '1'
}

export interface RedirectInput {
  enabled: boolean
  environment: ClientEnvironment
  /** The page asked for: path, then the query and the hash. */
  location: { pathname: string; href: string }
  choice: Choice | null
}

/**
 * Null: open the page as asked. Otherwise the `/download` search: `next` is the page asked for
 * (left out for `/`, and for anything that is not a same-site path).
 */
export function decideRedirect(input: RedirectInput): { next?: string } | null {
  if (!input.enabled || input.choice !== null) return null
  if (!isAndroidPhone(input.environment)) return null
  if (isExcludedPath(input.location.pathname)) return null
  const next = safeNext(input.location.href)
  return next && next !== '/' ? { next } : {}
}

/** Android API levels as the version name people know; null for a level this list lacks. */
const ANDROID_VERSIONS: Record<number, string> = {
  24: '7.0',
  25: '7.1',
  26: '8.0',
  27: '8.1',
  28: '9',
  29: '10',
  30: '11',
  31: '12',
  32: '12L',
  33: '13',
  34: '14',
  35: '15',
  36: '16',
}

export function androidVersionName(apiLevel: number): string | null {
  return ANDROID_VERSIONS[apiLevel] ?? null
}
