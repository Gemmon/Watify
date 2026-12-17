import { readFile } from 'node:fs/promises'

const languages = ['en', 'pl', 'fr', 'de', 'es']
const pluralForm = /_(zero|one|two|few|many|other)$/
const placeholders = (text) =>
  [...new Set(Array.from(text.matchAll(/{{\s*([^{}]+?)\s*}}/g), (match) => match[1]))]
    .sort()
    .join(',')

function flatten(object, prefix = '') {
  return Object.entries(object).flatMap(([key, value]) => {
    const path = prefix + key
    if (typeof value === 'string') return [[path, value]]
    if (value && typeof value === 'object' && !Array.isArray(value)) {
      return flatten(value, path + '.')
    }
    throw new Error(`${path}: expected a string or group of strings`)
  })
}

async function catalog(language) {
  const file = new URL(`../src/i18n/locales/${language}.json`, import.meta.url)
  return new Map(flatten(JSON.parse(await readFile(file, 'utf8'))))
}

const english = await catalog('en')
const singularKeys = [...english.keys()].filter((key) => !pluralForm.test(key))
const pluralKeys = new Set(
  [...english.keys()]
    .filter((key) => pluralForm.test(key))
    .map((key) => key.replace(pluralForm, '')),
)
const counts = []

for (const language of languages) {
  const actual = await catalog(language)
  const categories = new Intl.PluralRules(language).resolvedOptions().pluralCategories
  const expected = new Set([
    ...singularKeys,
    ...[...pluralKeys].flatMap((key) => categories.map((category) => `${key}_${category}`)),
  ])

  for (const key of expected) {
    const value = actual.get(key)
    const reference = english.get(key) ?? english.get(key.replace(pluralForm, '_other'))
    if (!value?.trim()) {
      console.error(`${language}: missing or empty ${key}`)
      process.exitCode = 1
    } else if (reference === undefined || placeholders(value) !== placeholders(reference)) {
      console.error(`${language}: placeholder mismatch for ${key}`)
      process.exitCode = 1
    }
  }

  for (const key of actual.keys()) {
    if (!expected.has(key)) {
      console.error(`${language}: unexpected ${key}`)
      process.exitCode = 1
    }
  }
  counts.push(`${language} ${actual.size}`)
}

if (!process.exitCode) console.log(`Catalogs match (${counts.join(', ')})`)
