import { redirect } from '@tanstack/react-router'
import { isSignedIn } from '../lib/session'

export function requireAdminSignIn() {
  if (!isSignedIn()) redirect({ to: '/login', throw: true })
}
