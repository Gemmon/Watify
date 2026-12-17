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
  return (
    <>
      <h1 className="text-3xl font-bold">User directory</h1>
      <AdminPage>{(adminId) => <Directory key={adminId} adminId={adminId} />}</AdminPage>
    </>
  )
}

function Directory({ adminId }: { adminId: string }) {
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
        Moderation queue
      </Link>
      <form
        className="mt-4 grid max-w-3xl gap-3 sm:grid-cols-[2fr_1fr_1fr_auto] sm:items-end"
        onSubmit={(event) => {
          event.preventDefault()
          setQ(term.trim())
        }}
      >
        <Field
          label="Name or exact email"
          type="search"
          autoComplete="off"
          maxLength={320}
          value={term}
          onChange={(event) => {
            setTerm(event.target.value)
          }}
        />
        <div>
          <Label htmlFor={statusId}>Status</Label>
          <Select
            id={statusId}
            value={status}
            onChange={(event) => {
              setStatus(event.target.value as Status | '')
            }}
          >
            <option value="">All statuses</option>
            <option value="active">Active</option>
            <option value="banned">Banned or suspended</option>
            <option value="deleted">Deleted</option>
          </Select>
        </div>
        <div>
          <Label htmlFor={roleId}>Role</Label>
          <Select
            id={roleId}
            value={role}
            onChange={(event) => {
              setRole(event.target.value as Role | '')
            }}
          >
            <option value="">All roles</option>
            <option value="user">User</option>
            <option value="admin">Admin</option>
          </Select>
        </div>
        <Button type="submit">Search</Button>
      </form>
      {users.isPending ? (
        <p className="mt-4" role="status">
          Loading users…
        </p>
      ) : users.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(users.error)}
        </p>
      ) : items.length === 0 ? (
        <p className="mt-4">No matching users.</p>
      ) : (
        <ul className="mt-4 divide-y divide-border" aria-label="Users">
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
                {user.banned_until ? 'suspended' : user.status} · {user.role}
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
          Show more users
        </Button>
      )}
    </>
  )
}
