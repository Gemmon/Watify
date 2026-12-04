import { defineConfig, devices } from '@playwright/test'

// The smoke test runs in CI (ci.yml, job web-e2e) against an API started there with the
// console mailer; see docs/operations/ci-cd.md. The web build is served by `vite preview`,
// which forwards /api to API_ORIGIN exactly like the dev server and the Pages Function.
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  forbidOnly: Boolean(process.env.CI),
  retries: 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: 'http://localhost:5173',
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command: 'pnpm build && pnpm preview --port 5173 --strictPort',
    url: 'http://localhost:5173',
    reuseExistingServer: !process.env.CI,
    timeout: 120_000,
    env: { API_ORIGIN: process.env.API_ORIGIN ?? 'http://localhost:8000' },
  },
})
