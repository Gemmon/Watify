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
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/admin/moderation')({
  beforeLoad: requireAdminSignIn,
  component: ModerationPage,
})

const PAGE_SIZE = 20

function ModerationPage() {
  return (
    <>
      <h1 className="text-3xl font-bold">Moderation</h1>
      <AdminPage>
        {() => (
          <>
            <Link to="/admin/users" className="mt-4 inline-block text-primary underline">
              User directory
            </Link>
            <Queue />
          </>
        )}
      </AdminPage>
    </>
  )
}

function Queue() {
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
        <Label htmlFor={stateId}>Show</Label>
        <Select
          id={stateId}
          value={state}
          onChange={(event) => {
            setState(event.target.value as 'open' | 'resolved')
          }}
          className="w-auto"
        >
          <option value="open">Open reports and held tracks</option>
          <option value="resolved">Resolved reports</option>
        </Select>
      </div>
      {queue.isPending ? (
        <p className="mt-4" role="status">
          Loading the queue…
        </p>
      ) : queue.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(queue.error)}
        </p>
      ) : items.length === 0 ? (
        <p className="mt-4">The queue is empty.</p>
      ) : (
        <ul className="mt-4 space-y-4" aria-label="Moderation queue">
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
          {queue.isFetchingNextPage ? 'Loading…' : 'Show more'}
        </Button>
      )}
    </>
  )
}

function QueueCard({ item, resolved }: { item: QueueItem; resolved: boolean }) {
  const [pending, setPending] = useState<ActionSpec | null>(null)
  const label = item.target_label ?? '(gone)'
  const heading =
    item.kind === 'held_track' ? `Held track: ${label}` : `Report on ${item.target_type}: ${label}`
  return (
    <article
      aria-label={heading}
      className="rounded-2xl border border-border bg-surface p-4 text-sm"
    >
      <h2 className="text-base font-semibold">{heading}</h2>
      <dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1">
        <dt className="text-muted-foreground">State</dt>
        <dd>{item.target_state ?? 'gone'}</dd>
        {item.reason && (
          <>
            <dt className="text-muted-foreground">Reason</dt>
            <dd>{item.reason}</dd>
          </>
        )}
        {item.details && (
          <>
            <dt className="text-muted-foreground">Details</dt>
            <dd className="break-words whitespace-pre-line">{item.details}</dd>
          </>
        )}
        <dt className="text-muted-foreground">
          {item.kind === 'held_track' ? 'Held' : 'Reported'}
        </dt>
        <dd>
          <time dateTime={item.created_at}>{new Date(item.created_at).toLocaleString()}</time>
        </dd>
        {item.hold_reason && (
          <>
            <dt className="text-muted-foreground">Held because</dt>
            <dd>{item.hold_reason}</dd>
          </>
        )}
        {item.matched_track_id && (
          <>
            <dt className="text-muted-foreground">Duplicate of</dt>
            <dd>
              <Link
                to="/tracks/$trackId"
                params={{ trackId: item.matched_track_id }}
                className="text-primary underline"
              >
                the matched track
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
          Manage user
        </Link>
      )}
      {!resolved || item.target_state !== null ? (
        <div className="mt-3 flex flex-wrap gap-2" role="group" aria-label="Actions">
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
