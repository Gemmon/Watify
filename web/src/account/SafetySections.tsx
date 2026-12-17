import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { listBlockedUsers, listMyReports, unblockUser } from '../api/generated'
import { Avatar } from '../components/Avatar'
import { FormError } from '../components/form'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { Section } from './sections'

export function BlockedUsersSection({ userId }: { userId: string }) {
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
    <Section title="Blocked users">
      {blocks.isPending ? (
        <p role="status">Loading blocked users…</p>
      ) : blocks.isError ? (
        <FormError message={problemMessage(blocks.error)} />
      ) : users.length === 0 ? (
        <p>You haven’t blocked anyone.</p>
      ) : (
        <ul className="divide-y divide-border" aria-label="Blocked users">
          {users.map((user) => (
            <li className="flex flex-wrap items-center gap-3 py-3" key={user.user_id}>
              <Avatar className="size-9" name={user.display_name} url={user.avatar_url} />
              <div className="min-w-0 flex-1">
                <p className="font-medium wrap-anywhere">{user.display_name}</p>
                <p className="text-sm text-muted-foreground">
                  Since{' '}
                  <time dateTime={user.blocked_at}>
                    {new Date(user.blocked_at).toLocaleDateString()}
                  </time>
                </p>
              </div>
              <Button
                type="button"
                variant="outline"
                disabled={unblock.isPending}
                aria-label={`Unblock ${user.display_name}`}
                onClick={() => {
                  unblock.mutate(user.user_id)
                }}
              >
                Unblock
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
          Show more blocked users
        </Button>
      )}
    </Section>
  )
}

export function MyReportsSection({ userId }: { userId: string }) {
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
    <Section title="My reports">
      {reports.isPending ? (
        <p role="status">Loading reports…</p>
      ) : reports.isError ? (
        <FormError message={problemMessage(reports.error)} />
      ) : items.length === 0 ? (
        <p>You haven’t filed any reports.</p>
      ) : (
        <ul className="divide-y divide-border" aria-label="My reports">
          {items.map((report) => (
            <li className="flex flex-wrap justify-between gap-2 py-3 text-sm" key={report.id}>
              <div>
                <p className="font-medium wrap-anywhere">
                  <span className="capitalize">
                    {report.target_type === 'user' ? 'profile' : report.target_type}
                  </span>
                  {' · '}
                  {report.target_label ?? 'Content unavailable'}
                </p>
                <time className="text-muted-foreground" dateTime={report.submitted_at}>
                  {new Date(report.submitted_at).toLocaleDateString()}
                </time>
              </div>
              <p>
                {report.state === 'open'
                  ? 'Open'
                  : `Resolved · ${report.outcome === 'action_taken' ? 'Action taken' : 'No action'}`}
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
          Show more reports
        </Button>
      )}
    </Section>
  )
}
