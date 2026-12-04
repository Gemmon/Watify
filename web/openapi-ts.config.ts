import { defineConfig } from '@hey-api/openapi-ts'

// The client is generated from the API contract; never hand-edit src/api/generated (D-024).
export default defineConfig({
  input: '../backend/openapi.json',
  output: { path: 'src/api/generated', postProcess: ['prettier'] },
  plugins: ['@hey-api/client-fetch', '@hey-api/typescript', '@hey-api/sdk'],
})
