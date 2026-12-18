import { test, expect } from '@playwright/test'

const env = process.env
const dataset = env.AI_REPORT_DATASET
const left = env.AI_REPORT_QUALITY_REVENUE
const right = env.AI_REPORT_QUALITY_COST
const selector = env.AI_REPORT_QUALITY_REGION
const expected = env.AI_REPORT_QUALITY_EXPECTED
if (!dataset && (env.AI_REPORT_QUALITY_MODEL === '1' || env.AI_REPORT_QUALITY_DATASET_DENIED_STATE ||
    env.AI_REPORT_QUALITY_COLUMN_DENIED_STATE))
  throw new Error('Provide a synthetic report dataset with AI_REPORT_DATASET')
const fixture = enabled => enabled ? test : test.skip
const entry = '.operate-setting .ai-report-entry'
const dialog = page => page.getByRole('dialog', { name: 'AI 报表助手' })

// Guard before navigation. Read-only report discovery is allowed in every fixture.
// Only the explicit model fixture may create a temporary conversation or query a preview.
async function visit(page, baseURL, allowModel = false) {
  const origin = new URL(baseURL).origin
  const violations = []
  await page.route('**/*', async route => {
    const req = route.request()
    const url = new URL(req.url())
    if (url.origin !== origin) return route.abort()
    const path = url.pathname
    const mutating = !['GET', 'HEAD', 'OPTIONS'].includes(req.method())
    const report = path.includes('/ai/report/')
    const conversation = /\/ai\/conversations(?:\/|$)/.test(path)
    const preview = allowModel && req.method() === 'POST' &&
      ['/ai/report/preview', '/ai/report/field-labels'].some(suffix => path.endsWith(suffix))
    if ((report && mutating && !preview) || (conversation && !allowModel) ||
        (mutating && /\/(?:saveCanvas|publish|saveLinkage|saveView)(?:\/|$)/.test(path))) {
      violations.push(true)
      return route.abort()
    }
    await route.continue()
  })
  await page.goto('/#/workbranch/index')
  await expect(page.locator('.operate-setting')).toBeVisible({ timeout: 30_000 })
  return () => expect(violations.length === 0, 'Unexpected model or report write request').toBeTruthy()
}

async function successfulData(response) {
  expect(response.ok(), 'Request failed').toBeTruthy()
  const body = await response.json()
  expect(String(body.code) === '0' && body.data != null, 'Application rejected request').toBeTruthy()
  return body.data
}

async function openReport(page) {
  const [response] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'GET' &&
      new URL(r.url()).pathname.endsWith('/ai/report/datasets')),
    page.locator(entry).click()
  ])
  const datasets = await successfulData(response)
  expect(Array.isArray(datasets), 'Invalid dataset list').toBeTruthy()
  await expect(dialog(page)).toBeVisible()
  return datasets
}

function uniqueDataset(datasets) {
  const matches = datasets.filter(item => item.name === dataset)
  expect(matches.length === 1 && !!matches[0].id, 'Expected one authorized fixture dataset').toBeTruthy()
  return matches[0].id
}

async function withRole(browser, baseURL, state, check) {
  const context = await browser.newContext({ baseURL, storageState: state, serviceWorkers: 'block' })
  try {
    const page = await context.newPage()
    const verify = await visit(page, baseURL)
    await check(page)
    verify()
  } finally {
    await context.close()
  }
}

