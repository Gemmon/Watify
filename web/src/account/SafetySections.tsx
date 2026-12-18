import { formatDate } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { listBlockedUsers, listMyReports, unblockUser } from '../api/generated'
import { Avatar } from '../components/Avatar'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { Section } from './sections'

export function BlockedUsersSection({ userId }: { userId: string }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const blocks = useInfiniteQuery({
    queryKey: ['my-blocks', userId],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listBlockedUsers({
          query: pageParam ? { cursor: pageParam } : {},
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const unblock = useMutation({
    mutationFn: async (id: string) => unblockUser({ path: { user_id: id }, throwOnError: true }),
    onSuccess: async () => {
      await queryClient.invalidateQueries()
    },
  })
  const users = blocks.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <Section title={t('safetySections.blockedUsers')}>
      {blocks.isPending ? (
        <p role="status">{t('safetySections.loadingBlockedUsers')}</p>
      ) : blocks.isError ? (
        <FormError message={problemMessage(blocks.error)} />
      ) : users.length === 0 ? (
        <p>{t('safetySections.youHavenTBlockedAnyone')}</p>
      ) : (
        <ul className="divide-y divide-border" aria-label={t('safetySections.blockedUsers')}>
          {users.map((user) => (
            <li className="flex flex-wrap items-center gap-3 py-3" key={user.user_id}>
              <Avatar className="size-9" name={user.display_name} url={user.avatar_url} />
              <div className="min-w-0 flex-1">
                <p className="font-medium wrap-anywhere">{user.display_name}</p>
                <p className="text-sm text-muted-foreground">
                  {t('safetySections.since')}{' '}
                  <time dateTime={user.blocked_at}>{formatDate(user.blocked_at)}</time>
                </p>
              </div>
              <Button
                type="button"
                variant="outline"
                disabled={unblock.isPending}
                aria-label={t('safetySections.unblockUser', { value: user.display_name })}
                onClick={() => {
                  unblock.mutate(user.user_id)
                }}
              >
                {t('safetySections.unblock')}
              </Button>
            </li>
          ))}
        </ul>
      )}
      <FormError message={unblock.isError ? problemMessage(unblock.error) : null} />
      {blocks.hasNextPage && (
        <Button
          variant="outline"
          disabled={blocks.isFetchingNextPage}
          onClick={() => {
            void blocks.fetchNextPage()
          }}
        >
          {t('safetySections.showMoreBlockedUsers')}
        </Button>
      )}
    </Section>
  )
}

export function MyReportsSection({ userId }: { userId: string }) {
  const { t } = useTranslation()
  const reports = useInfiniteQuery({
    queryKey: ['my-reports', userId],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listMyReports({
          query: pageParam ? { cursor: pageParam } : {},
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const items = reports.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <Section title={t('safetySections.myReports')}>
      {reports.isPending ? (
        <p role="status">{t('safetySections.loadingReports')}</p>
      ) : reports.isError ? (
        <FormError message={problemMessage(reports.error)} />
      ) : items.length === 0 ? (
        <p>{t('safetySections.youHavenTFiledAnyReports')}</p>
      ) : (
        <ul className="divide-y divide-border" aria-label={t('safetySections.myReports')}>
          {items.map((report) => (
            <li className="flex flex-wrap justify-between gap-2 py-3 text-sm" key={report.id}>
              <div>
                <p className="font-medium wrap-anywhere">
                  <span className="capitalize">
                    {t(
                      'moderation.' +
                        (report.target_type === 'user' ? 'profile' : report.target_type),
                    )}
                  </span>
                  {' · '}
                  {report.target_label ?? t('safetySections.contentUnavailable')}
                </p>
                <time className="text-muted-foreground" dateTime={report.submitted_at}>
                  {formatDate(report.submitted_at)}
                </time>
              </div>
              <p>
                {report.state === 'open'
                  ? t('safetySections.open')
                  : t('safetySections.resolved', {
                      value:
                        report.outcome === 'action_taken'
                          ? t('safetySections.actionTaken')
                          : t('safetySections.noAction'),
                    })}
              </p>
            </li>
          ))}
        </ul>
      )}
      {reports.hasNextPage && (
        <Button
          variant="outline"
          disabled={reports.isFetchingNextPage}
          onClick={() => {
            void reports.fetchNextPage()
          }}
        >
          {t('safetySections.showMoreReports')}
        </Button>
      )}
    </Section>
  )
}
