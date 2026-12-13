import { create } from 'zustand'

/** Light, dark or whatever the system says; kept in this browser only (D-065). */
export const THEMES = ['light', 'dark', 'system'] as const
export type Theme = (typeof THEMES)[number]

const KEY = 'watify.theme'

/** A stored value as a choice; nothing or something unknown means the system's theme. */
export function parseTheme(raw: string | null): Theme {
  return raw === 'light' || raw === 'dark' ? raw : 'system'
}

export function isDark(theme: Theme, systemIsDark: boolean): boolean {
  return theme === 'dark' || (theme === 'system' && systemIsDark)
}

function load(): Theme {
  try {
    return parseTheme(localStorage.getItem(KEY))
  } catch {
    return 'system'
  }
}

const media =
  typeof window.matchMedia === 'function' ? window.matchMedia('(prefers-color-scheme: dark)') : null

function stateFor(theme: Theme) {
  return { theme, dark: isDark(theme, media?.matches ?? false) }
}

/** The choice and whether the page is dark now. Changed only by `setTheme` and the system. */
export const useTheme = create<{ theme: Theme; dark: boolean }>()(() => stateFor(load()))

function apply(theme: Theme) {
  const state = stateFor(theme)
  // The class first: whoever redraws on the store change reads the new colours.
  document.documentElement.classList.toggle('dark', state.dark)
  useTheme.setState(state)
}

media?.addEventListener('change', () => {
  apply(useTheme.getState().theme)
})

export function setTheme(theme: Theme) {
  try {
    if (theme === 'system') localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, theme)
  } catch {
    // No storage: the choice lasts until the page is reloaded.
  }
  apply(theme)
}
