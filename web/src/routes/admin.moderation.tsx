import { dateTimeOptions, formatDate } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useId, useState } from 'react'
import { listModerationQueue, type QueueItem } from '../api/generated'
import { actionsFor, type ActionSpec } from '../admin/actions'
import { AdminPage } from '../admin/AdminPage'
import { requireAdminSignIn } from '../admin/guard'
import { ConfirmAction } from '../admin/ConfirmAction'
import { Button } from '../components/ui/button'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { trackStatusLabel } from '../upload/my-uploads'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/admin/moderation')({
  beforeLoad: requireAdminSignIn,
  component: ModerationPage,
})

const PAGE_SIZE = 20

function ModerationPage() {
  const { t } = useTranslation()
  return (
    <>
      <h1 className="text-3xl font-bold">{t('adminModeration.moderation')}</h1>
      <AdminPage>
        {() => (
          <>
            <Link to="/admin/users" className="mt-4 inline-block text-primary underline">
              {t('adminModeration.userDirectory')}
            </Link>
            <Queue />
          </>
        )}
      </AdminPage>
    </>
  )
}

function Queue() {
  const { t } = useTranslation()
  const [state, setState] = useState<'open' | 'resolved'>('open')
  const stateId = useId()
  const queue = useInfiniteQuery({
    queryKey: ['moderation', state],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listModerationQueue({
          query: { state, limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const items = queue.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <>
      <div className="mt-4">
        <Label htmlFor={stateId}>{t('adminModeration.show')}</Label>
        <Select
          id={stateId}
          value={state}
          onChange={(event) => {
            setState(event.target.value as 'open' | 'resolved')
          }}
          className="w-auto"
        >
          <option value="open">{t('adminModeration.openReportsAndHeldTracks')}</option>
          <option value="resolved">{t('adminModeration.resolvedReports')}</option>
        </Select>
      </div>
      {queue.isPending ? (
        <p className="mt-4" role="status">
          {t('adminModeration.loadingTheQueue')}
        </p>
      ) : queue.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(queue.error)}
        </p>
      ) : items.length === 0 ? (
        <p className="mt-4">{t('adminModeration.theQueueIsEmpty')}</p>
      ) : (
        <ul className="mt-4 space-y-4" aria-label={t('adminModeration.moderationQueue')}>
          {items.map((item) => (
            <li key={`${item.kind}:${item.id}`}>
              <QueueCard item={item} resolved={state === 'resolved'} />
            </li>
          ))}
        </ul>
      )}
      {queue.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={queue.isFetchingNextPage}
          onClick={() => {
            void queue.fetchNextPage()
          }}
        >
          {queue.isFetchingNextPage ? t('common.loading') : t('common.showMore')}
        </Button>
      )}
    </>
  )
}

function QueueCard({ item, resolved }: { item: QueueItem; resolved: boolean }) {
  const { t } = useTranslation()
  const [pending, setPending] = useState<ActionSpec | null>(null)
  const label = item.target_label ?? t('adminModeration.gone')
  const heading =
    item.kind === 'held_track'
      ? t('adminModeration.heldTrack', { value: label })
      : t('adminModeration.reportOn', { value: t('moderation.' + item.target_type), value2: label })
  return (
    <article
      aria-label={heading}
      className="rounded-2xl border border-border bg-surface p-4 text-sm"
    >
      <h2 className="text-base font-semibold">{heading}</h2>
      <dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1">
        <dt className="text-muted-foreground">{t('adminModeration.state')}</dt>
        <dd>
          {item.target_type === 'track' && item.target_state
            ? trackStatusLabel(item.target_state)
            : t('moderation.' + (item.target_state ?? 'gone'), {
                defaultValue: item.target_state ?? '',
              })}
        </dd>
        {item.reason && (
          <>
            <dt className="text-muted-foreground">{t('adminModeration.reason')}</dt>
            <dd>{t('moderation.' + item.reason)}</dd>
          </>
        )}
        {item.details && (
          <>
            <dt className="text-muted-foreground">{t('common.details')}</dt>
            <dd className="break-words whitespace-pre-line">{item.details}</dd>
          </>
        )}
        <dt className="text-muted-foreground">
          {item.kind === 'held_track' ? t('adminModeration.held') : t('adminModeration.reported')}
        </dt>
        <dd>
          <time dateTime={item.created_at}>{formatDate(item.created_at, dateTimeOptions)}</time>
        </dd>
        {item.hold_reason && (
          <>
            <dt className="text-muted-foreground">{t('adminModeration.heldBecause')}</dt>
            <dd>{t('moderation.' + item.hold_reason, { defaultValue: item.hold_reason })}</dd>
          </>
        )}
        {item.matched_track_id && (
          <>
            <dt className="text-muted-foreground">{t('adminModeration.duplicateOf')}</dt>
            <dd>
              <Link
                to="/tracks/$trackId"
                params={{ trackId: item.matched_track_id }}
                className="text-primary underline"
              >
                {t('adminModeration.theMatchedTrack')}
              </Link>{' '}
              <span className="text-muted-foreground">({item.matched_track_id})</span>
            </dd>
          </>
        )}
      </dl>
      {item.target_owner_id && (
        <Link
          to="/admin/users/$userId"
          params={{ userId: item.target_owner_id }}
          className="mt-3 inline-block text-primary underline"
        >
          {t('adminModeration.manageUser')}
        </Link>
      )}
      {!resolved || item.target_state !== null ? (
        <div
          className="mt-3 flex flex-wrap gap-2"
          role="group"
          aria-label={t('adminModeration.actions')}
        >
          {actionsFor(item).map((spec) => (
            <Button
              key={spec.key}
              type="button"
              variant="outline"
              onClick={() => {
                setPending(spec)
              }}
            >
              {spec.label}
            </Button>
          ))}
        </div>
      ) : null}
      {pending && (
        <ConfirmAction
          spec={pending}
          {...(item.kind === 'report' &&
          pending.targetType === item.target_type &&
          pending.targetId === item.target_id
            ? { reportId: item.id }
            : {})}
          onClose={() => {
            setPending(null)
          }}
        />
      )}
    </article>
  )
}
