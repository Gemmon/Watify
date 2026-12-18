import { beforeEach, describe, expect, it } from 'vitest'
import {
  androidVersionName,
  CHOICE_KEY,
  decideRedirect,
  isAndroidPhone,
  isBot,
  isExcludedPath,
  parseChoice,
  readChoice,
  rememberChoice,
  safeNext,
  type ClientEnvironment,
} from './android-download'

const PIXEL =
  'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'
const LG =
  'Mozilla/5.0 (Linux; Android 8.1.0; LM-X210) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36'
const TABLET =
  'Mozilla/5.0 (Linux; Android 14; SM-X710) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
const IPHONE =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1'
const IPAD =
  'Mozilla/5.0 (iPad; CPU OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1'
const DESKTOP =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
const GOOGLEBOT =
  'Mozilla/5.0 (Linux; Android 6.0.1; Nexus 5X Build/MMB29P) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.85 Mobile Safari/537.36 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)'
const CUBOT =
  'Mozilla/5.0 (Linux; Android 13; CUBOT X30) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'

const agent = (userAgent: string): ClientEnvironment => ({ userAgent })

describe('an Android phone', () => {
  it('is an Android user agent with Mobile', () => {
    expect(isAndroidPhone(agent(PIXEL))).toBe(true)
    expect(isAndroidPhone(agent(LG))).toBe(true)
  })

  it('is not a tablet: Chrome leaves Mobile out of its tablet agent', () => {
    expect(isAndroidPhone(agent(TABLET))).toBe(false)
  })

  it('is not an iPhone, an iPad or a desktop', () => {
    for (const userAgent of [IPHONE, IPAD, DESKTOP]) {
      expect(isAndroidPhone(agent(userAgent))).toBe(false)
    }
  })

  it('is not Windows Phone, whose agent claims Android', () => {
    const windowsPhone =
      'Mozilla/5.0 (Mobile; Windows Phone 8.1; Android 4.0; ARM; Trident/7.0; Touch; rv:11.0; IEMobile/11.0; NOKIA; Lumia 930) like iPhone OS 7_0_3 Mac OS X AppleWebKit/537 (KHTML, like Gecko) Mobile Safari/537'
    expect(isAndroidPhone(agent(windowsPhone))).toBe(false)
  })

  it('follows Client Hints when the browser has them', () => {
    expect(
      isAndroidPhone({ userAgent: DESKTOP, userAgentData: { mobile: true, platform: 'Android' } }),
    ).toBe(true)
    // A tablet: Android, not mobile, even if its agent string says Mobile.
    expect(
      isAndroidPhone({ userAgent: PIXEL, userAgentData: { mobile: false, platform: 'Android' } }),
    ).toBe(false)
    expect(
      isAndroidPhone({ userAgent: PIXEL, userAgentData: { mobile: true, platform: 'Windows' } }),
    ).toBe(false)
  })

  it('falls back to the agent string when the hints name no platform', () => {
    expect(
      isAndroidPhone({ userAgent: PIXEL, userAgentData: { mobile: true, platform: '' } }),
    ).toBe(true)
  })
})

describe('crawlers and automation', () => {
  it('are never an Android phone, even with Android and Mobile in the agent', () => {
    expect(GOOGLEBOT).toContain('Android')
    expect(GOOGLEBOT).toContain('Mobile')
    expect(isBot(agent(GOOGLEBOT))).toBe(true)
    expect(isAndroidPhone(agent(GOOGLEBOT))).toBe(false)
  })

  it.each([
    'Mozilla/5.0 (compatible; bingbot/2.0; +http://www.bing.com/bingbot.htm)',
    'facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)',
    'Slackbot-LinkExpanding 1.0 (+https://api.slack.com/robots)',
    'Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)',
    'TelegramBot (like TwitterBot)',
    'WhatsApp/2.23.20.0 A',
    'Twitterbot/1.0',
    'LinkedInBot/1.0 (compatible; Mozilla/5.0; Apache-HttpClient +http://www.linkedin.com)',
    'Mozilla/5.0 (Linux; Android 11; moto g power) AppleWebKit/537.36 Chrome/109 Mobile Safari/537.36 Chrome-Lighthouse',
    'SomeCrawler Android Mobile',
  ])('are recognised: %s', (userAgent) => {
    expect(isBot(agent(userAgent))).toBe(true)
  })

  it('include a driven browser, whatever its agent says', () => {
    expect(isAndroidPhone({ userAgent: PIXEL, webdriver: true })).toBe(false)
    expect(isAndroidPhone({ userAgent: PIXEL, webdriver: false })).toBe(true)
  })

  it('leave out a phone brand that ends in "bot"', () => {
    expect(isBot(agent(CUBOT))).toBe(false)
    expect(isAndroidPhone(agent(CUBOT))).toBe(true)
  })
})

