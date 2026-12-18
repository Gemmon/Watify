import { defineConfig, devices } from '@playwright/test'

// The smoke test runs in CI (ci.yml, job web-e2e) against an API started there with the
// console mailer; see docs/operations/ci-cd.md. The web build is served by `vite preview`,
// which forwards /api to API_ORIGIN exactly like the dev server and the Pages Function.
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: process.env.CI ? 2 : undefined,
  forbidOnly: Boolean(process.env.CI),
  retries: 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    locale: 'en-US',
    baseURL: 'http://localhost:5173',
    trace: 'retain-on-failure',
    video: 'retain-on-failure',
  },
  projects: [
    {
      name: 'chromium',
      testIgnore: /player\.spec\.ts/,
      use: { ...devices['Desktop Chrome'] },
    },
    {
      // The stream is AAC in .m4a (D-018). Playwright's own Chromium build has no AAC
      // decoder (a proprietary codec), so the player test runs in Google Chrome, which
      // GitHub's ubuntu runners ship with.
      name: 'chrome',
      testMatch: /player\.spec\.ts/,
      use: { ...devices['Desktop Chrome'], channel: 'chrome' },
    },
  ],
  webServer: {
    command: 'pnpm build && pnpm preview --port 5173 --strictPort',
    url: 'http://localhost:5173',
    reuseExistingServer: !process.env.CI,
    timeout: 120_000,
    env: {
      API_ORIGIN: process.env.API_ORIGIN ?? 'http://localhost:8000',
      // The build the tests run against has the Android redirect on (android-download.spec.ts).
      // Every other test is a desktop browser that Playwright drives, which is never redirected.
      VITE_ANDROID_DOWNLOAD_REDIRECT: 'true',
    },
  },
})
