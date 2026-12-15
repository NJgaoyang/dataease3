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
  // The centered dialog must reserve independent space for long conversations.
  const layout = await drawer.boundingBox()
  const viewport = page.viewportSize()
  expect(layout && viewport).toBeTruthy()
  expect(Math.abs(layout.x + layout.width / 2 - viewport.width / 2)).toBeLessThan(12)
  await expect(drawer.locator('.assistant-sidebar')).toBeVisible()
  await expect(drawer.locator('.assistant-conversation')).toBeVisible()
  await expect(drawer.locator('details.help-card')).not.toHaveAttribute('open', '')
  await expect(drawer.locator('.assistant-composer')).toBeVisible()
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

// Optional, explicitly configured small synthetic datasets. No credentials or row contents
// are emitted to logs; both data sources must contain fewer than 50 groups.
test('跨数据集分组联合计算按授权维度对齐并检查实际结果', async ({ page }) => {
  const current = process.env.AI_REPORT_COMPARE_CURRENT_DATASET
  const baseline = process.env.AI_REPORT_COMPARE_BASELINE_DATASET
  const currentField = process.env.AI_REPORT_COMPARE_CURRENT_FIELD
  const baselineField = process.env.AI_REPORT_COMPARE_BASELINE_FIELD
  const currentKey = process.env.AI_REPORT_COMPARE_CURRENT_KEY
  const baselineKey = process.env.AI_REPORT_COMPARE_BASELINE_KEY
  const expectedKey = process.env.AI_REPORT_COMPARE_EXPECTED_KEY
  const expectedValue = process.env.AI_REPORT_COMPARE_EXPECTED_DIFFERENCE
  test.skip(!current || !baseline || !currentField || !baselineField || !currentKey || !baselineKey ||
    expectedKey === undefined || expectedValue === undefined, 'Provide a known small authorized grouped fixture and exact expected result')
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
  await drawer.getByRole('switch').click()
  for (const [index,dataset,field,key] of [[0,current,currentField,currentKey],[1,baseline,baselineField,baselineKey]]) {
    const operand = drawer.locator('.comparison > .operand').nth(index)
    await operand.getByPlaceholder('选择授权数据集').click()
    await page.getByRole('option',{name:dataset,exact:true}).click()
    await operand.getByPlaceholder('选择指标字段').click()
    await page.getByRole('option',{name:field,exact:true}).click()
    await operand.getByPlaceholder('选择对齐维度').click()
    await page.getByRole('option',{name:key,exact:true}).click()
  }
  const compare=drawer.getByRole('button',{name:'查询并对比'})
  await expect(compare).toBeDisabled()
  await drawer.getByRole('checkbox',{name:/我已确认两项指标口径/}).check()
  const response=page.waitForResponse(response=>response.request().method()==='POST'&&
    new URL(response.url()).pathname.endsWith('/ai/report/compare/group'),{timeout:120000})
  await compare.click()
  const reply=await response
  expect(reply.ok()).toBeTruthy()
  const body=await reply.json()
  expect(String(body.code)==='0'&&body.data?.operation==='difference'&&Array.isArray(body.data?.rows)).toBeTruthy()
  const row=body.data.rows.find(row=>row.key===expectedKey)
  // Boolean assertions avoid printing fixture data to the runner.
  expect(!!row&&row.currentPresent&&row.baselinePresent&&row.calculated===expectedValue).toBeTruthy()
  await expect(drawer.locator('.comparison .result .ed-table')).toBeVisible()
  expect(unexpected).toBeFalsy()
})

