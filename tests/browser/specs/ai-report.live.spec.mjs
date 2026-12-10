import { test, expect } from '@playwright/test'

// Uses only a user-provided development session. No configuration changes,
// credentials in logs, screenshots, or automatic production/report writes.
test('真实模型生成授权报表方案并执行查询预览', async ({ page }) => {
  const writes = []
  page.on('request', request => {
    if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/ai/report/drafts'))
      writes.push(true)
  })
  await page.goto('/#/workbranch/index')
  await page.getByRole('button', {name: /AI 报表助手/}).click()
  const drawer = page.getByRole('dialog', {name: 'AI 报表助手'})
  await expect(drawer).toBeVisible()
  await drawer.getByPlaceholder('请选择授权数据集').click()
  await page.getByRole('option', {name: process.env.AI_REPORT_DATASET, exact: true}).click()
  await drawer.getByPlaceholder('描述报表需求，或继续调整生成方案…').fill(process.env.AI_REPORT_QUESTION)
  await drawer.getByRole('button', {name: '发送', exact: true}).click()
  const preview = drawer.getByRole('button', {name: '查询预览', exact: true}).first()
  await expect(preview).toBeEnabled({timeout: 180000})
  const query = page.waitForResponse(response =>
    response.request().method() === 'POST' &&
    new URL(response.url()).pathname.endsWith('/ai/report/preview'), {timeout: 60000})
  await preview.click()
  const response = await query
  expect(response.ok()).toBeTruthy()
  await expect(drawer.locator('.result-table')).toBeVisible({timeout: 60000})
  await expect(drawer.getByRole('alert')).toHaveCount(0)
  expect(writes).toEqual([])
})
