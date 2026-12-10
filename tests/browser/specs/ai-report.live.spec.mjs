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

// Optional fixture-driven test; uses explicit user-selected datasets and field names.
// It runs two read-only native indicator queries without model calls.
test('跨数据集指标对比返回两个授权汇总且不保存资源', async ({ page }) => {
  const current = process.env.AI_REPORT_COMPARE_CURRENT_DATASET
  const baseline = process.env.AI_REPORT_COMPARE_BASELINE_DATASET
  const currentField = process.env.AI_REPORT_COMPARE_CURRENT_FIELD
  const baselineField = process.env.AI_REPORT_COMPARE_BASELINE_FIELD
  test.skip(!current || !baseline || !currentField || !baselineField,
    'Provide two authorized test dataset names and numeric field names')
  let unexpected = false
  page.on('request', request => {
    const path = new URL(request.url()).pathname
    if (request.method() === 'POST' && (/\/ai\/conversations(?:\/|$)/.test(path) || path.endsWith('/ai/report/drafts')))
      unexpected = true
  })
  await page.goto('/#/workbranch/index')
  await page.getByRole('button', {name: /AI 报表助手/}).click()
  const drawer = page.getByRole('dialog', {name: 'AI 报表助手'})
  await drawer.getByRole('button', {name: '跨数据集指标对比'}).click()
  for (const [index, dataset, field] of [[0,current,currentField],[1,baseline,baselineField]]) {
    const operand = drawer.locator('.comparison > .operand').nth(index)
    await operand.getByPlaceholder('选择授权数据集').click()
    await page.getByRole('option',{name:dataset,exact:true}).click()
    await operand.getByPlaceholder('选择指标字段').click()
    await page.getByRole('option',{name:field,exact:true}).click()
  }
  const response = page.waitForResponse(response =>
    response.request().method() === 'POST' && new URL(response.url()).pathname.endsWith('/ai/report/compare'),
    {timeout:120000})
  await drawer.getByRole('button',{name:'查询并对比'}).click()
  const reply = await response
  expect(reply.ok()).toBeTruthy()
  const body = await reply.json()
  expect(String(body.code) === '0' && !!body.data?.current && !!body.data?.baseline).toBeTruthy()
  expect(body.data.comparison === null).toBeTruthy()
  await expect(drawer.locator('.comparison .result .number')).toHaveCount(2)
  expect(unexpected).toBeFalsy()
})
