import { useEffect, useId, useRef, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'

/**
 * A modal dialog on the native `<dialog>` element: the browser traps focus inside it, makes
 * the rest of the page inert and closes it on Escape. It is named by its title and puts
 * focus back where it was when it closes. Mount it only while it should be open. A tall
 * dialog scrolls inside, and the header with its close button stays in view.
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
      className="m-auto max-h-[90dvh] w-full max-w-md overflow-y-auto rounded-2xl border border-border bg-surface px-6 pb-6 shadow-2xl text-foreground backdrop:bg-black/50"
    >
      <div className="sticky top-0 z-10 -mx-6 flex items-start justify-between gap-3 bg-surface px-6 pt-6 pb-2">
        <h2 id={titleId} className="text-lg font-semibold">
          {title}
        </h2>
        <button
          type="button"
          aria-label={t('dialog.close')}
          className="-mt-1 -mr-2 rounded-full px-2 text-2xl leading-none text-muted-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-primary"
          onClick={() => {
            // The caller unmounts the dialog, and the cleanup above closes it.
            closeRef.current()
          }}
        >
          <span aria-hidden="true">×</span>
        </button>
      </div>
      <div className="mt-1 space-y-3 text-sm">{children}</div>
    </dialog>
  )
}
