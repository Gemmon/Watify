import { cn } from '../lib/utils'
import { coverArt } from '../lib/cover-art'

/**
 * A track's cover. Without an uploaded image it draws sound waves in colours picked from the
 * track's id, so a track keeps the same cover everywhere (D-065). Decorative: the title is
 * always next to it. Size it with `className`.
 */
export function Cover({
  trackId,
  url,
  className,
}: {
  trackId: string
  url: string | null | undefined
  className?: string
}) {
  if (url) return <img src={url} alt="" className={cn('object-cover', className)} />
  const art = coverArt(trackId)
  return (
    <svg
      viewBox="0 0 100 100"
      preserveAspectRatio="xMidYMid slice"
      aria-hidden="true"
      focusable="false"
      data-testid="generated-cover"
      className={cn('block', className)}
    >
      <rect width="100" height="100" fill={art.base} />
      {art.rings.map((ring, index) => (
        <circle
          key={ring.radius}
          cx={art.x}
          cy={art.y}
          r={ring.radius}
          fill={index % 2 === 0 ? art.band : art.base}
          opacity={ring.opacity}
        />
      ))}
      <circle cx={art.x} cy={art.y} r={art.coreRadius} fill={art.core} />
    </svg>
  )
}
