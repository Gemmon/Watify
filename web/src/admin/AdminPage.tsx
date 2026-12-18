import { useTranslation } from 'react-i18next'
import type { ReactNode } from 'react'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'

export function AdminPage({ children }: { children: (adminId: string) => ReactNode }) {
  const { t } = useTranslation()
  const me = useMe()
  if (me.isPending) return <p role="status">{t('common.loading')}</p>
  if (me.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(me.error)}
      </p>
    )
  }
  if (me.data.role !== 'admin') {
    return <p role="alert">{t('adminPage.onlyAdministratorsCanOpenThisPage')}</p>
  }
  return children(me.data.id)
}
