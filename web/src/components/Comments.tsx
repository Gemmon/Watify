import { dateTimeOptions, formatDate } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useId, useState, type SyntheticEvent } from 'react'
import {
  acceptTerms,
  createComment,
  currentTerms,
  deleteComment,
  editComment,
  listComments,
  type Comment,
} from '../api/generated'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'
import { BlockDialog } from '../safety/BlockDialog'
import { ReportDialog } from '../safety/ReportDialog'
import { FormError } from './form'
import type { IconName } from './icons'
import { Button } from './ui/button'
import { IconButton } from './ui/icon-button'
import { Label } from './ui/label'
import { Textarea } from './ui/textarea'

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
  const { t } = useTranslation()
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
    <section
      aria-labelledby="comments-heading"
      className="mt-10 rounded-2xl border border-border bg-surface p-5 sm:p-6"
    >
      <h2 id="comments-heading" className="text-xl font-semibold">
        {t('comments.comments')}
      </h2>
      {signedIn ? (
        <CommentForm
          trackId={trackId}
          label={t('comments.addAComment')}
          submitLabel={t('comments.post')}
        />
      ) : (
        <p className="mt-2 text-sm text-muted-foreground">
          <Link to="/login" className="underline underline-offset-4">
            {t('common.signIn')}
          </Link>{' '}
          {t('comments.toComment')}
        </p>
      )}
      {comments.isPending ? (
        <p className="mt-4" role="status">
          {t('comments.loadingComments')}
        </p>
      ) : comments.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(comments.error)}
        </p>
      ) : threads.length === 0 ? (
        <p className="mt-4">{t('comments.noCommentsYet')}</p>
      ) : (
        <ul className="mt-4 divide-y divide-border" aria-label={t('comments.comments')}>
          {threads.map((thread) => (
            <li key={thread.id} className="py-3">
              <CommentItem comment={thread} trackId={trackId} ownerId={ownerId} me={me} />
              {thread.replies.length > 0 && (
                <ul
                  className="mt-3 space-y-3 border-l border-border pl-4"
                  aria-label={t('comments.repliesTo', { value: thread.author_display_name })}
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
          {comments.isFetchingNextPage ? t('common.loading') : t('comments.showMoreComments')}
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
  const { t } = useTranslation()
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
      <Textarea
        id={id}
        value={body}
        maxLength={MAX_LENGTH}
        rows={3}
        required
        onChange={(event) => {
          setBody(event.target.value)
        }}
      />
      {needsTerms ? (
        <div role="alert" className="rounded-xl border border-danger px-3 py-2 text-sm">
          <p className="text-danger">{t('comments.acceptTheCurrentTermsOfUseBefore')}</p>
          <Button
            type="button"
            variant="outline"
            className="mt-2"
            disabled={accept.isPending}
            onClick={() => {
              accept.mutate()
            }}
          >
            {t('comments.acceptTheTerms')}
          </Button>
          {accept.isError && <p className="mt-2 text-danger">{problemMessage(accept.error)}</p>}
        </div>
      ) : (
        <FormError message={save.isError ? problemMessage(save.error) : null} />
      )}
      {termsAccepted && !save.isError && (
        <p role="status" className="text-sm text-muted-foreground">
          {t('comments.termsAcceptedYouCanPostNow')}
        </p>
      )}
      <div className="flex items-center gap-2">
        <IconButton
          type="submit"
          variant="primary"
          icon={commentId ? 'check' : 'send'}
          label={save.isPending ? t('common.sending') : submitLabel}
          disabled={save.isPending || !body.trim()}
        />
        {onDone && <IconButton icon="close" label={t('common.cancel')} onClick={onDone} />}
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
  const { t } = useTranslation()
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
    <article aria-label={t('comments.commentBy', { value: name })}>
      <header className="flex flex-wrap items-baseline gap-x-2 text-sm">
        <strong>{name}</strong>
        <time dateTime={comment.created_at} className="text-muted-foreground">
          {formatDate(comment.created_at, dateTimeOptions)}
        </time>
        {comment.edited_at && <span className="text-muted-foreground">{t('comments.edited')}</span>}
      </header>
      {panel === 'edit' ? (
        <CommentForm
          trackId={trackId}
          label={t('comments.editYourComment')}
          submitLabel={t('comments.save')}
          initialBody={comment.body}
          commentId={comment.id}
          onDone={close}
        />
      ) : (
        <p className="mt-1 break-words whitespace-pre-line">{comment.body}</p>
      )}
      {comment.removed && (
        <p className="mt-1 text-sm text-danger" role="note">
          {t('comments.aModeratorRemovedThisCommentOnlyYou')}
        </p>
      )}
      {me !== null && (
        <div className="mt-1 -ml-2 flex flex-wrap gap-1">
          {canReply && (
            <ItemButton icon="reply" label={t('comments.reply')} onClick={toggle('reply')} />
          )}
          {mine && !comment.removed && (
            <ItemButton icon="edit" label={t('common.edit')} onClick={toggle('edit')} />
          )}
          {canDelete && (
            <ItemButton icon="remove" label={t('common.delete')} onClick={toggle('delete')} />
          )}
          {!mine && (
            <ItemButton icon="report" label={t('common.report')} onClick={toggle('report')} />
          )}
          {!mine && (
            <ItemButton
              icon="block"
              label={t('comments.block', { value: name })}
              onClick={toggle('block')}
            />
          )}
        </div>
      )}
      {panel === 'reply' && (
        <CommentForm
          trackId={trackId}
          label={t('comments.replyTo', { value: name })}
          submitLabel={t('comments.postReply')}
          parentId={comment.id}
          onDone={close}
        />
      )}
      {panel === 'delete' && <DeletePanel comment={comment} trackId={trackId} onDone={close} />}
      {panel === 'report' && (
        <ReportDialog targetType="comment" targetId={comment.id} onClose={close} />
      )}
      {panel === 'block' && (
        <BlockDialog userId={comment.author_id} displayName={name} onClose={close} />
      )}
    </article>
  )
}

function ItemButton(props: { icon: IconName; label: string; onClick: () => void }) {
  return <IconButton variant="ghost" className="size-8" iconClassName="size-4" {...props} />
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
  const { t } = useTranslation()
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
      className="mt-2 space-y-2 rounded-2xl border border-border bg-surface p-4 text-sm"
      role="group"
      aria-label={t('comments.confirmDelete')}
    >
      <p>
        {t('comments.deleteThisComment')}
        {comment.parent_id === null ? t('comments.andItsReplies') : ''}
        {t('comments.thisCannotBeUndone')}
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
          {t('common.delete')}
        </Button>
        <Button type="button" variant="outline" onClick={onDone}>
          {t('common.cancel')}
        </Button>
      </div>
    </div>
  )
}
