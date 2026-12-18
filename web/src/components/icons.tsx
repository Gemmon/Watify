import { cn } from '../lib/utils'

/** Line icons on a 24 by 24 grid. */
const LINES = {
  home: 'm4 11 8-7 8 7v8a1 1 0 0 1-1 1h-4.5v-6h-5v6H5a1 1 0 0 1-1-1z',
  search: 'M17.5 11a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0zM16 16l4.5 4.5',
  browse: 'M4 4h6.5v6.5H4zM13.5 4H20v6.5h-6.5zM4 13.5h6.5V20H4zM13.5 13.5H20V20h-6.5z',
  upload: 'M12 16V4m0 0L7.5 8.5M12 4l4.5 4.5M4 15v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3',
  library: 'M4 6h12M4 12h12M4 18h7m6.5-3.5V20m0 0a1.75 1.75 0 1 1-1.75-1.75h1.75z',
  history: 'M4 12a8 8 0 1 0 2.35-5.65L4 8.7M4 4.5v4.2h4.2M12 8v4.2l2.8 1.8',
  heart:
    'M12 20s-7.5-4.6-7.5-10.2A4.2 4.2 0 0 1 12 7.2a4.2 4.2 0 0 1 7.5 2.6C19.5 15.4 12 20 12 20z',
  follow:
    'M13.5 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0zM3.5 19.5c0-3.3 2.9-5.5 6.5-5.5s6.5 2.2 6.5 5.5M19 8v6M16 11h6',
  following:
    'M13.5 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0zM3.5 19.5c0-3.3 2.9-5.5 6.5-5.5s6.5 2.2 6.5 5.5M16 11l2 2 4-4.5',
  playlistAdd: 'M4 6h14M4 11h14M4 16h7M17 14v6M14 17h6',
  report: 'M5.5 21V4M5.5 4.5h12.5l-2.5 4.25L18 13H5.5',
  block: 'M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0zM6 6l12 12',
  reply: 'M9 6 4 11l5 5M4 11h9a7 7 0 0 1 7 7',
  edit: 'M4 20l1-4.5L16 4.5 19.5 8 8.5 19zM13.5 7l3.5 3.5',
  remove: 'M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10 11v5M14 11v5',
  send: 'M20.5 3.5 10 14M20.5 3.5 14 20.5 10 14 3.5 10z',
  check: 'm5 12.5 4.5 4.5L19 7.5',
  lock: 'M6 10.5h12v9H6zM8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5',
  plus: 'M12 5v14M5 12h14',
  music:
    'M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0zM19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z',
  settings: 'M4 7h9m5 0h2M4 17h2m5 0h9M15.5 4.5v5M8.5 14.5v5',
  moderation: 'm12 3.5 7 2.5v5.5c0 4.4-2.9 7.6-7 9-4.1-1.4-7-4.6-7-9V6zM9 12l2.2 2.2L15.2 10',
  menu: 'M4 7h16M4 12h16M4 17h16',
  chevron: 'm6 9.5 6 6 6-6',
  close: 'm6 6 12 12M18 6 6 18',
  arrowUp: 'M12 19V5m0 0-5.5 5.5M12 5l5.5 5.5',
  arrowDown: 'M12 5v14m0 0-5.5-5.5M12 19l5.5-5.5',
  link: 'M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1',
  shuffle:
    'M4 7h3.5c4 0 5 10 9 10H20m0 0-2.5-2.5M20 17l-2.5 2.5M4 17h3.5c1.4 0 2.4-1.2 3.2-2.8M13.3 9.8C14.1 8.2 15.1 7 16.5 7H20m0 0-2.5-2.5M20 7l-2.5 2.5',
  repeat:
    'M5 11V9.5a2.5 2.5 0 0 1 2.5-2.5H19m0 0-2.5-2.5M19 7l-2.5 2.5M19 13v1.5a2.5 2.5 0 0 1-2.5 2.5H5m0 0 2.5-2.5M5 17l2.5 2.5',
  volume: 'M4 9.5h3.5L12 5.5v13l-4.5-4H4zM16 9a4 4 0 0 1 0 6m2.5-8.5a7.5 7.5 0 0 1 0 11',
  muted: 'M4 9.5h3.5L12 5.5v13l-4.5-4H4zM16 9.5l5 5m0-5-5 5',
} as const

/** Filled icons: the transport controls, and the dots of a menu. */
const SHAPES = {
  more: 'M12 3.75a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM12 10a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM12 16.25a2 2 0 1 1 0 4 2 2 0 0 1 0-4z',
  play: 'M8 5.1v13.8a1 1 0 0 0 1.5.86l11.2-6.9a1 1 0 0 0 0-1.72L9.5 4.24A1 1 0 0 0 8 5.1z',
  pause:
    'M7 5h2.5a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zM14.5 5H17a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-2.5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z',
  previous:
    'M5 5h2.5v14H5zM19 6.2v11.6a1 1 0 0 1-1.55.83l-8.4-5.8a1 1 0 0 1 0-1.66l8.4-5.8A1 1 0 0 1 19 6.2z',
  next: 'M16.5 5H19v14h-2.5zM5 6.2v11.6a1 1 0 0 0 1.55.83l8.4-5.8a1 1 0 0 0 0-1.66l-8.4-5.8A1 1 0 0 0 5 6.2z',
} as const

export type IconName = keyof typeof LINES | keyof typeof SHAPES

/** Always decorative: the control around it carries the name. */
export function Icon({ name, className }: { name: IconName; className?: string }) {
  const filled = name in SHAPES
  return (
    <svg
      viewBox="0 0 24 24"
      aria-hidden="true"
      focusable="false"
      fill={filled ? 'currentColor' : 'none'}
      stroke={filled ? 'none' : 'currentColor'}
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={cn('size-5 shrink-0', className)}
    >
      <path d={{ ...LINES, ...SHAPES }[name]} />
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