fixture(env.AI_REPORT_QUALITY_MODEL === '1')('派生指标真实预览、业务字段名称和原生筛选方案', async ({ page, baseURL }) => {
  expect([left, right, selector].every(value => value && /^[\p{L}\p{N}_ ]{1,64}$/u.test(value)) &&
    new Set([left, right, selector]).size === 3 && /^-?\d+(?:\.\d+)?$/.test(expected || ''),
  'Provide three distinct synthetic field names and exact expected decimal value').toBeTruthy()
  const verify = await visit(page, baseURL, true)
  uniqueDataset(await openReport(page))
  const drawer = dialog(page)
  await drawer.getByPlaceholder('请选择授权数据集').click()
  await page.getByRole('option', { name: dataset, exact: true }).click()
  const question = '只生成一个原生指标卡，用现有字段计算新指标“验收差额”，计算口径为' +
    '“' + left + '”求和减“' + right + '”求和。不要固定筛选。另加一个“' + selector +
    '”交互下拉筛选器，选项降序、多选、无默认值，保留查询、重置、清除三个按钮。'
  await drawer.getByPlaceholder('描述报表需求，或继续调整生成方案…').fill(question)
  const [response] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'POST' &&
      new URL(r.url()).pathname.endsWith('/ai/report/preview'), { timeout: 185_000 }),
    drawer.getByRole('button', { name: '发送', exact: true }).click()
  ])
  const result = await successfulData(response)
  expect(result.type === 'indicator' && result.limitReached === false &&
    result.columns?.length === 1 && result.columns[0].metric === true &&
    result.columns[0].name === '验收差额' && result.rows?.length === 1 &&
    result.rows[0]?.length === 1 && result.rows[0][0] === expected,
  'Derived preview did not match the authorized fixture').toBeTruthy()
  const proposal = drawer.locator('.assistant-conversation .proposal')
  const chart = proposal.locator('.chart-plan')
  await expect(chart).toHaveCount(1)
  await expect(proposal.locator('.selector-plan')).toHaveCount(1)
  await expect(chart.locator('.formula')).toBeVisible()
  const cells = chart.locator('.result-table tbody td')
  await expect(cells).toHaveCount(1)
  expect((await cells.innerText()).trim() === expected, 'Rendered value differs from query').toBeTruthy()
  await expect.poll(async () => {
    const expression = await chart.locator('code.formula').innerText()
    const lines = (await proposal.locator(':scope > .muted').allInnerTexts())
      .map(value => value.replace(/\s/g, ''))
    const buttons = lines.find(line => line.startsWith('筛选按钮'))
    return expression.includes('[' + left + ']') && expression.includes('[' + right + ']') &&
      lines.includes(selector.replace(/\s/g, '') + '·多选·降序') &&
      !!buttons && ['查询', '重置', '清除'].every(label => buttons.includes(label))
  }, { message: 'Missing field names or requested filter settings' }).toBeTruthy()
  await expect(drawer.getByRole('alert')).toHaveCount(0)
  verify()
})

fixture(env.AI_REPORT_QUALITY_DATASET_DENIED_STATE)('无数据集权限的角色看不到目标数据集', async ({ page, browser, baseURL }) => {
  const denied = env.AI_REPORT_QUALITY_DATASET_DENIED_STATE
  const control = env.AI_REPORT_QUALITY_CONTROL_DATASET
  expect(!!control && control !== dataset, 'Provide a visible positive-control dataset').toBeTruthy()
  const verify = await visit(page, baseURL)
  const id = uniqueDataset(await openReport(page))
  await withRole(browser, baseURL, denied, async restricted => {
    const entries = await openReport(restricted)
    expect(entries.some(item => item.name === control), 'Control dataset not visible').toBeTruthy()
    expect(entries.every(item => item.name !== dataset && item.id !== id),
      'Denied dataset was exposed').toBeTruthy()
  })
  verify()
})

async function availableFields(page) {
  const id = uniqueDataset(await openReport(page))
  const drawer = dialog(page)
  await drawer.getByRole('button', { name: '跨数据集指标对比' }).click()
  await drawer.locator('.comparison > .operand').first().getByPlaceholder('选择授权数据集').click()
  const [response] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'GET' &&
      new URL(r.url()).pathname.endsWith('/ai/report/compare/fields/' + encodeURIComponent(id))),
    page.getByRole('option', { name: dataset, exact: true }).click()
  ])
  const fields = await successfulData(response)
  expect(Array.isArray(fields), 'Invalid field list').toBeTruthy()
  return { id, fields }
}

fixture(env.AI_REPORT_QUALITY_COLUMN_DENIED_STATE)('列权限角色只能获取授权指标字段', async ({ page, browser, baseURL }) => {
  const denied = env.AI_REPORT_QUALITY_COLUMN_DENIED_STATE
  expect(!!left && !!right && left !== right, 'Provide revenue and cost field names').toBeTruthy()
  const verify = await visit(page, baseURL)
  const baseline = await availableFields(page)
  const costs = baseline.fields.filter(item => item.name === right)
  expect(costs.length === 1 && !!costs[0].id && baseline.fields.some(item => item.name === left),
    'Missing baseline fields').toBeTruthy()
  await withRole(browser, baseURL, denied, async restricted => {
    const { id, fields } = await availableFields(restricted)
    expect(id === baseline.id && fields.some(item => item.name === left),
      'Role cannot read the expected control field').toBeTruthy()
    expect(fields.every(item => item.name !== right && item.id !== costs[0].id),
      'Denied column was exposed').toBeTruthy()
  })
  verify()
})

fixture(env.AI_REPORT_QUALITY_MENU_DENIED_STATE)('没有 AI 菜单授权时不展示报表助手入口', async ({ page, browser, baseURL }) => {
  const denied = env.AI_REPORT_QUALITY_MENU_DENIED_STATE
  const verify = await visit(page, baseURL)
  await expect(page.locator(entry)).toBeVisible()
  await withRole(browser, baseURL, denied, async restricted => {
    await expect(restricted.locator(entry)).toHaveCount(0)
    await expect(dialog(restricted)).toHaveCount(0)
  })
  verify()
})
