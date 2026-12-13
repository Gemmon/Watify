import { useQuery } from '@tanstack/react-query'
import { createFileRoute } from '@tanstack/react-router'
import { DeleteAccount } from '../account/DeleteAccount'
import { getAccountDeletionInfo } from '../api/generated'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'

/**
 * The public deletion page (Google Play asks for its URL, #39): what deletion removes and
 * keeps, from `GET /account-deletion`, and the deletion itself for a signed-in visitor.
 */
export const Route = createFileRoute('/account-deletion')({
  validateSearch: (search: Record<string, unknown>): { deleted?: boolean } =>
    search.deleted === true || search.deleted === 'true' ? { deleted: true } : {},
  component: AccountDeletion,
})

function List({ title, items }: { title: string; items: string[] }) {
  return (
    <>
      <h2 className="mt-6 text-lg font-semibold">{title}</h2>
      <ul className="mt-2 list-disc space-y-1 pl-6">
        {items.map((item) => (
          <li key={item}>{item}</li>
        ))}
      </ul>
    </>
  )
}

function AccountDeletion() {
  const { deleted } = Route.useSearch()
  const signedIn = useSignedIn()
  const me = useMe()
  const info = useQuery({
    queryKey: ['account-deletion'],
    queryFn: async () => (await getAccountDeletionInfo({ throwOnError: true })).data,
  })
  return (
    <>
      <h1 className="text-2xl font-semibold">Delete your Watify account</h1>
      {deleted && (
        <p role="status" className="mt-4 rounded-xl border border-border bg-surface px-3 py-2">
          Your account was deleted. Its data is being removed.
        </p>
      )}
      {info.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : info.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(info.error)}
        </p>
      ) : (
        <>
          <List title="How to delete your account" items={info.data.steps} />
          <List title="What is deleted" items={info.data.deleted} />
          <List title="What is kept, and why" items={info.data.kept} />
          <p className="mt-4 text-sm text-muted-foreground">
            Backups keep older copies for up to {info.data.backup_retention_days} days.
          </p>
        </>
      )}
      {!deleted && (
        <div className="mt-8">
          <DeleteAccount hasPassword={!signedIn || me.data?.has_password !== false} />
        </div>
      )}
    </>
  )
}
