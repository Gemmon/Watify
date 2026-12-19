import { createFileRoute } from '@tanstack/react-router'
import { Licenses } from '../components/Licenses'

export const Route = createFileRoute('/legal/licenses')({ component: Licenses })
