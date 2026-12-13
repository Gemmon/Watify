import { cn } from '../lib/utils'

export function PlayIcon({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      aria-hidden="true"
      focusable="false"
      fill="currentColor"
      className={cn('size-5', className)}
    >
      <path d="M8 5.1v13.8a1 1 0 0 0 1.5.86l11.2-6.9a1 1 0 0 0 0-1.72L9.5 4.24A1 1 0 0 0 8 5.1z" />
    </svg>
  )
}

/** Moving bars for the track that is playing; still under reduced motion (index.css). */
export function PlayingBars({ className }: { className?: string }) {
  return (
    <span aria-hidden="true" className={cn('playing-bars flex h-4 items-end gap-0.5', className)}>
      <span className="h-full w-1 rounded-full bg-current" />
      <span className="h-full w-1 rounded-full bg-current" />
      <span className="h-full w-1 rounded-full bg-current" />
    </span>
  )
}
