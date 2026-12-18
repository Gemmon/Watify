import { translate } from '../i18n'
/** The rules for a new password (D-034). The API checks them again; this only guides the user. */
export const MIN_PASSWORD_LENGTH = 8
export const MAX_PASSWORD_LENGTH = 128

export interface PasswordRule {
  id: string
  label: string
  met: boolean
}

export function passwordRules(password: string): PasswordRule[] {
  return [
    {
      id: 'length',
      label: translate('password.minLength', { value: String(MIN_PASSWORD_LENGTH) }),
      met: password.length >= MIN_PASSWORD_LENGTH,
    },
    { id: 'lower', label: translate('password.aLowercaseLetter'), met: /\p{Ll}/u.test(password) },
    { id: 'upper', label: translate('password.anUppercaseLetter'), met: /\p{Lu}/u.test(password) },
    { id: 'digit', label: translate('password.aDigit'), met: /\p{Nd}/u.test(password) },
    {
      id: 'symbol',
      label: translate('password.aSymbolASpaceCounts'),
      met: /[^\p{L}\p{N}]/u.test(password),
    },
  ]
}

export function passwordIsValid(password: string): boolean {
  return password.length <= MAX_PASSWORD_LENGTH && passwordRules(password).every((rule) => rule.met)
}
