import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { configureApiClient } from './api/client'
import './index.css'
import { changeLanguage, initI18n, preferredLanguage } from './i18n'
import { router } from './router'
import { initSentry, Sentry } from './sentry'

initSentry()
configureApiClient()

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
})

const root = document.getElementById('root')
if (!root) throw new Error('index.html has no #root element')

async function start(element: HTMLElement) {
  await initI18n()
  try {
    await changeLanguage(preferredLanguage())
  } catch (error) {
    // English is bundled and remains available if a locale chunk fails to load.
    Sentry.captureException(error)
  }
  createRoot(element).render(
    <StrictMode>
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </StrictMode>,
  )
}

void start(root)
