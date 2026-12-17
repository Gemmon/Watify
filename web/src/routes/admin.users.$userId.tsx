import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState } from 'react'
import { AdminPage } from '../admin/AdminPage'
import { requireAdminSignIn } from '../admin/guard'
import { ConfirmAction } from '../admin/ConfirmAction'
import type { ActionSpec } from '../admin/actions'
import { getAdminUser, type AdminUserDetail } from '../api/generated'
import { Avatar } from '../components/Avatar'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/admin/users/$userId')({
  beforeLoad: requireAdminSignIn,
  component: UserPage,
})

function UserPage() {
  const { userId } = Route.useParams()
  return (
    <AdminPage>
      {(adminId) => <UserDetail key={`${adminId}:${userId}`} adminId={adminId} userId={userId} />}
    </AdminPage>
  )
}

function UserDetail({ adminId, userId }: { adminId: string; userId: string }) {
  const [reportsCursor, setReportsCursor] = useState<string>()
  const [historyCursor, setHistoryCursor] = useState<string>()
  const detail = useQuery({
    queryKey: ['admin-users', adminId, userId, reportsCursor, historyCursor],
    gcTime: 0,
    queryFn: async ({ signal }) =>
      (
        await getAdminUser({
          path: { user_id: userId },
          query: {
            ...(reportsCursor ? { reports_cursor: reportsCursor } : {}),
            ...(historyCursor ? { history_cursor: historyCursor } : {}),
          },
          cache: 'no-store',
          signal,
          throwOnError: true,
        })
      ).data,
  })
  const user = detail.data
  return (
    <>
      <Link to="/admin/users" className="text-primary underline">
        User directory
      </Link>
      {detail.isPending ? (
        <p className="mt-4" role="status">
          Loading user…
        </p>
      ) : detail.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(detail.error)}
        </p>
      ) : (
        user && (
          <>
            <div className="mt-4 flex flex-wrap items-center gap-3">
              <Avatar className="size-12" name={user.display_name} url={user.avatar_url} />
              <h1 className="text-3xl font-bold wrap-anywhere">{user.display_name}</h1>
            </div>
            {user.bio && <p className="mt-3 whitespace-pre-wrap wrap-anywhere">{user.bio}</p>}
            <dl className="mt-4 grid max-w-2xl grid-cols-[auto_1fr] gap-x-4 gap-y-2 text-sm">
              <dt>Email</dt>
              <dd className="wrap-anywhere">
                {user.email ?? 'Unavailable'}
                {user.email && !user.email_verified && ' (unverified)'}
              </dd>
              <dt>Role</dt>
              <dd>{user.role}</dd>
              <dt>Status</dt>
              <dd>
                {user.banned_until ? (
                  <>
                    Suspended until <Timestamp value={user.banned_until} />
                  </>
                ) : (
                  user.status
                )}
              </dd>
              <dt>Uploads</dt>
              <dd>{user.upload_banned ? 'Banned' : 'Allowed'}</dd>
              <dt>Upheld strikes</dt>
              <dd>{user.upheld_strikes}</dd>
              <dt>Tracks by state</dt>
              <dd>
                {Object.entries(user.track_counts).map(([state, count]) => (
                  <div key={state}>
                    {state.replaceAll('_', ' ')} · {count}
                  </div>
                ))}
                {Object.keys(user.track_counts).length === 0 && 'No tracks'}
              </dd>
            </dl>
            <UserActions user={user} adminId={adminId} />
            <section className="mt-8" aria-labelledby="admin-reports">
              <h2 className="text-xl font-semibold" id="admin-reports">
                Reports
              </h2>
              {user.reports.items.length === 0 ? (
                <p className="mt-2">No reports.</p>
              ) : (
                <ul className="mt-2 divide-y divide-border">
                  {user.reports.items.map((report) => (
                    <li key={report.id} className="py-2 text-sm">
                      <p className="font-medium">
                        {report.target_type} · {report.reason} · {report.status}
                      </p>
                      <p className="text-muted-foreground">
                        <Timestamp value={report.created_at} /> · {report.target_id}
                      </p>
                      {report.details && (
                        <p className="mt-1 whitespace-pre-wrap wrap-anywhere">{report.details}</p>
                      )}
                    </li>
                  ))}
                </ul>
              )}
              <PageButtons
                label="reports"
                cursor={reportsCursor}
                next={user.reports.next_cursor}
                setCursor={setReportsCursor}
              />
            </section>
            <section className="mt-8" aria-labelledby="admin-history">
              <h2 className="text-xl font-semibold" id="admin-history">
                Moderation history
              </h2>
              {user.history.items.length === 0 ? (
                <p className="mt-2">No moderation actions.</p>
              ) : (
                <ul className="mt-2 divide-y divide-border">
                  {user.history.items.map((action) => (
                    <li key={action.id} className="py-2 text-sm">
                      <p className="font-medium">
                        {action.action.replaceAll('_', ' ')} · {action.target_type}
                      </p>
                      <p className="text-muted-foreground">
                        <Timestamp value={action.created_at} /> · {action.target_id}
                      </p>
                      {action.moderator_id && <p>Moderator {action.moderator_id}</p>}
                      {action.note && (
                        <p className="whitespace-pre-wrap wrap-anywhere">
                          Internal note: {action.note}
                        </p>
                      )}
                      {action.reason_for_user && (
                        <p className="whitespace-pre-wrap wrap-anywhere">
                          Reason shown at log in: {action.reason_for_user}
                        </p>
                      )}
                    </li>
                  ))}
                </ul>
              )}
              <PageButtons
                label="actions"
                cursor={historyCursor}
                next={user.history.next_cursor}
                setCursor={setHistoryCursor}
              />
            </section>
          </>
        )
      )}
    </>
  )
}

