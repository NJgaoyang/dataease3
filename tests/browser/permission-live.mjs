// Real deployed UI smoke check. Read temporary test credentials from stdin;
// do not write browser storage, screenshots, traces, URLs or response bodies.
import fs from 'node:fs'
let chromium
try {
  ;({ chromium } = await import('@playwright/test'))
} catch {
  process.exit(2)
}
let browser
try {
  browser = await chromium.launch({ headless: true })
} catch {
  process.exit(2)
}
let context
try {
  const input = JSON.parse(fs.readFileSync(0, 'utf8'))
  context = await browser.newContext({ baseURL: input.base, locale: 'zh-CN' })
  const page = await context.newPage()
  await page.goto('/#/login', { waitUntil: 'domcontentloaded', timeout: 30000 })
  const password = page.locator('input[type=password]')
  await password.waitFor({ state: 'visible', timeout: 30000 })
  await page.locator('input:visible').first().fill(input.account)
  await password.fill(input.password)
  const login = page.waitForResponse(r => r.url().includes('/login/localLogin'))
  await page.getByRole('button', { name: /登\s*录|Login/i }).click()
  const response = await login
  if (response.status() !== 200 || (await response.json()).code !== 0) throw Error('login')
  await page.waitForFunction(() => !location.hash.includes('/login'), { timeout: 30000 })
  // The role has panel menu READ, but no system-management menu permission.
  await page.goto('/#/panel/index?dvId=' + encodeURIComponent(input.id), { waitUntil: 'domcontentloaded' })
  const head = page.locator('.preview-head')
  await head.locator('.canvas-name').filter({ hasText: input.name }).waitFor({state:'visible', timeout:30000})
  if (await page.locator('.canvas-load-error').count()) throw Error('canvas load error')
  const edit = head.getByRole('button', {name:/^(编辑|Edit)$/i})
  const share = head.getByRole('button', {name:/^(分享|Share)$/i})
  if ((await edit.count() > 0) !== input.manage) throw Error('edit visibility')
  // Sharing may be globally disabled; the positive control must not silently pass.
  if ((await share.count() > 0) !== input.manage) throw Error('share visibility')
  const system = page.getByText(/^(系统管理|System Management)$/i, {exact:true})
  if (await system.count() && await system.first().isVisible()) throw Error('system menu visible')
  if (!input.manage) {
    await head.locator('.head-more-icon').click()
    await page.getByText(/^(刷新数据|Refresh Data)$/i, {exact:true}).first().waitFor({state:'visible',timeout:5000})
    const exportButton=page.getByText(/^(导出为|Export as)$/i,{exact:true})
    if (await exportButton.count() && await exportButton.first().isVisible()) throw Error('export visible')
  }
  // Context close discards local credentials. Backend fixture cleanup revokes all
  // sessions for the disposable user; no other user's session is affected.
  process.stdout.write('browser assertions passed\n')
} catch {
  // Do not print browser exceptions: they can include URLs or account values.
  process.exitCode=1
} finally {
  if (context) await context.close()
  await browser.close()
}
