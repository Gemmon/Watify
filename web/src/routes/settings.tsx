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
  const signedIn = useSignedIn()
  return (
    <>
      <h1 className="text-3xl font-bold">Settings</h1>
      <Personalisation />
      {signedIn ? (
        <AccountSettings />
      ) : (
        <p className="mt-6">
          <Link to="/login" className="text-primary underline">
            Log in
          </Link>{' '}
          to change your profile, email or password.
        </p>
      )}
    </>
  )
}

function AccountSettings() {
  const me = useMe()
  return (
    <>
      {me.isPending ? (
        <p className="mt-4" role="status">
          Loading…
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
          <Section title="Delete account">
            <p className="text-sm">
              Deleting your account removes your profile and everything you posted. Read what is
              kept, and for how long, on the{' '}
              <a href="/account-deletion" className="text-primary underline">
                account deletion page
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
