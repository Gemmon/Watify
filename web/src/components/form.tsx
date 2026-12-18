import { useTranslation } from 'react-i18next'
import { useId, type ComponentProps, type ReactNode } from 'react'
import { passwordRules } from '../lib/password'
import { Input } from './ui/input'
import { Label } from './ui/label'

export function Field({
  label,
  hint,
  ...input
}: { label: string; hint?: ReactNode } & ComponentProps<typeof Input>) {
  const id = useId()
  const hintId = `${id}-hint`
  return (
    <div>
      <Label htmlFor={id}>{label}</Label>
      <Input id={id} aria-describedby={hint ? hintId : undefined} {...input} />
      {hint ? (
        <div id={hintId} className="mt-1 text-sm text-muted-foreground">
          {hint}
        </div>
      ) : null}
    </div>
  )
}

/** A failed submit; announced to screen readers as it appears. */
export function FormError({ message }: { message: string | null }) {
  if (!message) return null
  return (
    <p role="alert" className="rounded-xl border border-danger px-3 py-2 text-sm text-danger">
      {message}
    </p>
  )
}

/** The password rules, ticked off as the user types (D-034). Text, not only colour, shows the state. */
export function PasswordRules({ password }: { password: string }) {
  const { t } = useTranslation()
  return (
    <ul aria-label={t('form.passwordRules')} className="space-y-0.5">
      {passwordRules(password).map((rule) => (
        <li key={rule.id}>
          <span aria-hidden="true">{rule.met ? '✓' : '•'}</span> {rule.label}
          <span className="sr-only">{rule.met ? t('form.met') : t('form.notMetYet')}</span>
        </li>
      ))}
    </ul>
  )
}
