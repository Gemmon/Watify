import type { ReactNode } from 'react'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'

export function AdminPage({ children }: { children: (adminId: string) => ReactNode }) {
  const me = useMe()
  if (me.isPending) return <p role="status">Loading…</p>
  if (me.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(me.error)}
      </p>
    )
  }
  if (me.data.role !== 'admin') {
    return <p role="alert">Only administrators can open this page.</p>
  }
  return children(me.data.id)
}
