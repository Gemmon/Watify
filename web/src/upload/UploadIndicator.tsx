import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import { useUpload } from './manager'

export function UploadIndicator() {
  const { t } = useTranslation()
  const { tasks, summary } = useUpload()
  const { total, left, uploading, percent } = summary
  const relevant = tasks.filter((row) => !row.refusal)
  if (!relevant.length) return null
  const single = relevant.length === 1 ? relevant[0] : undefined
  const preparing = relevant.find((row) => row.preparing !== undefined)?.preparing
  const label = single?.resultId
    ? t('uploadIndicator.uploadSentViewTrackStatus')
    : relevant.some((row) => row.error) && !uploading
      ? t('uploadIndicator.uploadNeedsAttention')
      : uploading
        ? t('uploadIndicator.uploadProgress', {
            value: formatNumber(uploading),
            value2: formatNumber(total),
            value3: formatNumber(percent),
          })
        : preparing !== undefined
          ? t('upload.preparing', { value: formatNumber(preparing) })
          : relevant.some((row) => row.saving)
            ? t('uploadIndicator.savingUploadDetails')
            : left
              ? t('uploadIndicator.filesLeft', { count: left, number: formatNumber(left) })
              : t('uploadIndicator.viewUploadStatus')
  return (
    <aside
      aria-label={t('uploadIndicator.trackUpload')}
      className="border-t border-border bg-surface px-4 py-2 sm:px-8"
    >
      <div className="mx-auto flex max-w-4xl flex-wrap items-center gap-x-3 gap-y-1 text-sm">
        <Link to="/upload" aria-label={label} className="min-w-0 text-primary underline">
          {label}
        </Link>
        <Link to="/uploads" className="shrink-0 text-primary underline">
          {t('uploadIndicator.myUploads')}
        </Link>
        {uploading > 0 && (
          <>
            <progress
              max={100}
              value={percent}
              aria-label={t('uploadIndicator.uploadProgress2')}
              className="w-24 shrink-0"
            />
            <span className="sr-only" role="status">
              {t('uploadIndicator.percentage', {
                value: formatNumber(Math.floor(percent / 10) * 10),
              })}
            </span>
          </>
        )}
      </div>
    </aside>
  )
}
