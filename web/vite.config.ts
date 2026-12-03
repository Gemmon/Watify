import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      // Same as the Pages Function (D-023): /api/x reaches the API as /x. Set API_ORIGIN
      // in the shell to point at another API; the default is a local uvicorn.
      '/api': {
        target: process.env.API_ORIGIN ?? 'http://localhost:8000',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/api(?=\/|$)/, '') || '/',
      },
    },
  },
})
