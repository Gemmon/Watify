import { beforeEach, describe, expect, it } from 'vitest'
import { isDark, parseTheme, setTheme, useTheme } from './theme'

describe('theme', () => {
  beforeEach(() => {
    setTheme('system')
  })

  it('reads anything unknown as the system theme', () => {
    expect(parseTheme('dark')).toBe('dark')
    expect(parseTheme(null)).toBe('system')
    expect(parseTheme('purple')).toBe('system')
  })

  it('follows the system only when asked to', () => {
    expect(isDark('system', true)).toBe(true)
    expect(isDark('light', true)).toBe(false)
    expect(isDark('dark', false)).toBe(true)
  })

  it('marks the page and remembers the choice', () => {
    setTheme('dark')
    expect(document.documentElement).toHaveClass('dark')
    expect(localStorage.getItem('watify.theme')).toBe('dark')
    expect(useTheme.getState()).toEqual({ theme: 'dark', dark: true })
    setTheme('system')
    expect(document.documentElement).not.toHaveClass('dark')
    expect(localStorage.getItem('watify.theme')).toBeNull()
  })
})
