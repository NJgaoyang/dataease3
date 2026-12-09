import { test, expect } from '@playwright/test'

for (const width of [1440, 960]) {
  test(`recipient tags use the same font at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 })
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.goto('/')
    const field = label => page.locator('.ed-form-item').filter({ has: page.locator('.ed-form-item__label', { hasText: new RegExp(`^${label}$`) }) })
    await expect(page.locator('.reci-tag-item span')).toHaveText('Test recipient')
    await expect(page.locator('.reci-tag-item span')).toHaveCSS('font-size', '12px')
    await expect(field('threshold.notification_email').locator('.ed-select__tags-text')).toHaveCSS('font-size', '12px')
    for (const label of ['report.lark_groups', 'report.larksuite_groups', 'Webhook']) {
      await expect(field(label)).toHaveCount(0)
    }
    expect(errors).toEqual([])
  })
}
