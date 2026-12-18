import { Link } from '@tanstack/react-router'
import { useUpload } from './manager'

export function UploadIndicator() {
  const { tasks, summary } = useUpload()
  const { total, left, uploading, percent } = summary
  const relevant = tasks.filter((row) => !row.refusal)
  if (!relevant.length) return null
  const single = relevant.length === 1 ? relevant[0] : undefined
  const preparing = relevant.find((row) => row.preparing !== undefined)?.preparing
  const label = single?.resultId
    ? 'Upload sent. View track status.'
    : relevant.some((row) => row.error) && !uploading
      ? 'Upload needs attention'
      : uploading
        ? `${String(uploading)} of ${String(total)} uploading, ${String(percent)} %`
        : preparing !== undefined
          ? `Preparing… ${String(preparing)} %`
          : relevant.some((row) => row.saving)
            ? 'Saving upload details…'
            : left
              ? `${String(left)} ${left === 1 ? 'file' : 'files'} left`
              : 'View upload status'
  return (
    <aside
      aria-label="Track upload"
      className="border-t border-border bg-surface px-4 py-2 sm:px-8"
    >
      <div className="mx-auto flex max-w-4xl flex-wrap items-center gap-x-3 gap-y-1 text-sm">
        <Link to="/upload" aria-label={label} className="min-w-0 text-primary underline">
          {label}
        </Link>
        <Link to="/uploads" className="shrink-0 text-primary underline">
          My uploads
        </Link>
        {uploading > 0 && (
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
