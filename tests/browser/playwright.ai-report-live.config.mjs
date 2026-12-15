import { defineConfig } from '@playwright/test'
import base from './playwright.config.mjs'

if (!process.env.AI_REPORT_LIVE_URL || !process.env.PLAYWRIGHT_STORAGE_STATE ||
    !process.env.AI_REPORT_DATASET || !process.env.AI_REPORT_QUESTION) {
  throw new Error('Provide the development URL, authenticated storage state, test dataset name and question')
}
export default defineConfig({
  ...base,
  webServer: undefined,
  timeout: 240000,
  retries: 0,
  reporter: [['dot']],
  projects: [{
    name: 'ai-report-live',
    testMatch: 'ai-report.live.spec.mjs',
    use: {
      baseURL: process.env.AI_REPORT_LIVE_URL,
      storageState: process.env.PLAYWRIGHT_STORAGE_STATE,
      trace: 'off',
      screenshot: 'off',
      video: 'off'
    }
  }]
})
