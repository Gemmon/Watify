import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useId, useState, type SyntheticEvent } from 'react'
import {
  acceptTerms,
  blockUser,
  createComment,
  createReport,
  currentTerms,
  deleteComment,
  editComment,
  listComments,
  type Comment,
  type ReportReason,
} from '../api/generated'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'
import { FormError } from './form'
import { Button } from './ui/button'
import { Label } from './ui/label'

const PAGE_SIZE = 20
/** Mirrors the API limit (`MAX_BODY_LENGTH`). */
const MAX_LENGTH = 2000

function isTermsProblem(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    'type' in error &&
    typeof error.type === 'string' &&
    error.type.endsWith('/terms-not-accepted')
  )
}

/** Comments on a track with one level of replies. Text only: bodies are never rendered as HTML. */
export function Comments({ trackId, ownerId }: { trackId: string; ownerId: string }) {
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  const comments = useInfiniteQuery({
    queryKey: ['comments', trackId],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listComments({
          path: { track_id: trackId },
          query: { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const threads = comments.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <section aria-labelledby="comments-heading" className="mt-10">
      <h2 id="comments-heading" className="text-xl font-semibold">
        Comments
      </h2>
      {signedIn ? (
        <CommentForm trackId={trackId} label="Add a comment" submitLabel="Post comment" />
      ) : (
        <p className="mt-2 text-sm text-muted-foreground">
          <Link to="/login" className="underline underline-offset-4">
            Sign in
          </Link>{' '}
          to comment.
        </p>
      )}
      {comments.isPending ? (
        <p className="mt-4" role="status">
          Loading comments…
        </p>
      ) : comments.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(comments.error)}
        </p>
      ) : threads.length === 0 ? (
        <p className="mt-4">No comments yet.</p>
      ) : (
        <ul className="mt-4 divide-y divide-border" aria-label="Comments">
          {threads.map((thread) => (
            <li key={thread.id} className="py-3">
              <CommentItem comment={thread} trackId={trackId} ownerId={ownerId} me={me} />
              {thread.replies.length > 0 && (
                <ul
                  className="mt-3 space-y-3 border-l border-border pl-4"
                  aria-label={`Replies to ${thread.author_display_name}`}
                >
                  {thread.replies.map((reply) => (
                    <li key={reply.id}>
                      <CommentItem comment={reply} trackId={trackId} ownerId={ownerId} me={me} />
                    </li>
                  ))}
                </ul>
              )}
            </li>
          ))}
        </ul>
      )}
      {comments.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={comments.isFetchingNextPage}
          onClick={() => {
            void comments.fetchNextPage()
          }}
        >
          {comments.isFetchingNextPage ? 'Loading…' : 'Show more comments'}
        </Button>
      )}
    </section>
  )
}

/** The text box for a new comment, a reply or an edit. */
function CommentForm({
  trackId,
  label,
  submitLabel,
  parentId,
  initialBody = '',
  commentId,
  onDone,
}: {
  trackId: string
  label: string
  submitLabel: string
  parentId?: string
  initialBody?: string
  /** Set when editing that comment. */
  commentId?: string
  onDone?: () => void
}) {
  const id = useId()
  const queryClient = useQueryClient()
  const [body, setBody] = useState(initialBody)
  const [termsAccepted, setTermsAccepted] = useState(false)

  const save = useMutation({
    mutationFn: async () =>
      commentId
        ? (
            await editComment({
              path: { comment_id: commentId },
              body: { body },
              throwOnError: true,
            })
          ).data
        : (
            await createComment({
              path: { track_id: trackId },
              body: { body, ...(parentId ? { parent_id: parentId } : {}) },
              throwOnError: true,
            })
          ).data,
    onSuccess: async () => {
      setBody('')
      await queryClient.invalidateQueries({ queryKey: ['comments', trackId] })
      onDone?.()
    },
  })
  const accept = useMutation({
    mutationFn: async () => {
      const terms = (await currentTerms({ throwOnError: true })).data
      await acceptTerms({ body: { terms_version: terms.version }, throwOnError: true })
    },
    onSuccess: () => {
      setTermsAccepted(true)
      save.reset()
    },
  })

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    if (body.trim()) save.mutate()
  }

  const needsTerms = save.isError && isTermsProblem(save.error)
  return (
    <form onSubmit={submit} className="mt-3 space-y-2">
      <Label htmlFor={id}>{label}</Label>
      <textarea
        id={id}
        value={body}
        maxLength={MAX_LENGTH}
        rows={3}
        required
        onChange={(event) => {
          setBody(event.target.value)
        }}
        className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
      />
      {needsTerms ? (
        <div role="alert" className="rounded-md border border-danger px-3 py-2 text-sm">
          <p className="text-danger">Accept the current terms of use before posting.</p>
          <Button
            type="button"
            variant="outline"
            className="mt-2"
            disabled={accept.isPending}
            onClick={() => {
              accept.mutate()
            }}
          >
            Accept the terms
          </Button>
          {accept.isError && <p className="mt-2 text-danger">{problemMessage(accept.error)}</p>}
        </div>
      ) : (
        <FormError message={save.isError ? problemMessage(save.error) : null} />
      )}
      {termsAccepted && !save.isError && (
        <p role="status" className="text-sm text-muted-foreground">
          Terms accepted. You can post now.
        </p>
      )}
      <div className="flex items-center gap-2">
        <Button type="submit" disabled={save.isPending || !body.trim()}>
          {save.isPending ? 'Sending…' : submitLabel}
        </Button>
        {onDone && (
          <Button type="button" variant="outline" onClick={onDone}>
            Cancel
          </Button>
        )}
        <span className="ml-auto text-xs text-muted-foreground" aria-hidden="true">
          {body.length}/{MAX_LENGTH}
        </span>
      </div>
    </form>
  )
}

