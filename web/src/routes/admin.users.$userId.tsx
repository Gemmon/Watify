import { dateTimeOptions, formatDate, formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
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
import { trackStatusLabel } from '../upload/my-uploads'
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
  const { t } = useTranslation()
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
        {t('adminUsers.userDirectory')}
      </Link>
      {detail.isPending ? (
        <p className="mt-4" role="status">
          {t('adminUsers.loadingUser')}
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
              <dt>{t('common.email')}</dt>
              <dd className="wrap-anywhere">
                {user.email ?? t('adminUsers.unavailable')}
                {user.email && !user.email_verified && t('adminUsers.unverified')}
              </dd>
              <dt>{t('adminUsers.role')}</dt>
              <dd>{t('moderation.' + user.role)}</dd>
              <dt>{t('common.status')}</dt>
              <dd>
                {user.banned_until ? (
                  <>
                    {t('adminUsers.suspendedUntil')} <Timestamp value={user.banned_until} />
                  </>
                ) : (
                  t('moderation.' + user.status)
                )}
              </dd>
              <dt>{t('adminUsers.uploads')}</dt>
              <dd>{user.upload_banned ? t('adminUsers.banned') : t('adminUsers.allowed')}</dd>
              <dt>{t('adminUsers.upheldStrikes')}</dt>
              <dd>{formatNumber(user.upheld_strikes)}</dd>
              <dt>{t('adminUsers.tracksByState')}</dt>
              <dd>
                {Object.entries(user.track_counts).map(([state, count]) => (
                  <div key={state}>
                    {trackStatusLabel(state)} · {formatNumber(count)}
                  </div>
                ))}
                {Object.keys(user.track_counts).length === 0 && t('adminUsers.noTracks')}
              </dd>
            </dl>
            <UserActions user={user} adminId={adminId} />
            <section className="mt-8" aria-labelledby="admin-reports">
              <h2 className="text-xl font-semibold" id="admin-reports">
                {t('adminUsers.reports')}
              </h2>
              {user.reports.items.length === 0 ? (
                <p className="mt-2">{t('adminUsers.noReports')}</p>
              ) : (
                <ul className="mt-2 divide-y divide-border">
                  {user.reports.items.map((report) => (
                    <li key={report.id} className="py-2 text-sm">
                      <p className="font-medium">
                        {t('moderation.' + report.target_type)} · {t('moderation.' + report.reason)}{' '}
                        · {t('moderation.' + report.status)}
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
                label={t('adminUsers.reports2')}
                cursor={reportsCursor}
                next={user.reports.next_cursor}
                setCursor={setReportsCursor}
              />
            </section>
            <section className="mt-8" aria-labelledby="admin-history">
              <h2 className="text-xl font-semibold" id="admin-history">
                {t('adminUsers.moderationHistory')}
              </h2>
              {user.history.items.length === 0 ? (
                <p className="mt-2">{t('adminUsers.noModerationActions')}</p>
              ) : (
                <ul className="mt-2 divide-y divide-border">
                  {user.history.items.map((action) => (
                    <li key={action.id} className="py-2 text-sm">
                      <p className="font-medium">
                        {t('moderation.' + action.action, { defaultValue: action.action })} ·{' '}
                        {t('moderation.' + action.target_type)}
                      </p>
                      <p className="text-muted-foreground">
                        <Timestamp value={action.created_at} /> · {action.target_id}
                      </p>
                      {action.moderator_id && (
                        <p>
                          {t('adminUsers.moderator')} {action.moderator_id}
                        </p>
                      )}
                      {action.note && (
                        <p className="whitespace-pre-wrap wrap-anywhere">
                          {t('adminUsers.internalNote')} {action.note}
                        </p>
                      )}
                      {action.reason_for_user && (
                        <p className="whitespace-pre-wrap wrap-anywhere">
                          {t('adminUsers.reasonShownAtLogIn')} {action.reason_for_user}
                        </p>
                      )}
                    </li>
                  ))}
                </ul>
              )}
              <PageButtons
                label={t('adminUsers.actions')}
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
  useTranslation()
  return <time dateTime={value}>{formatDate(value, dateTimeOptions)}</time>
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
  const { t } = useTranslation()
  return (
    <div className="mt-2 flex flex-wrap gap-2">
      {cursor && (
        <Button
          variant="outline"
          onClick={() => {
            setCursor(undefined)
          }}
        >
          {t('adminUsers.newest')} {label}
        </Button>
      )}
      {next && (
        <Button
          variant="outline"
          onClick={() => {
            setCursor(next)
          }}
        >
          {t('adminUsers.older')} {label}
        </Button>
      )}
    </div>
  )
}

function UserActions({ user, adminId }: { user: AdminUserDetail; adminId: string }) {
  const { t } = useTranslation()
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
  const roleLabel = promoting ? t('adminUsers.promoteToAdmin') : t('adminUsers.demoteToUser')
  const canRestrict = user.role === 'user' && (user.status === 'active' || user.banned_until)
  return (
    <div
      className="mt-5 flex flex-wrap gap-2"
      role="group"
      aria-label={t('adminUsers.userActions')}
    >
      {action(
        'warn',
        t('adminUsers.warnUser'),
        t('adminUsers.recordAWarningAgainst', { value: user.display_name }),
      )}
      {canRestrict &&
        action(
          'suspend',
          t('adminUsers.suspendUser'),
          t('adminUsers.suspendAndEndTheirSessions', { value: user.display_name }),
        )}
      {canRestrict &&
        action(
          'ban',
          t('adminUsers.banUser'),
          t('adminUsers.permanentlyBanAndEndTheirSessions', { value: user.display_name }),
        )}
      {user.status === 'banned' &&
        action(
          'restore',
          t('adminUsers.restoreAccount'),
          t('adminUsers.restoreAccessFor', { value: user.display_name }),
        )}
      {action(
        'clear_profile',
        t('adminUsers.clearProfile'),
        t('adminUsers.clearTheBioAndAvatarFor', { value: user.display_name }),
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
              question: t('adminUsers.changeRoleQuestion', {
                value: user.display_name,
                value2: t(promoting ? 'moderation.admin' : 'moderation.user'),
              }),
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
