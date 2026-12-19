import tailwindcss from '@tailwindcss/vite'
import { tanstackRouter } from '@tanstack/router-plugin/vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath } from 'node:url'
import { createLogger, searchForWorkspaceRoot } from 'vite'
import { defineConfig } from 'vitest/config'

// The API origin the dev server and `vite preview` forward /api to. Set API_ORIGIN in
// the shell to point at another API; the default is a local uvicorn.
const apiProxy = {
  // Same as the Pages Function (D-023): /api/x reaches the API as /x.
  '/api': {
    target: process.env.API_ORIGIN ?? 'http://localhost:8000',
    changeOrigin: true,
    rewrite: (path: string) => path.replace(/^\/api(?=\/|$)/, '') || '/',
  },
}

const logger = createLogger()
const logError = logger.error.bind(logger)
logger.error = (message, options) => {
  // Vite includes the proxied request URL in failures, including the directory's query.
  if (/http proxy error: (?:\/api)?\/admin\/users\?/.test(message)) {
    logError('HTTP proxy error for the user directory', options)
    return
  }
  logError(message, options)
}

// https://vite.dev/config/
export default defineConfig({
  customLogger: logger,
  // The router plugin must come first: it writes src/routeTree.gen.ts from src/routes.
  plugins: [tanstackRouter({ target: 'react', autoCodeSplitting: true }), react(), tailwindcss()],
  server: {
    proxy: apiProxy,
    // The licences page bundles the notices from docs/ (D-103), outside the web folder. Vite's
    // dev server (and Vitest) refuse such files unless listed; the build does not check.
    fs: {
      allow: [
        searchForWorkspaceRoot(process.cwd()),
        fileURLToPath(new URL('../docs/third-party-licenses.md', import.meta.url)),
      ],
    },
  },
  preview: { proxy: apiProxy },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    setupFiles: ['src/test-setup.ts'],
  },
})
