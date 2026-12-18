import { useTranslation } from 'react-i18next'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useId, useState, type SubmitEvent } from 'react'
import { applyModerationAction, setAdminUserRole } from '../api/generated'
import { Field, FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { Label } from '../components/ui/label'
import { Textarea } from '../components/ui/textarea'
import { problemMessage } from '../lib/problem'
import type { ActionSpec } from './actions'

type RoleAction = {
  role: 'user' | 'admin'
  targetId: string
  label: string
  question: string
}

export function ConfirmAction({
  spec,
  reportId,
  onClose,
}: {
  spec: ActionSpec | RoleAction
  reportId?: string
  onClose: () => void
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const noteId = useId()
  const reasonId = useId()
  const [note, setNote] = useState('')
  const [reason, setReason] = useState('')
  const [days, setDays] = useState('7')
  const suspension = 'action' in spec && spec.action === 'suspend'
  const hasReason = 'action' in spec && (spec.action === 'ban' || suspension)
  const act = useMutation({
    mutationFn: async () => {
      if ('role' in spec) {
        await setAdminUserRole({
          path: { user_id: spec.targetId },
          body: { role: spec.role },
          throwOnError: true,
        })
      } else {
        const relatedReport = reportId ? { report_id: reportId } : {}
        await applyModerationAction({
          path: { target_id: spec.targetId },
          body: {
            target_type: spec.targetType,
            action: spec.action,
            note: note.trim() || null,
            ...relatedReport,
            ...(hasReason ? { reason_for_user: reason.trim() || null } : {}),
            ...(suspension ? { days: Number(days) } : {}),
          },
          throwOnError: true,
        })
      }
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['admin-users'] }),
        queryClient.invalidateQueries({ queryKey: ['moderation'] }),
      ])
      onClose()
    },
  })

  function submit(event: SubmitEvent) {
    event.preventDefault()
    act.mutate()
  }

  return (
    <Dialog title={t('confirmAction.confirmTitle', { value: spec.label })} onClose={onClose}>
      <form className="space-y-3" onSubmit={submit}>
        <p>{spec.question}</p>
        {suspension && (
          <>
            <Field
              label={t('confirmAction.days')}
              type="number"
              step={1}
              min={1}
              max={365}
              required
              value={days}
              onChange={(event) => {
                setDays(event.target.value)
              }}
            />
            <p className="text-muted-foreground">{t('confirmAction.theAccountCanSignInWhenThe')}</p>
          </>
        )}
        {hasReason && (
          <div>
            <Label htmlFor={reasonId}>{t('confirmAction.reasonShownAtLogInOptional')}</Label>
            <Textarea
              id={reasonId}
              value={reason}
              maxLength={500}
              rows={2}
              onChange={(event) => {
                setReason(event.target.value)
              }}
            />
          </div>
        )}
        {'action' in spec && (
          <div>
            <Label htmlFor={noteId}>{t('confirmAction.noteForTheLogOptional')}</Label>
            <Textarea
              id={noteId}
              value={note}
              maxLength={1000}
              rows={2}
              onChange={(event) => {
                setNote(event.target.value)
              }}
            />
          </div>
        )}
        <FormError message={act.isError ? problemMessage(act.error) : null} />
        <div className="flex flex-wrap gap-2">
          <Button type="submit" disabled={act.isPending}>
            {act.isPending
              ? t('confirmAction.working')
              : t('confirmAction.confirmAction', { value: spec.label.toLowerCase() })}
          </Button>
          <Button type="button" variant="outline" onClick={onClose} disabled={act.isPending}>
            {t('common.cancel')}
          </Button>
        </div>
      </form>
    </Dialog>
  )
}
