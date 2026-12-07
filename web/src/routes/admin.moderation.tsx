import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useId, useState } from 'react'
import { applyModerationAction, listModerationQueue, type QueueItem } from '../api/generated'
import { actionsFor, type ActionSpec } from '../admin/actions'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { Dialog } from '../components/ui/dialog'
import { Label } from '../components/ui/label'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/admin/moderation')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: ModerationPage,
})

const PAGE_SIZE = 20

function ModerationPage() {
  const me = useMe()
  return (
    <>
      <h1 className="text-2xl font-semibold">Moderation</h1>
      {me.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : me.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(me.error)}
        </p>
      ) : me.data.role !== 'admin' ? (
        <p className="mt-4" role="alert">
          Only moderators can open this page.
        </p>
      ) : (
        <Queue />
      )}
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
        <select
          id={stateId}
          value={state}
          onChange={(event) => {
            setState(event.target.value as 'open' | 'resolved')
          }}
          className="block rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
        >
          <option value="open">Open reports and held tracks</option>
          <option value="resolved">Resolved reports</option>
        </select>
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
    <article aria-label={heading} className="rounded-md border border-border p-4 text-sm">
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
          reportId={item.kind === 'report' ? item.id : null}
          onClose={() => {
            setPending(null)
          }}
        />
      )}
    </article>
  )
}

/** The confirmation every action needs: it names the action and the target, and takes a note. */
function ConfirmAction({
  spec,
  reportId,
  onClose,
}: {
  spec: ActionSpec
  reportId: string | null
  onClose: () => void
}) {
  const queryClient = useQueryClient()
  const noteId = useId()
  const [note, setNote] = useState('')
  const act = useMutation({
    mutationFn: async () =>
      applyModerationAction({
        path: { target_id: spec.targetId },
        body: {
          target_type: spec.targetType,
          action: spec.action,
          note: note.trim() || null,
          report_id: reportId,
        },
        throwOnError: true,
      }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['moderation'] })
      onClose()
    },
  })
  return (
    <Dialog title={`Confirm: ${spec.label}`} onClose={onClose}>
      <p>{spec.question}</p>
      <div>
        <Label htmlFor={noteId}>Note for the log (optional)</Label>
        <textarea
          id={noteId}
          value={note}
          maxLength={1000}
          rows={2}
          onChange={(event) => {
            setNote(event.target.value)
          }}
          className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
        />
      </div>
      <FormError message={act.isError ? problemMessage(act.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          disabled={act.isPending}
          onClick={() => {
            act.mutate()
          }}
        >
          {act.isPending ? 'Working…' : `Confirm ${spec.label.toLowerCase()}`}
        </Button>
        <Button type="button" variant="outline" onClick={onClose}>
          Cancel
        </Button>
      </div>
    </Dialog>
  )
}
