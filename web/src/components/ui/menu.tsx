import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { cn } from '../../lib/utils'
import { Icon, type IconName } from '../icons'
import { IconButton } from './icon-button'

export interface MenuItem {
  label: string
  icon: IconName
  onSelect: () => void
  /** Drawn in the danger colour. */
  destructive?: boolean
  disabled?: boolean
}

/**
 * A "⋮" button with a list of actions (the WAI-ARIA menu button pattern). Arrow keys, Home
 * and End move between items; Escape closes the menu and puts focus back on the button; a
 * click outside or Tab closes it. Focus is back on the button before an item runs, so a
 * dialog it opens returns focus there when it closes.
 */
export function Menu({
  label,
  items,
  className,
}: {
  label: string
  items: MenuItem[]
  className?: string
}) {
  const [open, setOpen] = useState(false)
  const rootRef = useRef<HTMLDivElement>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const itemRefs = useRef<(HTMLButtonElement | null)[]>([])
  const menuId = useId()
  const enabled = items.map((item, index) => (item.disabled ? -1 : index)).filter((i) => i >= 0)

  useEffect(() => {
    if (!open) return
    itemRefs.current[enabled[0] ?? 0]?.focus()
    const onPointerDown = (event: PointerEvent) => {
      if (!rootRef.current?.contains(event.target as Node)) setOpen(false)
    }
    document.addEventListener('pointerdown', onPointerDown)
    return () => {
      document.removeEventListener('pointerdown', onPointerDown)
    }
    // Focus the first item once, when the menu opens.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  function close() {
    setOpen(false)
    buttonRef.current?.focus()
  }

  function onMenuKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const current = itemRefs.current.findIndex((item) => item === document.activeElement)
    const at = enabled.indexOf(current)
    let next: number | undefined
    if (event.key === 'ArrowDown') next = enabled[(at + 1) % enabled.length]
    else if (event.key === 'ArrowUp') next = enabled[(at - 1 + enabled.length) % enabled.length]
    else if (event.key === 'Home') next = enabled[0]
    else if (event.key === 'End') next = enabled[enabled.length - 1]
    else if (event.key === 'Escape') {
      event.preventDefault()
      close()
      return
    } else if (event.key === 'Tab') {
      setOpen(false)
      return
    }
    if (next !== undefined) {
      event.preventDefault()
      itemRefs.current[next]?.focus()
    }
  }

  if (items.length === 0) return null
  return (
    <div ref={rootRef} className={cn('relative', className)}>
      <IconButton
        ref={buttonRef}
        icon="more"
        label={label}
        variant="ghost"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        onClick={() => {
          setOpen((value) => !value)
        }}
        onKeyDown={(event) => {
          if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault()
            setOpen(true)
          }
        }}
      />
      {open && (
        <div
          id={menuId}
          role="menu"
          aria-label={label}
          tabIndex={-1}
          onKeyDown={onMenuKeyDown}
          className="absolute top-full right-0 z-20 mt-1 min-w-52 rounded-xl border border-border bg-surface p-1 shadow-xl"
        >
          {items.map((item, index) => (
            <button
              key={item.label}
              ref={(element) => {
                itemRefs.current[index] = element
              }}
              type="button"
              role="menuitem"
              tabIndex={-1}
              disabled={item.disabled}
              className={cn(
                'flex w-full items-center gap-3 rounded-lg px-3 py-2 text-left text-sm transition-colors hover:bg-muted focus-visible:bg-muted focus-visible:outline-none disabled:cursor-not-allowed disabled:opacity-50',
                item.destructive && 'text-danger',
              )}
              onClick={() => {
                close()
                item.onSelect()
              }}
            >
              <Icon name={item.icon} />
              {item.label}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
