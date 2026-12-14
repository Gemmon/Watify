import { useEffect, useId, useRef, type ReactNode } from 'react'

/**
 * A modal dialog on the native `<dialog>` element: the browser traps focus inside it, makes
 * the rest of the page inert and closes it on Escape. It is named by its title and puts
 * focus back where it was when it closes. Mount it only while it should be open.
 */
export function Dialog({
  title,
  onClose,
  children,
}: {
  title: string
  onClose: () => void
  children: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const closeRef = useRef(onClose)
  useEffect(() => {
    closeRef.current = onClose
  })

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) return
    const opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
    const handleClose = () => {
      // The event comes late. React's StrictMode closes and reopens the dialog while mounting
      // (development only), and that first close must not count.
      if (dialog.open) return
      closeRef.current()
    }
    dialog.addEventListener('close', handleClose)
    // jsdom has no showModal; the dialog is then simply open.
    if (typeof dialog.showModal === 'function') dialog.showModal()
    else dialog.setAttribute('open', '')
    return () => {
      dialog.removeEventListener('close', handleClose)
      if (dialog.open && typeof dialog.close === 'function') dialog.close()
      opener?.focus()
    }
  }, [])

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      className="m-auto w-full max-w-md rounded-2xl border border-border bg-surface p-6 shadow-2xl text-foreground backdrop:bg-black/50"
    >
      <h2 id={titleId} className="text-lg font-semibold">
        {title}
      </h2>
      <div className="mt-3 space-y-3 text-sm">{children}</div>
    </dialog>
  )
}
