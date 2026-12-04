import { createFileRoute, Link } from '@tanstack/react-router'
import { useSignedIn } from '../lib/session'

export const Route = createFileRoute('/')({ component: Home })

function Home() {
  const signedIn = useSignedIn()
  return (
    <>
      <h1 className="text-2xl font-semibold">Watify</h1>
      <p className="mt-2">Share and listen to music.</p>
      {signedIn ? (
        <p className="mt-4" role="status">
          You are signed in.
        </p>
      ) : (
        <p className="mt-4">
          <Link to="/login" className="text-primary underline">
            Log in
          </Link>{' '}
          or{' '}
          <Link to="/register" className="text-primary underline">
            create an account
          </Link>
          .
        </p>
      )}
    </>
  )
}
