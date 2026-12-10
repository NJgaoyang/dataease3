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
let stage = "read-fixture"
let pageErrors = 0
let loginStatus = 0
let loginCode = null
let treeHTTP=0, canvasHTTP=0, canvasCode=null, loadError=0, routePanel=0, nodeVisible=0
let page
let expectedId, routeTarget=0, nodeDisabled=0, nodeSelected=0, canvasRequests=0, canvasAnyHTTP=0, canvasRequestFailed=0
let treeNode
try {
  const input = JSON.parse(fs.readFileSync(0, 'utf8'))
  expectedId=String(input.id)
  if (!['direct','click'].includes(input.mode)) throw Error('invalid test mode')
  context = await browser.newContext({ baseURL: input.base, locale: 'zh-CN' })
  page = await context.newPage()
  page.on('pageerror', () => pageErrors++)
  const isCanvasRequest=request=>new URL(request.url()).pathname.endsWith('/dataVisualization/findById')
  page.on('request', request=>{if(isCanvasRequest(request))canvasRequests++})
  page.on('requestfailed', request=>{if(isCanvasRequest(request))canvasRequestFailed++})
  page.on('response', async response => {
    try {
      const path=new URL(response.url()).pathname
      if (path.endsWith('/dataVisualization/tree')) treeHTTP=response.status()
      if (path.endsWith('/dataVisualization/findById')) {
        canvasAnyHTTP=response.status()
        const body=response.request().postDataJSON()
        if (String(body?.id)===String(input.id)) {
          canvasHTTP=response.status()
          canvasCode=(await response.json()).code
        }
      }
    } catch { /* Diagnostics must not expose network payloads. */ }
  })
  stage = 'open-login'
  await page.goto('/#/login', { waitUntil: 'domcontentloaded', timeout: 30000 })
  stage = 'login-form'
  const form = page.locator('.login-form')
  const password = form.locator('input[type=password]')
  await password.waitFor({ state: 'visible', timeout: 30000 })
  await form.locator('input[type=text]:visible').first().fill(input.account)
  await password.fill(input.password)
  stage = 'login-response'
  const [response] = await Promise.all([
    page.waitForResponse(r => r.url().includes('/login/localLogin'), {timeout:30000}),
    form.locator('button.submit').click()
  ])
  loginStatus = response.status()
  loginCode = (await response.json()).code
  if (loginStatus !== 200 || loginCode !== 0) throw Error('login')
  stage = 'login-navigation'
  await page.waitForFunction(() => !location.hash.includes('/login'), null, { timeout: 30000 })
  stage = 'workbench-ready'
  await page.locator('.header-flex').waitFor({state:'visible',timeout:30000})
  // Wait for a positive menu control, not merely the absence of the system menu.
  await page.locator('.header-flex').getByText(/^(仪表板|Dashboard|Dashboards)$/i).first()
    .waitFor({state:'visible',timeout:30000})
  stage = 'system-menu'
  const system = page.locator('.header-flex').getByText(/^(系统|系统管理|System|System Management)$/i)
  if (await system.count() && await system.first().isVisible()) throw Error('system menu visible')
  stage = 'open-report'
  // The role has panel menu READ, but no system-management menu permission.
  if(input.mode==='direct') {
    await page.goto('/#/panel/index?dvId=' + encodeURIComponent(input.id), { waitUntil: 'domcontentloaded' })
  } else {
    // Exercise the user-visible menu, then the exact permitted report in its tree.
    await page.locator('.header-flex').getByText(/^(仪表板|Dashboard|Dashboards)$/i).first().click()
  }
  stage = 'report-tree'
  treeNode=page.locator('.resource-area .label-tooltip').filter({hasText:input.name})
  await treeNode.waitFor({state:'visible',timeout:30000})
  nodeVisible=1
  if(input.mode==='click') {
    stage='report-click'
    await treeNode.click()
  }
  // Do not allow a successful click to conceal a failed direct URL test.
  stage = 'report-header'
  const head = page.locator('.preview-head')
  const title=head.locator('.canvas-name').filter({hasText:input.name})
  await Promise.race([
    title.waitFor({state:'visible',timeout:30000}),
    page.locator('.canvas-load-error').waitFor({state:'visible',timeout:30000})
  ])
  if (await page.locator('.canvas-load-error').isVisible()) throw Error('canvas initialization')
  await title.waitFor({state:'visible',timeout:5000})
  stage = 'canvas-load'
  if (await page.locator('.canvas-load-error').count()) throw Error('canvas load error')
  const edit = head.getByRole('button', {name:/^(编辑|Edit)$/i})
  const share = head.getByRole('button', {name:/^(分享|Share)$/i})
  stage = 'edit-button'
  if ((await edit.count() > 0) !== input.manage) throw Error('edit visibility')
  // Sharing may be globally disabled; the positive control must not silently pass.
  stage = 'share-button'
  if ((await share.count() > 0) !== input.manage) throw Error('share visibility')
  if (!input.manage) {
    stage = 'more-menu'
    await head.locator('.head-more-icon').click()
    await page.getByText(/^(刷新数据|Refresh Data)$/i, {exact:true}).first().waitFor({state:'visible',timeout:5000})
    stage = 'export-menu'
    const exportButton=page.getByText(/^(导出为|Export as)$/i,{exact:true})
    if (await exportButton.count() && await exportButton.first().isVisible()) throw Error('export visible')
  }
  // Context close discards local credentials. Backend fixture cleanup revokes all
  // sessions for the disposable user; no other user's session is affected.
  process.stdout.write('BROWSER PASS stage=complete pageErrors='+pageErrors+'\n')
} catch (error) {
  // Do not print browser exceptions: they can include URLs or account values.
  const kind = error?.name === 'TimeoutError' ? 'timeout' : 'assertion-or-runtime'
  // Fixed stage names and numeric HTTP/business codes only; no URL, payload,
  // selector exception, credential or browser storage output.
  const safeCode = typeof loginCode === 'number' ? loginCode : 'none'
  if (page) {
    try {loadError=Number(await page.locator('.canvas-load-error').isVisible())} catch {}
    try {
      const hash=new URL(page.url()).hash
      routePanel=Number(hash.startsWith('#/panel/index'))
      routeTarget=Number(new URLSearchParams(hash.split('?')[1]||'').get('dvId')===expectedId)
    } catch {}
    try {
      if(treeNode && await treeNode.count()===1) {
        const state=await treeNode.evaluate(el=>({
          disabled:!!el.closest('.node-disabled-custom')||el.closest('[role=treeitem]')?.getAttribute('aria-disabled')==='true',
          selected:!!el.closest('.is-current')
        }))
        nodeDisabled=Number(state.disabled)
        nodeSelected=Number(state.selected)
      }
    } catch {}
  }
  const safeCanvasCode=typeof canvasCode==='number'?canvasCode:'none'
  process.stdout.write('BROWSER FAIL stage='+stage+' kind='+kind+' loginHTTP='+loginStatus+' loginCode='+safeCode+' pageErrors='+pageErrors+' treeHTTP='+treeHTTP+' canvasHTTP='+canvasHTTP+' canvasCode='+safeCanvasCode+' loadError='+loadError+' routePanel='+routePanel+' nodeVisible='+nodeVisible+' routeTarget='+routeTarget+' nodeDisabled='+nodeDisabled+' nodeSelected='+nodeSelected+' canvasRequests='+canvasRequests+' canvasAnyHTTP='+canvasAnyHTTP+' canvasRequestFailed='+canvasRequestFailed+'\n')
  process.exitCode=1
} finally {
  if (context) await context.close()
  await browser.close()
}
