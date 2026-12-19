import { useEffect, useId, useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from './button'
import { IconButton } from './icon-button'

/** What the panel asks before it throws unsaved edits away. */
export type DiscardCopy = { title: string; discard: string; keep: string }

/**
 * A panel on the right edge, full height, on the native `<dialog>` like `Dialog`: the browser
 * traps focus, makes the page behind inert and closes it on Escape, and focus goes back to
 * the opener. Backdrop click, Escape and the close button all ask `onClose` for a close; when
 * `dirty` they first ask to discard the edits. `footer` gets the same request for its own
 * Cancel button. Mount it only while it should be open.
 */
export function SidePanel({
  title,
  onClose,
  dirty,
  busy = false,
  discardCopy,
  footer,
  children,
}: {
  title: string
  onClose: () => void
  dirty: boolean
  /** While a save is running the panel does not close. */
  busy?: boolean
  discardCopy: DiscardCopy
  footer: (requestClose: () => void) => ReactNode
  children: ReactNode
}) {
  const { t } = useTranslation()
  const ref = useRef<HTMLDialogElement>(null)
  const keepRef = useRef<HTMLButtonElement>(null)
  const titleId = useId()
  const confirmId = useId()
  const [confirming, setConfirming] = useState(false)
  // A click is a backdrop click only when it began there too: selecting text in a field and
  // letting go over the backdrop is not one.
  const pressedOnBackdrop = useRef(false)
  const latest = useRef({ onClose, dirty, busy })
  useEffect(() => {
    latest.current = { onClose, dirty, busy }
  })

  const requestClose = () => {
    if (busy) return
    if (dirty) setConfirming(true)
    else onClose()
  }
  const requestRef = useRef(requestClose)
  useEffect(() => {
    requestRef.current = requestClose
  })

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) return
    const opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
    // Escape: the browser would close the dialog at once; we decide.
    const handleCancel = (event: Event) => {
      event.preventDefault()
      requestRef.current()
    }
    dialog.addEventListener('cancel', handleCancel)
    // jsdom has no showModal; the dialog is then simply open.
    if (typeof dialog.showModal === 'function') dialog.showModal()
    else dialog.setAttribute('open', '')
    return () => {
      dialog.removeEventListener('cancel', handleCancel)
      if (dialog.open && typeof dialog.close === 'function') dialog.close()
      opener?.focus()
    }
  }, [])

  useEffect(() => {
    if (confirming) keepRef.current?.focus()
  }, [confirming])

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      className="side-panel m-0 ml-auto h-dvh max-h-none w-full max-w-full flex-col overflow-hidden border-l border-border bg-surface p-0 text-foreground shadow-2xl open:flex sm:w-[36rem] backdrop:bg-black/50"
      onPointerDown={(event) => {
        pressedOnBackdrop.current = event.target === event.currentTarget
      }}
      onClick={(event) => {
        // The panel's content fills the dialog, so a click that lands on the dialog itself
        // is a click on the backdrop.
        const began = pressedOnBackdrop.current
        pressedOnBackdrop.current = false
        if (event.target === event.currentTarget && began) requestClose()
      }}
    >
      <header className="flex items-center justify-between gap-3 border-b border-border px-5 py-3">
        <h2 id={titleId} className="text-lg font-semibold">
          {title}
        </h2>
        <IconButton icon="close" label={t('common.close')} variant="ghost" onClick={requestClose} />
      </header>
      <div className="min-h-0 flex-1 space-y-6 overflow-y-auto px-5 py-4 text-sm">{children}</div>
      <footer className="border-t border-border bg-surface px-5 py-3">
        {confirming ? (
          <div role="alert" aria-labelledby={confirmId} className="space-y-3">
            <p id={confirmId} className="text-sm font-medium">
              {discardCopy.title}
            </p>
            <div className="flex gap-2">
              <Button
                type="button"
                variant="danger"
                onClick={() => {
                  latest.current.onClose()
                }}
              >
                {discardCopy.discard}
              </Button>
              <Button
                ref={keepRef}
                type="button"
                variant="outline"
                onClick={() => {
                  setConfirming(false)
                }}
              >
                {discardCopy.keep}
              </Button>
            </div>
          </div>
        ) : (
          <div className="flex gap-2">{footer(requestClose)}</div>
        )}
      </footer>
    </dialog>
  )
}