type Panel = 'reply' | 'edit' | 'delete' | 'report' | 'block' | null

function CommentItem({
  comment,
  trackId,
  ownerId,
  me,
}: {
  comment: Comment
  trackId: string
  ownerId: string
  me: string | null
}) {
  const [panel, setPanel] = useState<Panel>(null)
  const mine = me !== null && me === comment.author_id
  const canDelete = mine || (me !== null && me === ownerId)
  const canReply = me !== null && comment.parent_id === null && !comment.removed
  const close = () => {
    setPanel(null)
  }
  const toggle = (next: Exclude<Panel, null>) => () => {
    setPanel((current) => (current === next ? null : next))
  }
  const name = comment.author_display_name

  return (
    <article aria-label={`Comment by ${name}`}>
      <header className="flex flex-wrap items-baseline gap-x-2 text-sm">
        <strong>{name}</strong>
        <time dateTime={comment.created_at} className="text-muted-foreground">
          {new Date(comment.created_at).toLocaleString()}
        </time>
        {comment.edited_at && <span className="text-muted-foreground">(edited)</span>}
      </header>
      {panel === 'edit' ? (
        <CommentForm
          trackId={trackId}
          label="Edit your comment"
          submitLabel="Save"
          initialBody={comment.body}
          commentId={comment.id}
          onDone={close}
        />
      ) : (
        <p className="mt-1 break-words whitespace-pre-line">{comment.body}</p>
      )}
      {comment.removed && (
        <p className="mt-1 text-sm text-danger" role="note">
          A moderator removed this comment. Only you can see it.
        </p>
      )}
      {me !== null && (
        <div className="mt-1 flex flex-wrap gap-x-4 text-sm">
          {canReply && <LinkButton onClick={toggle('reply')}>Reply</LinkButton>}
          {mine && !comment.removed && <LinkButton onClick={toggle('edit')}>Edit</LinkButton>}
          {canDelete && <LinkButton onClick={toggle('delete')}>Delete</LinkButton>}
          {!mine && <LinkButton onClick={toggle('report')}>Report</LinkButton>}
          {!mine && <LinkButton onClick={toggle('block')}>Block {name}</LinkButton>}
        </div>
      )}
      {panel === 'reply' && (
        <CommentForm
          trackId={trackId}
          label={`Reply to ${name}`}
          submitLabel="Post reply"
          parentId={comment.id}
          onDone={close}
        />
      )}
      {panel === 'delete' && <DeletePanel comment={comment} trackId={trackId} onDone={close} />}
      {panel === 'report' && <ReportPanel comment={comment} onDone={close} />}
      {panel === 'block' && <BlockPanel comment={comment} trackId={trackId} onDone={close} />}
    </article>
  )
}

