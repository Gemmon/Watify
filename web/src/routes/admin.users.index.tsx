import { useTranslation } from 'react-i18next'
import { useInfiniteQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useId, useState } from 'react'
import { AdminPage } from '../admin/AdminPage'
import { requireAdminSignIn } from '../admin/guard'
import { listAdminUsers, type Role, type Status } from '../api/generated'
import { Field } from '../components/form'
import { Button } from '../components/ui/button'
import { Label } from '../components/ui/label'
import { Select } from '../components/ui/select'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/admin/users/')({
  beforeLoad: requireAdminSignIn,
  component: UsersPage,
})

function UsersPage() {
  const { t } = useTranslation()
  return (
    <>
      <h1 className="text-3xl font-bold">{t('adminUsersIndex.userDirectory')}</h1>
      <AdminPage>{(adminId) => <Directory key={adminId} adminId={adminId} />}</AdminPage>
    </>
  )
}

function Directory({ adminId }: { adminId: string }) {
  const { t } = useTranslation()
  const statusId = useId()
  const roleId = useId()
  const [term, setTerm] = useState('')
  const [q, setQ] = useState('')
  const [status, setStatus] = useState<Status | ''>('')
  const [role, setRole] = useState<Role | ''>('')
  const users = useInfiniteQuery({
    queryKey: ['admin-users', adminId, 'directory', q, status, role],
    gcTime: 0,
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam, signal }) =>
      (
        await listAdminUsers({
          query: {
            ...(q ? { q } : {}),
            ...(status ? { status } : {}),
            ...(role ? { role } : {}),
            ...(pageParam ? { cursor: pageParam } : {}),
          },
          cache: 'no-store',
          signal,
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const items = users.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <>
      <Link to="/admin/moderation" className="mt-3 inline-block text-primary underline">
        {t('adminUsersIndex.moderationQueue')}
      </Link>
      <form
        className="mt-4 grid max-w-3xl gap-3 sm:grid-cols-[2fr_1fr_1fr_auto] sm:items-end"
        onSubmit={(event) => {
          event.preventDefault()
          setQ(term.trim())
        }}
      >
        <Field
          label={t('adminUsersIndex.nameOrExactEmail')}
          type="search"
          autoComplete="off"
          maxLength={320}
          value={term}
          onChange={(event) => {
            setTerm(event.target.value)
          }}
        />
        <div>
          <Label htmlFor={statusId}>{t('common.status')}</Label>
          <Select
            id={statusId}
            value={status}
            onChange={(event) => {
              setStatus(event.target.value as Status | '')
            }}
          >
            <option value="">{t('adminUsersIndex.allStatuses')}</option>
            <option value="active">{t('adminUsersIndex.active')}</option>
            <option value="banned">{t('adminUsersIndex.bannedOrSuspended')}</option>
            <option value="deleted">{t('adminUsersIndex.deleted')}</option>
          </Select>
        </div>
        <div>
          <Label htmlFor={roleId}>{t('adminUsersIndex.role')}</Label>
          <Select
            id={roleId}
            value={role}
            onChange={(event) => {
              setRole(event.target.value as Role | '')
            }}
          >
            <option value="">{t('adminUsersIndex.allRoles')}</option>
            <option value="user">{t('adminUsersIndex.user')}</option>
            <option value="admin">{t('adminUsersIndex.admin')}</option>
          </Select>
        </div>
        <Button type="submit">{t('common.search')}</Button>
      </form>
      {users.isPending ? (
        <p className="mt-4" role="status">
          {t('adminUsersIndex.loadingUsers')}
        </p>
      ) : users.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(users.error)}
        </p>
      ) : items.length === 0 ? (
        <p className="mt-4">{t('adminUsersIndex.noMatchingUsers')}</p>
      ) : (
        <ul className="mt-4 divide-y divide-border" aria-label={t('adminUsersIndex.users')}>
          {items.map((user) => (
            <li key={user.id} className="flex flex-wrap items-center justify-between gap-2 py-3">
              <div className="min-w-0">
                <Link
                  to="/admin/users/$userId"
                  params={{ userId: user.id }}
                  className="font-semibold wrap-anywhere text-primary underline"
                >
                  {user.display_name}
                </Link>
                {user.email && <p className="text-sm wrap-anywhere">{user.email}</p>}
              </div>
              <p className="text-sm text-muted-foreground">
                {t('moderation.' + (user.banned_until ? 'suspended' : user.status))} ·{' '}
                {t('moderation.' + user.role)}
              </p>
            </li>
          ))}
        </ul>
      )}
      {users.hasNextPage && (
        <Button
          className="mt-4"
          variant="outline"
          disabled={users.isFetchingNextPage}
          onClick={() => {
            void users.fetchNextPage()
          }}
        >
          {t('adminUsersIndex.showMoreUsers')}
        </Button>
      )}
    </>
  )
}