// Explicit three-operand scalar fixture. No model calls or writes; exact expected decimal.
test('三指标组合公式通过真实授权汇总查询计算', async ({page}) => {
  const sources = ['A','B','C'].map(alias => [
    process.env['AI_REPORT_COMBINATION_'+alias+'_DATASET'],
    process.env['AI_REPORT_COMBINATION_'+alias+'_FIELD']
  ])
  const expected=process.env.AI_REPORT_COMBINATION_EXPECTED
  test.skip(sources.some(([dataset,field])=>!dataset||!field)||expected===undefined,
    'Provide three authorized test operands and exact expected (A-B)/C*100 result')
  let unexpected=false
  page.on('request',request=>{
    const path=new URL(request.url()).pathname
    if(request.method()==='POST'&&(/\/ai\/conversations(?:\/|$)/.test(path)||path.endsWith('/ai/report/drafts')))
      unexpected=true
  })
  await page.goto('/#/workbranch/index')
  await page.getByRole('button',{name:/AI 报表助手/}).click()
  const drawer=page.getByRole('dialog',{name:'AI 报表助手'})
  await drawer.getByRole('button',{name:'跨数据集指标对比'}).click()
  await drawer.getByRole('checkbox',{name:/自定义组合公式/}).check()
  for(const [index,[dataset,field]] of sources.entries()){
    const operand=drawer.locator('.comparison > .operand').nth(index)
    await operand.getByPlaceholder('选择授权数据集').click()
    await page.getByRole('option',{name:dataset,exact:true}).click()
    await operand.getByPlaceholder('选择指标字段').click()
    await page.getByRole('option',{name:field,exact:true}).click()
  }
  const run=drawer.getByRole('button',{name:'查询并对比'})
  await expect(run).toBeDisabled()
  await drawer.getByRole('checkbox',{name:/我已确认所有指标口径/}).check()
  const response=page.waitForResponse(response=>response.request().method()==='POST'&&
    new URL(response.url()).pathname.endsWith('/ai/report/compare/combination'),{timeout:120000})
  await run.click()
  const reply=await response
  expect(reply.ok()).toBeTruthy()
  const body=await reply.json()
  expect(String(body.code)==='0'&&body.data?.rows?.length===1&&
    body.data.rows[0].values?.length===3&&body.data.rows[0].calculated===expected).toBeTruthy()
  await expect(drawer.locator('.comparison .result')).toContainText('组合计算')
  expect(unexpected).toBeFalsy()
})

