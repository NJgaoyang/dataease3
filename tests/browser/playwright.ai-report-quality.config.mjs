import { defineConfig } from '@playwright/test'
import base from './playwright.config.mjs'

const { AI_REPORT_QUALITY_DEV, AI_REPORT_LIVE_URL, PLAYWRIGHT_STORAGE_STATE } = process.env
if (AI_REPORT_QUALITY_DEV !== '1' || !AI_REPORT_LIVE_URL || !PLAYWRIGHT_STORAGE_STATE)
  throw new Error('Explicit development URL and authenticated test session required')
const origin = URL.canParse(AI_REPORT_LIVE_URL) ? new URL(AI_REPORT_LIVE_URL) : null
if (!origin || !['http:', 'https:'].includes(origin.protocol) || origin.username || origin.password ||
    origin.hash || origin.search || origin.pathname !== '/')
  throw new Error('Use a development origin without credentials, path, query or fragment')

export default defineConfig({
  ...base,
  webServer: undefined,
  workers: 1,
  retries: 0,
  timeout: 240_000,
  reporter: [['dot']],
  preserveOutput: 'never',
  projects: [{
    name: 'ai-report-quality',
    testMatch: ['ai-report-quality.live.spec.mjs', 'ai-report-native-editor.live.spec.mjs'],
    use: {
      baseURL: origin.origin,
      storageState: PLAYWRIGHT_STORAGE_STATE,
      serviceWorkers: 'block',
      trace: 'off',
      video: 'off',
      screenshot: 'off'
    }
  }]
})
