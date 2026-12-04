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
      label: `At least ${String(MIN_PASSWORD_LENGTH)} characters`,
      met: password.length >= MIN_PASSWORD_LENGTH,
    },
    { id: 'lower', label: 'A lowercase letter', met: /\p{Ll}/u.test(password) },
    { id: 'upper', label: 'An uppercase letter', met: /\p{Lu}/u.test(password) },
    { id: 'digit', label: 'A digit', met: /\p{Nd}/u.test(password) },
    { id: 'symbol', label: 'A symbol (a space counts)', met: /[^\p{L}\p{N}]/u.test(password) },
  ]
}

export function passwordIsValid(password: string): boolean {
  return password.length <= MAX_PASSWORD_LENGTH && passwordRules(password).every((rule) => rule.met)
}
