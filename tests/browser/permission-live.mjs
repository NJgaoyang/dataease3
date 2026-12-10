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
let loadState
let reportStarted=0
const elapsed=()=>reportStarted?Math.max(0,Math.round(performance.now()-reportStarted)):0
function loadDiagnostic() {
  if(!loadState)return
  const {ids,rendered,verified,header,first,all,queryHttp,batchHttp,firstPaint}=loadState
  process.stdout.write('DASHBOARD LOAD charts='+ids.size+' rendered='+rendered.size+' verified='+verified.size+
    ' header_ms='+header+' first_ms='+first+' all_ms='+(all||elapsed())+
    ' query_http='+queryHttp+' batch_http='+batchHttp+' first_paint_ms='+firstPaint+' page_errors='+pageErrors+'\n')
}
try {
  const input = JSON.parse(fs.readFileSync(0, 'utf8'))
  expectedId=String(input.id)
  if(input.loadCharts) {
    const ids=new Set(input.loadCharts.map(String))
    if(![8,16,32].includes(ids.size)||ids.size!==input.loadCharts.length||
       [...ids].some(id=>!/^[1-9][0-9]{0,18}$/.test(id))||
       typeof input.regionKey!=='string'||typeof input.hiddenKey!=='string')throw Error('invalid load fixture')
    loadState={ids,rendered:new Set(),verified:new Set(),requests:new Map(),header:0,first:0,all:0,
      firstPaint:0,queryHttp:0,batchHttp:0,invalid:false}
  }
  if (!['direct','click'].includes(input.mode)) throw Error('invalid test mode')
  context = await browser.newContext({ baseURL: input.base, locale: 'zh-CN' })
  page = await context.newPage()
  page.on('pageerror', () => pageErrors++)
  const isCanvasRequest=request=>new URL(request.url()).pathname.endsWith('/dataVisualization/findById')
  page.on('request', request=>{
    if(isCanvasRequest(request))canvasRequests++
    if(!loadState||!reportStarted)return
    try {
      const path=new URL(request.url()).pathname
      if(!path.includes('/chartData/getData')||path.endsWith('/close'))return
      loadState.queryHttp++
      if(path.includes('/batch'))loadState.batchHttp++
      const items=request.postDataJSON()
      if(Array.isArray(items))for(const item of items) {
        const id=String(item.chart?.id)
        if(loadState.ids.has(id))loadState.requests.set(item.requestId,id)
      }
    } catch {}
  })
  page.on('requestfailed', request=>{if(isCanvasRequest(request))canvasRequestFailed++})
  page.on('response', async response => {
    try {
      const path=new URL(response.url()).pathname
      if (path.endsWith('/dataVisualization/tree')) treeHTTP=response.status()
      if(loadState&&reportStarted) {
        // Observe real browser chart responses, including progressive batch delivery.
        // Never log response bodies or field values.
        const verify=(item,idHint)=>{
          const dto=item?.data
          const id=String(dto?.id??idHint??'')
          if(!loadState.ids.has(id))return
          const data=dto?.data
          const rows=data?.tableRow
          const ok=item.code===0&&Array.isArray(rows)&&rows.length===1&&
            String(rows[0]?.[input.regionKey])==='A'&&
            rows.every(row=>!Object.hasOwn(row,input.hiddenKey)&&
              !Object.values(row).some(v=>v==='alpha'||v==='beta'))&&
            Array.isArray(data.fields)&&!data.fields.some(f=>f?.dataeaseName===input.hiddenKey)
          if(ok)loadState.verified.add(id)
          else loadState.invalid=true
        }
        if(path.endsWith('/chartData/getData')) {
          const body=response.request().postDataJSON()
          if(loadState.ids.has(String(body?.id)))verify(await response.json(),body.id)
        } else if(/\/chartData\/getData\/batch(?:\/start|\/poll)?$/.test(path)) {
          const envelope=await response.json()
          for(const item of envelope.data?.items||[])verify(item,loadState.requests.get(item.requestId))
        } else if(path.endsWith('/community/performance/client')&&response.ok()) {
          const events=response.request().postDataJSON()
          if(Array.isArray(events))for(const event of events) {
            if(String(event.reportId)!==expectedId)continue
            if(event.kind==='FIRST_PAINT'&&event.success===true&&event.stages?.charts>0) {
              loadState.firstPaint=Math.max(0,Math.round(event.elapsedMs))
            }
            const id=String(event.chartId)
            if(event.kind==='CHART_CLIENT'&&loadState.ids.has(id)) {
              if(event.success!==true)loadState.invalid=true
              else {
                loadState.rendered.add(id)
                if(!loadState.first)loadState.first=elapsed()
              }
            }
          }
        }
      }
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
  reportStarted=performance.now()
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
  if(loadState) {
    loadState.header=elapsed()
    stage='dashboard-first-chart'
    const deadline=performance.now()+120000
    const waitUntil=async (test)=>{
      while(!test()) {
        if(loadState.invalid||pageErrors||performance.now()>deadline)throw Error('dashboard load incomplete')
        await page.waitForTimeout(100)
      }
      if(loadState.invalid||pageErrors)throw Error('dashboard load failed')
    }
    // Wait for the initial visible cohort before scrolling offscreen charts.
    await waitUntil(()=>loadState.rendered.size>0&&loadState.verified.size>0)
    stage='dashboard-scroll-render'
    for(const id of loadState.ids) {
      const wrapper=page.locator('#wrapper-outer-id-'+id)
      const remaining=Math.max(1,Math.min(20000,deadline-performance.now()))
      await wrapper.scrollIntoViewIfNeeded({timeout:remaining})
      await waitUntil(()=>loadState.rendered.has(id)&&loadState.verified.has(id))
      await wrapper.locator('.chart-area.report-load-finish').waitFor({
        state:'visible',timeout:Math.max(1,Math.min(10000,deadline-performance.now()))
      })
    }
    stage='dashboard-complete'
    if(loadState.invalid||pageErrors||loadState.rendered.size!==loadState.ids.size||
       loadState.verified.size!==loadState.ids.size)throw Error('dashboard load failed')
    loadState.all=elapsed()
  }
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
  if(loadState)loadDiagnostic()
  process.stdout.write('BROWSER PASS stage=complete pageErrors='+pageErrors+'\n')
} catch (error) {
  if(loadState)loadDiagnostic()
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