function Timestamp({ value }: { value: string }) {
  return <time dateTime={value}>{new Date(value).toLocaleString()}</time>
}

function PageButtons({
  label,
  cursor,
  next,
  setCursor,
}: {
  label: string
  cursor: string | undefined
  next: string | null | undefined
  setCursor: (cursor: string | undefined) => void
}) {
  return (
    <div className="mt-2 flex flex-wrap gap-2">
      {cursor && (
        <Button
          variant="outline"
          onClick={() => {
            setCursor(undefined)
          }}
        >
          Newest {label}
        </Button>
      )}
      {next && (
        <Button
          variant="outline"
          onClick={() => {
            setCursor(next)
          }}
        >
          Older {label}
        </Button>
      )}
    </div>
  )
}

function UserActions({ user, adminId }: { user: AdminUserDetail; adminId: string }) {
  const [pending, setPending] = useState<Parameters<typeof ConfirmAction>[0]['spec'] | null>(null)
  if (user.status === 'deleted') return null

  const action = (name: ActionSpec['action'], label: string, question: string) => (
    <Button
      variant="outline"
      aria-haspopup="dialog"
      onClick={() => {
        setPending({
          key: name,
          action: name,
          label,
          question,
          targetType: 'user',
          targetId: user.id,
        })
      }}
    >
      {label}
    </Button>
  )

  const promoting = user.role === 'user'
  const roleLabel = promoting ? 'Promote to admin' : 'Demote to user'
  const canRestrict = user.role === 'user' && (user.status === 'active' || user.banned_until)
  return (
    <div className="mt-5 flex flex-wrap gap-2" role="group" aria-label="User actions">
      {action('warn', 'Warn user', `Record a warning against ${user.display_name}?`)}
      {canRestrict &&
        action('suspend', 'Suspend user', `Suspend ${user.display_name} and end their sessions?`)}
      {canRestrict &&
        action('ban', 'Ban user', `Permanently ban ${user.display_name} and end their sessions?`)}
      {user.status === 'banned' &&
        action('restore', 'Restore account', `Restore access for ${user.display_name}?`)}
      {action(
        'clear_profile',
        'Clear profile',
        `Clear the bio and avatar for ${user.display_name}?`,
      )}
      {user.id !== adminId && (!promoting || user.status === 'active') && (
        <Button
          variant="outline"
          aria-haspopup="dialog"
          onClick={() => {
            setPending({
              role: promoting ? 'admin' : 'user',
              targetId: user.id,
              label: roleLabel,
              question: `Change ${user.display_name}’s role to ${promoting ? 'administrator' : 'user'}?`,
            })
          }}
        >
          {roleLabel}
        </Button>
      )}
      {pending && (
        <ConfirmAction
          spec={pending}
          onClose={() => {
            setPending(null)
          }}
        />
      )}
    </div>
  )
}
