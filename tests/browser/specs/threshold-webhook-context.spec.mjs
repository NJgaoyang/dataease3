import { test, expect } from '@playwright/test'

for (const form of ['new', 'edit', 'batch']) {
  for (const org of ['none', 'member', 'proxy']) {
    test(`${form}: retired Webhook candidates stay disabled with ${org} organization context`, async ({ page }) => {
      const errors = []
      page.on('pageerror', error => errors.push(error.message))
      await page.goto(`/?form=${form}&org=${org}`)
      const webhook = page.locator('.ed-form-item').filter({
        has: page.locator('.ed-form-item__label', { hasText: /^Webhook$/ })
      })
      await expect(page.locator('.ed-form-item__label', { hasText: 'threshold.notification_email' })).toBeVisible()
      await expect(webhook).toHaveCount(0)
      expect(await page.evaluate(() => window.webhookCandidateRequests || 0)).toBe(0)
      expect(errors).toEqual([])
    })
  }
}
