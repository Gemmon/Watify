import tailwindcss from '@tailwindcss/vite'
import { tanstackRouter } from '@tanstack/router-plugin/vite'
import react from '@vitejs/plugin-react'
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

// https://vite.dev/config/
export default defineConfig({
  // The router plugin must come first: it writes src/routeTree.gen.ts from src/routes.
  plugins: [tanstackRouter({ target: 'react', autoCodeSplitting: true }), react(), tailwindcss()],
  server: { proxy: apiProxy },
  preview: { proxy: apiProxy },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    setupFiles: ['src/test-setup.ts'],
  },
})
