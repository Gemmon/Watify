import { cn } from '../lib/utils'

/** A person's picture, or their initial. Decorative: the name is always next to it. */
export function Avatar({
  name,
  url,
  className,
}: {
  name: string
  url?: string | null | undefined
  className?: string
}) {
  const shape = cn('size-8 shrink-0 rounded-full', className)
  if (url) return <img src={url} alt="" className={cn(shape, 'object-cover')} />
  return (
    <span
      aria-hidden="true"
      className={cn(
        shape,
        'flex items-center justify-center bg-action font-display text-sm font-bold text-action-foreground',
        className,
      )}
    >
      {Array.from(name.trim())[0]?.toUpperCase() ?? '?'}
    </span>
  )
}
