import i18next from 'i18next'
import LanguageDetector from 'i18next-browser-languagedetector'
import { initReactI18next } from 'react-i18next'
import en from './locales/en.json'

export const languages = {
  en: 'English',
  pl: 'Polski',
  fr: 'Français',
  de: 'Deutsch',
  es: 'Español',
} as const

export type Language = keyof typeof languages

const STORAGE_KEY = 'watify.lang'
const loaders = {
  pl: () => import('./locales/pl.json'),
  fr: () => import('./locales/fr.json'),
  de: () => import('./locales/de.json'),
  es: () => import('./locales/es.json'),
}
const detector = new LanguageDetector()

export const i18n = i18next.createInstance().use(detector).use(initReactI18next)

i18n.on('languageChanged', (language) => {
  document.documentElement.lang = language
})

export function isLanguage(value: string): value is Language {
  return Object.hasOwn(languages, value)
}

export function currentLanguage(): Language {
  const language = i18n.language
  return language && isLanguage(language) ? language : 'en'
}

let localChoice: Language | undefined

export function preferredLanguage(): Language {
  if (localChoice) return localChoice
  const detected = detector.detect()
  for (const tag of typeof detected === 'string' ? [detected] : (detected ?? [])) {
    const language = tag.toLowerCase().split('-')[0]
    if (language && isLanguage(language)) return language
  }
  return 'en'
}

export async function initI18n(lng?: Language) {
  await i18n.init({
    lng: lng ?? 'en',
    resources: { en: { translation: en } },
    fallbackLng: 'en',
    supportedLngs: Object.keys(languages),
    detection: {
      order: ['localStorage', 'navigator'],
      lookupLocalStorage: STORAGE_KEY,
      caches: [],
    },
    interpolation: { escapeValue: false },
    initAsync: false,
  })
}

let change = 0

export async function loadLanguage(language: Language) {
  if (language !== 'en' && !i18n.hasResourceBundle(language, 'translation')) {
    i18n.addResourceBundle(language, 'translation', (await loaders[language]()).default)
  }
}

export async function changeLanguage(language: Language) {
  const request = ++change
  await loadLanguage(language)
  if (request === change && language !== currentLanguage()) await i18n.changeLanguage(language)
}

export function rememberLanguage(language: Language) {
  try {
    localStorage.setItem(STORAGE_KEY, language)
    localChoice = undefined
  } catch {
    // The language still applies in this tab when storage is disabled.
    localChoice = language
  }
}

export function translate(key: string, values?: Record<string, unknown>): string {
  return i18n.t(key, values ?? {})
}
