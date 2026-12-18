import { useTranslation } from 'react-i18next'
import { translate } from '../i18n'
import { useMutation } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { createReport, type ReportReason, type TargetType } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { IconButton } from '../components/ui/icon-button'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { Textarea } from '../components/ui/textarea'
import { problemMessage } from '../lib/problem'

function reasonsFor(type: TargetType): { value: ReportReason; label: string }[] {
  const copyright = {
    value: 'copyright',
    label: translate('reportDialog.copyrightInfringement'),
  } as const
  return [
    { value: 'abuse', label: translate('reportDialog.abuseOrHarassment') },
    { value: 'spam', label: translate('reportDialog.spam') },
    ...(type === 'track' || type === 'playlist' ? [copyright] : []),
    { value: 'other', label: translate('reportDialog.somethingElse') },
  ]
}

/**
 * Report a track, comment, playlist or profile (D-029, D-043). A reusable modal: a page
 * mounts it while it is open and unmounts it in `onClose`.
 */
export function ReportDialog({
  targetType,
  targetId,
  onClose,
}: {
  targetType: TargetType
  targetId: string
  onClose: () => void
}) {
  const { t } = useTranslation()
  const id = useId()
  const [reason, setReason] = useState<ReportReason>('abuse')
  const [details, setDetails] = useState('')
  const kind = t('moderation.' + (targetType === 'user' ? 'profile' : targetType))
  const report = useMutation({
    mutationFn: async () =>
      createReport({
        body: {
          target_type: targetType,
          target_id: targetId,
          reason,
          details: details.trim() || null,
        },
        throwOnError: true,
      }),
  })

  if (report.isSuccess) {
    return (
      <Dialog title={t('reportDialog.reportSent')} onClose={onClose}>
        <p role="status">{t('reportDialog.thanks', { value: kind })}</p>
        <Button type="button" onClick={onClose}>
          {t('common.close')}
        </Button>
      </Dialog>
    )
  }
  return (
    <Dialog title={t('reportDialog.reportThis', { value: kind })} onClose={onClose}>
      <form
        className="space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          report.mutate()
        }}
      >
        <div>
          <Label htmlFor={`${id}-reason`}>{t('reportDialog.whyAreYouReportingIt')}</Label>
          <Select
            id={`${id}-reason`}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value as ReportReason)
            }}
          >
            {reasonsFor(targetType).map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </Select>
        </div>
        <div>
          <Label htmlFor={`${id}-details`}>{t('reportDialog.detailsOptional')}</Label>
          <Textarea
            id={`${id}-details`}
            value={details}
            maxLength={2000}
            rows={3}
            onChange={(event) => {
              setDetails(event.target.value)
            }}
          />
        </div>
        <FormError message={report.isError ? problemMessage(report.error) : null} />
        <div className="flex gap-2">
          <Button type="submit" disabled={report.isPending}>
            {t('reportDialog.sendReport')}
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            {t('common.cancel')}
          </Button>
        </div>
      </form>
    </Dialog>
  )
}

/** A "Report" button that owns its dialog: drop it next to any track, comment, playlist or profile. */
export function ReportButton({
  targetType,
  targetId,
}: {
  targetType: TargetType
  targetId: string
}) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  return (
    <>
      <IconButton
        icon="report"
        label={t('common.report')}
        aria-haspopup="dialog"
        onClick={() => {
          setOpen(true)
        }}
      />
      {open && (
        <ReportDialog
          targetType={targetType}
          targetId={targetId}
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}
