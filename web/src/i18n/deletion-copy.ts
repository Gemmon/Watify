import { translate } from './index'
import en from './locales/en.json'

// The endpoint serves English policy copy. Match by text so changed server copy
// can still be displayed and cannot accidentally inherit an older translation.
const keysByText = new Map(
  Object.entries(en.deletionCopy).map(([key, text]) => [text, 'deletionCopy.' + key]),
)

export function deletionCopy(text: string): string {
  const key = keysByText.get(text)
  return key ? translate(key) : text
}