// Existing published test dashboard: read the saved definition, not a supplied client formula.
// Use a known synthetic fixture and do not create/publish/delete anything in this read-only test.
test('已发布的组合指标组件按保存配置重新查询', async ({ page, baseURL }) => {
  const path=process.env.AI_REPORT_SAVED_COMBINATION_PATH
  const title=process.env.AI_REPORT_SAVED_COMBINATION_TITLE
  const expected=process.env.AI_REPORT_SAVED_COMBINATION_EXPECTED
  test.skip(!path||!title||expected===undefined,'Provide an existing published synthetic combination dashboard and exact expected scalar')
  const url=new URL(path,baseURL)
  expect(url.origin===new URL(baseURL).origin).toBeTruthy()
  let writes=false
  page.on('request',request=>{
    const pathname=new URL(request.url()).pathname
    if(request.method()==='POST'&&(/\/ai\/conversations(?:\/|$)/.test(pathname)||
      pathname.endsWith('/ai/report/drafts')||/\/ai\/report\/combination-canvas\/stage\//.test(pathname)))writes=true
  })
  await page.goto(url.toString())
  const component=page.locator('.combination-component').filter({hasText:title}).first()
  await expect(component).toBeVisible()
  const query=page.waitForResponse(response=>response.request().method()==='POST'&&
    new URL(response.url()).pathname.endsWith('/ai/report/combination-canvas/query'),{timeout:120000})
  await component.getByRole('button',{name:'查询最新数据'}).click()
  const response=await query
  expect(response.ok()).toBeTruthy()
  const input=response.request().postDataJSON()
  expect(Object.keys(input).sort()).toEqual(['canvasId','componentId','draft'])
  expect(input.draft).toBe(false)
  const body=await response.json()
  expect(String(body.code)==='0'&&body.data?.result?.rows?.length===1&&
    body.data.result.rows[0].calculated===expected).toBeTruthy()
  await expect(component.locator('.number')).toBeVisible()
  expect(writes).toBeFalsy()
})

test('授权明细关联按原生查询执行且只返回完整有界结果', async ({page}) => {
  const leftDataset=process.env.AI_REPORT_JOIN_LEFT_DATASET
  const rightDataset=process.env.AI_REPORT_JOIN_RIGHT_DATASET
  const leftKey=process.env.AI_REPORT_JOIN_LEFT_KEY
  const rightKey=process.env.AI_REPORT_JOIN_RIGHT_KEY
  const expected=process.env.AI_REPORT_JOIN_EXPECTED_ROWS
  test.skip(!leftDataset||!rightDataset||!leftKey||!rightKey||expected===undefined,
    'Provide two small authorized synthetic datasets, exact key names and expected inner join row count')
  await page.goto('/#/workbranch/index')
  await page.getByRole('button',{name:/AI 报表助手/}).click()
  const drawer=page.getByRole('dialog',{name:'AI 报表助手'})
  await drawer.getByRole('button',{name:'跨数据集明细关联'}).click()
  for(const [index,[dataset,key]] of [[leftDataset,leftKey],[rightDataset,rightKey]].entries()){
    const side=drawer.locator('.detail-join > .side').nth(index)
    await side.getByPlaceholder('选择授权数据集').click()
    await page.getByRole('option',{name:dataset,exact:true}).click()
    await side.getByPlaceholder('选择关联键').click()
    await page.getByRole('option',{name:key,exact:true}).click()
  }
  const run=drawer.getByRole('button',{name:'查询并关联'})
  await expect(run).toBeDisabled()
  await drawer.getByRole('checkbox',{name:/我已确认关联字段/}).check()
  const response=page.waitForResponse(response=>response.request().method()==='POST'&&
    new URL(response.url()).pathname.endsWith('/ai/report/detail-join'),{timeout:120000})
  await run.click()
  const reply=await response
  expect(reply.ok()).toBeTruthy()
  const body=await reply.json()
  expect(String(body.code)==='0'&&body.data?.rows?.length===Number(expected)&&
    body.data.leftRows<50&&body.data.rightRows<50&&body.data.rows.every(row=>row.matched)).toBeTruthy()
  await expect(drawer.locator('.detail-join')).toContainText('关联结果 '+expected+' 行')
})

// Optional published grouped fixture; must be an isolated test dashboard and
// authorized user with export rights to the dashboard and all operands.
test('已发布组合指标分组筛选及服务端Excel导出', async ({page,baseURL}) => {
  const path=process.env.AI_REPORT_SAVED_GROUP_PATH
  const title=process.env.AI_REPORT_SAVED_GROUP_TITLE
  const key=process.env.AI_REPORT_SAVED_GROUP_KEY
  const expected=process.env.AI_REPORT_SAVED_GROUP_EXPECTED
  test.skip(!path||!title||!key||expected===undefined,'Provide published grouped fixture, exact group key and value')
  const url=new URL(path,baseURL)
  expect(url.origin===new URL(baseURL).origin).toBeTruthy()
  await page.goto(url.toString())
  const component=page.locator('.combination-component').filter({hasText:title}).first()
  await expect(component).toBeVisible()
  const endpoint='/ai/report/combination-canvas/query'
  const initial=page.waitForResponse(response=>response.request().method()==='POST'&&new URL(response.url()).pathname.endsWith(endpoint),{timeout:120000})
  await component.getByRole('button',{name:'查询最新数据'}).click()
  expect((await initial).ok()).toBeTruthy()
  const filtered=page.waitForResponse(response=>response.request().method()==='POST'&&new URL(response.url()).pathname.endsWith(endpoint),{timeout:120000})
  await component.getByRole('button',{name:key,exact:true}).click()
  const response=await filtered
  expect(response.ok()).toBeTruthy()
  const input=response.request().postDataJSON()
  expect(input.groupKey===key&&input.draft===false).toBeTruthy()
  const body=await response.json()
  expect(String(body.code)==='0'&&body.data?.result?.rows?.length===1&&
    body.data.result.rows[0].key===key&&body.data.result.rows[0].calculated===expected).toBeTruthy()
  await expect(component).toContainText('当前分组指标构成')
  const exported=page.waitForResponse(response=>response.request().method()==='POST'&&
    new URL(response.url()).pathname.endsWith('/ai/report/combination-canvas/export'),{timeout:120000})
  const download=page.waitForEvent('download',{timeout:120000})
  await component.getByRole('button',{name:'导出 Excel'}).click()
  const file=await exported
  expect(file.ok()&&file.headers()['content-type'].includes('spreadsheetml')).toBeTruthy()
  expect(file.request().postDataJSON().groupKey===key).toBeTruthy()
  const bytes=await file.body()
  expect(bytes[0]===0x50&&bytes[1]===0x4b).toBeTruthy()
  await (await download).delete()
})
