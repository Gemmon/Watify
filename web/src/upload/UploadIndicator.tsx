import { Link } from '@tanstack/react-router'
import { useUpload } from './manager'

export function UploadIndicator() {
  const { file, error, percent, resultId, sending, saving, notice } = useUpload()
  if (!file && !resultId && !notice) return null
  const label =
    notice ??
    (resultId
      ? 'Upload sent. View track status.'
      : error
        ? 'Upload needs attention'
        : saving
          ? 'Saving upload details…'
          : sending
            ? 'Sending audio…'
            : 'Audio sent')
  return (
    <aside
      aria-label="Track upload"
      className="border-t border-border bg-surface px-4 py-2 sm:px-8"
    >
      <div className="mx-auto flex max-w-4xl items-center gap-3 text-sm">
        <Link to="/upload" aria-label={label} className="min-w-0 text-primary underline">
          <span role="status">{label}</span>
        </Link>
        <Link to="/uploads" className="shrink-0 text-primary underline">
          My uploads
        </Link>
        {sending && (
          <>
            <progress
              max={100}
              value={percent}
              aria-label="Upload progress"
              className="w-24 shrink-0"
            />
            <span className="sr-only" role="status">
              Uploading, {Math.floor(percent / 10) * 10} percent
            </span>
          </>
        )}
      </div>
    </aside>
  )
}
