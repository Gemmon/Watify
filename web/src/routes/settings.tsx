import { LanguagePicker } from '../i18n/LanguagePicker'
import { useTranslation } from 'react-i18next'
import { createFileRoute, Link } from '@tanstack/react-router'
import { DeleteAccount } from '../account/DeleteAccount'
import { BlockedUsersSection, MyReportsSection } from '../account/SafetySections'
import { Personalisation } from '../account/Personalisation'
import {
  EmailSection,
  ExportSection,
  PasswordSection,
  ProfileSection,
  Section,
} from '../account/sections'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'

export const Route = createFileRoute('/settings')({
  component: Settings,
})

/** Personalisation is for everyone; the rest needs an account. */
function Settings() {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  return (
    <>
      <h1 className="text-3xl font-bold">{t('common.settings')}</h1>
      <div className="mt-4">
        <LanguagePicker />
      </div>
      <Personalisation />
      {signedIn ? (
        <AccountSettings />
      ) : (
        <p className="mt-6">
          <Link to="/login" className="text-primary underline">
            {t('common.logIn')}
          </Link>{' '}
          {t('settings.toChangeYourProfileEmailOrPassword')}
        </p>
      )}
    </>
  )
}

function AccountSettings() {
  const { t } = useTranslation()
  const me = useMe()
  return (
    <>
      {me.isPending ? (
        <p className="mt-4" role="status">
          {t('common.loading')}
        </p>
      ) : me.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(me.error)}
        </p>
      ) : (
        <>
          <ProfileSection key={me.data.id} me={me.data} />
          <EmailSection me={me.data} />
          <PasswordSection me={me.data} />
          <BlockedUsersSection key={`blocks:${me.data.id}`} userId={me.data.id} />
          <MyReportsSection userId={me.data.id} />
          <ExportSection />
          <Section title={t('settings.deleteAccount')}>
            <p className="text-sm">
              {t('settings.deletingYourAccountRemovesYourProfileAnd')}{' '}
              <a href="/account-deletion" className="text-primary underline">
                {t('settings.accountDeletionPage')}
              </a>
              .
            </p>
            <DeleteAccount hasPassword={me.data.has_password} />
          </Section>
        </>
      )}
    </>
  )
}
