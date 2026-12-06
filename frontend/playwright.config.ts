import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  timeout: 90_000,
  use: {
    baseURL: process.env.MIA_E2E_ORIGIN ?? 'http://localhost:8080',
    ...devices['Pixel 7'],
  },
})