describe('the pages that open as they are', () => {
  it.each([
    '/download',
    '/download/',
    '/Download',
    '/verify-email',
    '/reset-password',
    '/confirm-email-change',
    '/check-email',
    '/legal/terms',
    '/legal/privacy',
    '/legal',
    '/account-deletion',
  ])('%s', (path) => {
    expect(isExcludedPath(path)).toBe(true)
  })

  it.each(['/', '/playlists/abc', '/tracks/1', '/login', '/downloads', '/legalese'])(
    'but not %s',
    (path) => {
      expect(isExcludedPath(path)).toBe(false)
    },
  )
})

describe('next', () => {
  it.each(['/', '/playlists/abc?x=1#top', '/search?q=a%20b', '/legal/terms'])(
    'keeps %s',
    (value) => {
      expect(safeNext(value)).toBe(value)
    },
  )

  it.each([
    undefined,
    null,
    42,
    '',
    'playlists/abc',
    '//evil.example',
    '//evil.example/path',
    '/\\evil.example',
    '/\t/evil.example',
    '/\n/evil.example',
    'https://evil.example',
    'javascript:alert(1)',
    ' /x',
    '/a\\b',
  ])('drops %j', (value) => {
    expect(safeNext(value)).toBeUndefined()
  })
})

describe('the remembered choice', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('reads only the two known values', () => {
    expect(parseChoice('browser')).toBe('browser')
    expect(parseChoice('app')).toBe('app')
    expect(parseChoice('yes')).toBeNull()
    expect(parseChoice(null)).toBeNull()
  })

  it('is stored under watify.android-download', () => {
    expect(readChoice()).toBeNull()
    rememberChoice('browser')
    expect(localStorage.getItem(CHOICE_KEY)).toBe('browser')
    expect(CHOICE_KEY).toBe('watify.android-download')
    expect(readChoice()).toBe('browser')
    rememberChoice('app')
    expect(readChoice()).toBe('app')
  })

  it('ignores a stored value it does not know', () => {
    localStorage.setItem(CHOICE_KEY, 'maybe')
    expect(readChoice()).toBeNull()
  })
})

describe('the redirect decision', () => {
  const phone = agent(PIXEL)
  const ask = (changes: Partial<Parameters<typeof decideRedirect>[0]> = {}) =>
    decideRedirect({
      enabled: true,
      environment: phone,
      location: { pathname: '/playlists/abc', href: '/playlists/abc?x=1' },
      choice: null,
      ...changes,
    })

  it('sends a phone on a deep link to /download with the page it asked for', () => {
    expect(ask()).toEqual({ next: '/playlists/abc?x=1' })
  })

  it('leaves next out for the home page', () => {
    expect(ask({ location: { pathname: '/', href: '/' } })).toEqual({})
  })

  it('never redirects when the build flag is off', () => {
    expect(ask({ enabled: false })).toBeNull()
  })

  it('never redirects after either choice', () => {
    expect(ask({ choice: 'browser' })).toBeNull()
    expect(ask({ choice: 'app' })).toBeNull()
  })

  it('never redirects an iPhone, a desktop, a tablet or Googlebot', () => {
    for (const userAgent of [IPHONE, IPAD, DESKTOP, TABLET, GOOGLEBOT]) {
      expect(ask({ environment: agent(userAgent) })).toBeNull()
    }
  })

  it('never redirects a driven browser', () => {
    expect(ask({ environment: { userAgent: PIXEL, webdriver: true } })).toBeNull()
  })

  it('never redirects from an excluded page', () => {
    for (const path of ['/download', '/verify-email', '/legal/terms', '/account-deletion']) {
      expect(ask({ location: { pathname: path, href: path + '?token=abc' } })).toBeNull()
    }
  })

  it('keeps no next that is not a path on this site', () => {
    expect(ask({ location: { pathname: '//evil.example', href: '//evil.example/x' } })).toEqual({})
  })
})

describe('Android version names', () => {
  it('names the levels people know and nothing else', () => {
    expect(androidVersionName(26)).toBe('8.0')
    expect(androidVersionName(34)).toBe('14')
    expect(androidVersionName(99)).toBeNull()
  })
})
