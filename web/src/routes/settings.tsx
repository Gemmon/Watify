import { createFileRoute, redirect } from '@tanstack/react-router'
import { DeleteAccount } from '../account/DeleteAccount'
import {
  EmailSection,
  ExportSection,
  PasswordSection,
  ProfileSection,
  Section,
} from '../account/sections'
import { useMe } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/settings')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Settings,
})

function Settings() {
  const me = useMe()
  return (
    <>
      <h1 className="text-2xl font-semibold">Settings</h1>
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
