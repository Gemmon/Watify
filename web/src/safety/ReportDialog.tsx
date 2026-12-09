import { useMutation } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { createReport, type ReportReason, type TargetType } from '../api/generated'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { Label } from '../components/ui/label'
import { problemMessage } from '../lib/problem'

const KIND_NAME: Record<TargetType, string> = {
  track: 'track',
  comment: 'comment',
  playlist: 'playlist',
  user: 'profile',
}

const FIELD =
  'block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary'

function reasonsFor(type: TargetType): { value: ReportReason; label: string }[] {
  const copyright = { value: 'copyright', label: 'Copyright infringement' } as const
  return [
    { value: 'abuse', label: 'Abuse or harassment' },
    { value: 'spam', label: 'Spam' },
    ...(type === 'track' || type === 'playlist' ? [copyright] : []),
    { value: 'other', label: 'Something else' },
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
  const id = useId()
  const [reason, setReason] = useState<ReportReason>('abuse')
  const [details, setDetails] = useState('')
  const kind = KIND_NAME[targetType]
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
      <Dialog title="Report sent" onClose={onClose}>
        <p role="status">Thanks. A moderator will look at this {kind}.</p>
        <Button type="button" onClick={onClose}>
          Close
        </Button>
      </Dialog>
    )
  }
  return (
    <Dialog title={`Report this ${kind}`} onClose={onClose}>
      <form
        className="space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          report.mutate()
        }}
      >
        <div>
          <Label htmlFor={`${id}-reason`}>Why are you reporting it?</Label>
          <select
            id={`${id}-reason`}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value as ReportReason)
            }}
            className={FIELD}
          >
            {reasonsFor(targetType).map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>
        <div>
          <Label htmlFor={`${id}-details`}>Details (optional)</Label>
          <textarea
            id={`${id}-details`}
            value={details}
            maxLength={2000}
            rows={3}
            onChange={(event) => {
              setDetails(event.target.value)
            }}
            className={FIELD}
          />
        </div>
        <FormError message={report.isError ? problemMessage(report.error) : null} />
        <div className="flex gap-2">
          <Button type="submit" disabled={report.isPending}>
            Send report
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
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
  className,
}: {
  targetType: TargetType
  targetId: string
  className?: string
}) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button
        type="button"
        variant="link"
        className={className ?? 'h-auto py-0'}
        onClick={() => {
          setOpen(true)
        }}
      >
        Report
      </Button>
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
