import type { ComponentProps } from 'react'
import { cn } from '../../lib/utils'
import { Icon, type IconName } from '../icons'

const VARIANT = {
  /** The main action of its group. */
  primary: 'bg-action text-action-foreground hover:bg-action-hover',
  outline: 'border border-border bg-surface text-foreground hover:bg-muted',
  ghost: 'text-muted-foreground hover:bg-muted hover:text-foreground',
} as const

/**
 * A button that shows only an icon (D-065). `label` is its accessible name and its tooltip.
 * `aria-pressed` fills the icon as well as colouring it, so "on" does not rest on colour alone.
 */
export function IconButton({
  icon,
  label,
  variant = 'outline',
  className,
  iconClassName,
  ...props
}: Omit<ComponentProps<'button'>, 'children' | 'aria-label' | 'title'> & {
  icon: IconName
  label: string
  variant?: keyof typeof VARIANT
  iconClassName?: string
}) {
  const on = props['aria-pressed'] === true
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      className={cn(
        'inline-flex size-10 shrink-0 items-center justify-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-50',
        VARIANT[variant],
        on && 'border-primary bg-muted text-primary',
        className,
      )}
      {...props}
    >
      <Icon name={icon} className={cn(on && 'fill-current', iconClassName)} />
    </button>
  )
}
