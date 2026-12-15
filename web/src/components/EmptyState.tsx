import type { ReactNode } from 'react'
import { Icon, type IconName } from './icons'

/** A list with nothing in it: what belongs here and, as `children`, the way to fill it. */
export function EmptyState({
  icon,
  text,
  children,
}: {
  icon: IconName
  text: ReactNode
  children?: ReactNode
}) {
  return (
    <div className="flex flex-col items-center gap-3 rounded-2xl border border-dashed border-input px-5 py-8 text-center">
      <Icon name={icon} className="size-8 text-muted-foreground" />
      <p role="status" className="max-w-md">
        {text}
      </p>
      {children}
    </div>
  )
}
