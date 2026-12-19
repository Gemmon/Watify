import { useEffect, useId, useRef, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { IconButton } from './icon-button'

/**
 * A modal dialog on the native `<dialog>` element: the browser traps focus inside it, makes
 * the rest of the page inert and closes it on Escape. It is named by its title and puts
 * focus back where it was when it closes. The X in the corner does what Escape does: it calls
 * `onClose` (#169). Mount it only while it should be open.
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
  const { t } = useTranslation()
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
      className="m-auto w-full max-w-md flex-col rounded-2xl border border-border bg-surface p-6 shadow-2xl text-foreground backdrop:bg-black/50 open:flex"
    >
      <h2 id={titleId} className="pr-10 text-lg font-semibold wrap-anywhere">
        {title}
      </h2>
      {/* Only the content scrolls, so the X stays in view. The padding leaves room for focus rings. */}
      <div className="-mx-6 -mb-6 min-h-0 space-y-3 overflow-y-auto px-6 pt-3 pb-6 text-sm">
        {children}
      </div>
      {/* Last in the DOM: the browser focuses the first control, which should be the content's. */}
      <IconButton
        icon="close"
        variant="ghost"
        label={t('dialog.closeWindow')}
        className="absolute top-4 right-4"
        onClick={onClose}
      />
    </dialog>
  )
}
