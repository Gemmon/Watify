import { describe, expect, it } from 'vitest'
import { googleErrorKey, googleStartHref, parseGoogleReturn } from './google'

describe('googleErrorKey', () => {
  it('maps every code the API sends to its own message', () => {
    const codes = [
      'cancelled',
      'expired',
      'failed',
      'email_not_verified',
      'email_not_authoritative',
      'banned',
      'unavailable',
      'rate_limited',
    ]
    const keys = codes.map(googleErrorKey)
    expect(new Set(keys).size).toBe(codes.length)
  })

  it('tells a non-Gmail address to use email and password instead (D-101)', () => {
    expect(googleErrorKey('email_not_authoritative')).toBe('google.errorEmailNotAuthoritative')
  })

  it('reads an unknown code as a plain failure', () => {
    expect(googleErrorKey('nonsense')).toBe(googleErrorKey('failed'))
    expect(googleErrorKey('toString')).toBe(googleErrorKey('failed'))
  })
})

describe('googleStartHref', () => {
  it('points at the API start path through the proxy', () => {
    expect(googleStartHref()).toBe('/api/auth/google/start')
  })

  it('carries a same-site path and drops anything else', () => {
    expect(googleStartHref('/playlists/1?a=b')).toBe(
      '/api/auth/google/start?next=%2Fplaylists%2F1%3Fa%3Db',
    )
    expect(googleStartHref('https://evil.example')).toBe('/api/auth/google/start')
  })
})

describe('parseGoogleReturn', () => {
  it('accepts only the two outcomes', () => {
    expect(parseGoogleReturn('signed-in')).toBe('signed-in')
    expect(parseGoogleReturn('new-account')).toBe('new-account')
    expect(parseGoogleReturn('x')).toBeNull()
    expect(parseGoogleReturn(null)).toBeNull()
  })
})