function LinkButton({ onClick, children }: { onClick: () => void; children: React.ReactNode }) {
  return (
    <Button type="button" variant="link" className="h-auto py-0" onClick={onClick}>
      {children}
    </Button>
  )
}

function DeletePanel({
  comment,
  trackId,
  onDone,
}: {
  comment: Comment
  trackId: string
  onDone: () => void
}) {
  const queryClient = useQueryClient()
  const remove = useMutation({
    mutationFn: async () => deleteComment({ path: { comment_id: comment.id }, throwOnError: true }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['comments', trackId] })
      onDone()
    },
  })
  return (
    <div
      className="mt-2 space-y-2 rounded-md border border-border p-3 text-sm"
      role="group"
      aria-label="Confirm delete"
    >
      <p>
        Delete this comment{comment.parent_id === null ? ' and its replies' : ''}? This cannot be
        undone.
      </p>
      <FormError message={remove.isError ? problemMessage(remove.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          disabled={remove.isPending}
          onClick={() => {
            remove.mutate()
          }}
        >
          Delete
        </Button>
        <Button type="button" variant="outline" onClick={onDone}>
          Cancel
        </Button>
      </div>
    </div>
  )
}

const REASONS: { value: ReportReason; label: string }[] = [
  { value: 'abuse', label: 'Abuse or harassment' },
  { value: 'spam', label: 'Spam' },
  { value: 'other', label: 'Something else' },
]

function ReportPanel({ comment, onDone }: { comment: Comment; onDone: () => void }) {
  const id = useId()
  const [reason, setReason] = useState<ReportReason>('abuse')
  const [details, setDetails] = useState('')
  const report = useMutation({
    mutationFn: async () =>
      createReport({
        body: {
          target_type: 'comment',
          target_id: comment.id,
          reason,
          details: details.trim() || null,
        },
        throwOnError: true,
      }),
  })
  if (report.isSuccess) {
    return (
      <p role="status" className="mt-2 text-sm">
        Thanks. A moderator will look at this comment.{' '}
        <Button type="button" variant="link" className="h-auto py-0" onClick={onDone}>
          Close
        </Button>
      </p>
    )
  }
  return (
    <form
      className="mt-2 space-y-2 rounded-md border border-border p-3 text-sm"
      aria-label="Report this comment"
      onSubmit={(event) => {
        event.preventDefault()
        report.mutate()
      }}
    >
      <Label htmlFor={`${id}-reason`}>Why are you reporting it?</Label>
      <select
        id={`${id}-reason`}
        value={reason}
        onChange={(event) => {
          setReason(event.target.value as ReportReason)
        }}
        className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
      >
        {REASONS.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
      <Label htmlFor={`${id}-details`}>Details (optional)</Label>
      <textarea
        id={`${id}-details`}
        value={details}
        maxLength={2000}
        rows={2}
        onChange={(event) => {
          setDetails(event.target.value)
        }}
        className="block w-full rounded-md border border-border bg-background px-3 py-2 text-sm focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary"
      />
      <FormError message={report.isError ? problemMessage(report.error) : null} />
      <div className="flex gap-2">
        <Button type="submit" disabled={report.isPending}>
          Send report
        </Button>
        <Button type="button" variant="outline" onClick={onDone}>
          Cancel
        </Button>
      </div>
    </form>
  )
}

function BlockPanel({
  comment,
  trackId,
  onDone,
}: {
  comment: Comment
  trackId: string
  onDone: () => void
}) {
  const queryClient = useQueryClient()
  const block = useMutation({
    mutationFn: async () => blockUser({ path: { user_id: comment.author_id }, throwOnError: true }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['comments', trackId] })
      onDone()
    },
  })
  return (
    <div
      className="mt-2 space-y-2 rounded-md border border-border p-3 text-sm"
      role="group"
      aria-label="Confirm block"
    >
      <p>
        Block {comment.author_display_name}? You will not see each other&apos;s comments, and any
        follows between you end.
      </p>
      <FormError message={block.isError ? problemMessage(block.error) : null} />
      <div className="flex gap-2">
        <Button
          type="button"
          disabled={block.isPending}
          onClick={() => {
            block.mutate()
          }}
        >
          Block
        </Button>
        <Button type="button" variant="outline" onClick={onDone}>
          Cancel
        </Button>
      </div>
    </div>
  )
}
