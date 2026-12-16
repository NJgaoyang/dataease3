const { test, expect } = module.require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const { readFileSync } = module.require('node:fs')
const path = module.require('node:path')
const { parse, compileScript, compileStyleAsync } = module.require('@vue/compiler-sfc')
const ts = module.require('typescript')

const src = path.resolve(__dirname, '../../../src')
const filename = path.join(src, 'views/chart/components/views/components/MobileMetricRows.vue')
const { descriptor } = parse(readFileSync(filename, 'utf8'), { filename })
const id = 'data-v-metric'
const compile = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
const helper = compile(readFileSync(path.join(src, 'utils/mobileTablePresentation.ts'), 'utf8'))
const component = compile(compileScript(descriptor, { id, inlineTemplate: true }).content)
test.beforeEach(async ({ page }) => {
  const style = await compileStyleAsync({
    filename,
    id,
    source: descriptor.styles[0].content,
    preprocessLang: 'less',
    scoped: true
  })
  expect(style.errors).toEqual([])
  await page.setContent('<div id="app"></div>')
  await page.addStyleTag({
    content:
      'body {font:14px Arial,sans-serif;margin:0} #app {container-type:inline-size;margin:0 25px} ' +
      style.code
  })
  await page.addScriptTag({ path: require.resolve('vue/dist/vue.runtime.global.prod.js') })
  await page.addScriptTag({
    content: `
    const utils={},moduleComponent={}
    ;((exports)=>{${helper}})(utils)
    const i18n={useI18n:()=>({t:(k,v)=>({'common.detail':'详情','chart.total_show':'总计','visualization.mobile_back_to_total':'返回总计','visualization.mobile_city_count':v?.count+' 个城市'}[k])})}
    ;((exports,require)=>{${component}})(moduleComponent, name=>name==='vue'?Vue:name==='@/hooks/web/useI18n'?i18n:utils)
    moduleComponent.default.__scopeId='${id}'
    const measures=['收入','利润率','用户数'].map((label,i)=>({label,key:String(i),id:String(i)}))
    const table={dimensions:[],measures}
    window.state=Vue.reactive({metricCardStyle:'color',value:'12,345,678.90'})
    Vue.createApp({render:()=>Vue.h(moduleComponent.default,{
      table:state.table||table,summary:state.summary,rows:state.rows||[{0:state.value,1:state.secondary||'-12.3400%',2:'0'}],chartId:'test',
      settings:{metricCards:true,metricCardStyle:state.metricCardStyle},formatValue:(row,field)=>row[field.key]
    })}).mount('#app')
  `
  })
})

const size = el => el.evaluate(node => parseFloat(getComputedStyle(node).fontSize))
const lines = el =>
  el.evaluate(node => {
    const range = document.createRange()
    range.selectNodeContents(node)
    return range.getClientRects().length
  })
test('A 和 C 逐项缩小，宽度恢复或数值变短后字号恢复，保留千分位和小数', async ({ page }) => {
  const values = page.locator('strong')
  const amount = values.first()
  for (const style of ['color', 'simple']) {
    await page.evaluate(style => {
      state.metricCardStyle = style
      state.value = '12,345,678.90'
    }, style)
    await expect.poll(() => size(amount)).toBeLessThan(21)
    expect(await size(amount)).toBeGreaterThanOrEqual(12)
    await expect.poll(() => lines(amount)).toBe(1)
    await expect(values).toHaveText(['12,345,678.90', '-12.3400%', '0'])
    expect(await size(values.last())).toBe(21)
    if (style === 'color') await expect(page.locator('svg').first()).toBeHidden()
    await page.setViewportSize({ width: 700, height: 720 })
    await expect.poll(() => size(amount)).toBe(21)
    await page.setViewportSize({ width: 375, height: 720 })
    await expect.poll(() => size(amount)).toBeLessThan(21)
    await page.evaluate(() => (state.value = '568'))
    await expect.poll(() => size(amount)).toBe(21)
    if (style === 'color') await expect(page.locator('svg').first()).toBeVisible()
  }
})
test('B 的核心和明细独立缩放，达到下限后允许换行且不截断', async ({ page }) => {
  const long = '-12,345,678,901,234,567.8900'
  await page.evaluate(value => {
    state.metricCardStyle = 'focus'
    state.value = value
  }, long)
  const primary = page.locator('.primary-metric strong')
  const detail = page.locator('.mobile-metric-card strong').first()
  await page.evaluate(() => (state.secondary = '-12,345,678,901.00000%'))
  await expect.poll(() => size(detail)).toBeLessThan(16)
  expect(await lines(detail)).toBe(1)
  await expect(detail).toHaveText('-12,345,678,901.00000%')
  await expect.poll(() => size(primary)).toBeLessThan(28)
  expect(await lines(primary)).toBe(1)
  await expect(primary).toHaveText(long)
  await page.evaluate(() => (state.value = '1'.repeat(80) + '.000001'))
  await expect.poll(() => size(primary)).toBe(12)
  expect(await lines(primary)).toBeGreaterThan(1)
  await expect(primary).toHaveText('1'.repeat(80) + '.000001')
  expect(await page.evaluate(() => document.body.scrollWidth <= innerWidth)).toBe(true)
  await page.evaluate(() => (state.value = '9.50'))
  await expect.poll(() => size(primary)).toBe(28)
})

test('两座城市默认总计，详情可往返，单城筛选后取消总计，三种样式一致', async ({ page }) => {
  for (const style of ['color', 'focus', 'simple']) {
    await page.evaluate(style => {
      state.metricCardStyle = style
      state.table = { dimensions: [{ key: 'city', label: '城市' }], measures }
      state.rows = [
        { city: '南京市', 0: '568', 1: '8%', 2: '0' },
        { city: '上海市', 0: '12', 1: '5%', 2: '45' }
      ]
      state.summary = { count: 2, row: { 0: '580', 1: '—', 2: '45' } }
    }, style)
    const bar = page.locator('.city-summary-bar')
    await expect(bar).toContainText('总计')
    await expect(bar).toContainText('2 个城市')
    await expect(page.locator('strong')).toHaveText(['580', '—', '45'])
    await expect(page.locator('.mobile-entity-title')).toHaveCount(0)
    await expect(page.locator('.mobile-metric-card').first()).toBeDisabled()
    await bar.getByRole('button', { name: '详情' }).click()
    await expect(page.locator('.mobile-entity-title')).toHaveText(['城市：南京市', '城市：上海市'])
    await expect(page.locator('strong')).toHaveText(['568', '8%', '0', '12', '5%', '45'])
    await bar.getByRole('button', { name: '返回总计' }).click()
    await expect(page.locator('.mobile-entity-card')).toHaveCount(1)
    await bar.getByRole('button', { name: '详情' }).click()
    await page.evaluate(() => {
      state.summary = undefined
      state.rows = state.rows.slice(0, 1)
    })
    await expect(bar).toHaveCount(0)
    await expect(page.locator('.mobile-entity-title')).toHaveText('城市：南京市')
    await expect(page.locator('.mobile-metric-card').first()).toBeEnabled()
  }
})

test('手机标题输入和 Tab 切换，普通表和带总计的表都保留指标卡', async ({ page }) => {
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  const file = path.join(
    src,
    'views/chart/components/editor/editor-style/components/TitleSelector.vue'
  )
  const title = parse(readFileSync(file, 'utf8'), { filename: file }).descriptor
  const selector = compile(
    compileScript(title, { id: 'data-v-editor', inlineTemplate: true }).content
  )
  const pages = compile(readFileSync(path.join(src, 'hooks/web/useMobileCardPages.ts'), 'utf8'))
  const tabs = parse(readFileSync(path.join(src, 'custom-component/de-tabs/Component.vue'), 'utf8'))
    .descriptor.scriptSetup.content
  const activate = compile(
    tabs.slice(tabs.indexOf('const activatedTabs ='), tabs.indexOf('const tabsAreaScroll ='))
  )
  await page.addScriptTag({
    path: require.resolve('element-plus-secondary/dist/index.full.min.js')
  })
  await page.addScriptTag({ path: require.resolve('lodash/lodash.min.js') })
  await page.addScriptTag({ path: require.resolve('decimal.js') })
  await page.addScriptTag({
    content: `
    const editor={},paging={}
    const stubs={
      dvMainStoreWithOut:()=>({mobileInPc:Vue.ref(true),batchOptStatus:Vue.ref(false)}),
      storeToRefs:store=>store,useAppearanceStoreWithOut:()=>({fontList:[]}),
      CHART_FONT_FAMILY:[],CHART_FONT_LETTER_SPACE:[],DEFAULT_TITLE_STYLE:{show:true},
      useI18n:()=>({t:key=>key}),default:{render:()=>null}
    }
    const resolve=name=>({'decimal.js':{default:Decimal},vue:Vue,'element-plus-secondary':ElementPlusSecondary,'lodash-es':_}[name]||stubs)
    ;((exports,require)=>{${selector}})(editor,resolve)
    ;((exports,require)=>{${pages}})(paging,resolve)
    document.querySelector('#app').hidden=true
    const panel=document.createElement('div')
    document.body.appendChild(panel)
    const {h,ref,computed,watch}=Vue
    const city={id:'c',name:'城市',dataeaseName:'city',deType:0}
    const measure={id:'n',name:'用户数',dataeaseName:'count',deType:2}
    const charts=[false,true].map((showSummary,i)=>({
      id:'t'+i,type:'table-normal',title:'汇总表',customStyle:{text:{show:true}},
      customAttr:{basicStyle:{showSummary},tableHeader:{showIndex:true}},
      xAxis:[city],yAxis:[measure],data:{fields:[city,measure],tableRow:[
        {city:'南京',count:10+i},{city:'上海',count:20+i}
      ]}
    }))
    const child={props:['chart'],setup(props){
      const model=computed(()=>utils.resolveMobileTable(props.chart,2,true))
      const cards=paging.useMobileCardPages(model)
      return ()=>model.value.mode==='table'?h('table'):h(moduleComponent.default,{
        table:model.value,rows:cards.rows.value,summary:cards.summary.value,chartId:props.chart.id,
        settings:{metricCards:true,metricCardStyle:'color'},formatValue:(row,field)=>row[field.key]
      })
    }}
    Vue.createApp({setup(){
      const router={currentRoute:ref({query:{}})}
      const element=ref({editableTabsValue:'t0'})
      ${activate}
      initActivatedTab()
      const views=ref(charts)
      const current=computed(()=>views.value.find(v=>v.id===element.value.editableTabsValue))
      return ()=>h('main',[
        ...views.value.map(v=>h('button',{onClick:()=>element.value.editableTabsValue=v.id},v.id)),
        h(editor.default,{chart:current.value,onOnTextChange:value=>current.value.customStyle.text=value}),
        ...views.value.filter(v=>isTabActivated(v.id)).map(v=>h('section',{key:v.id,hidden:v!==current.value},[
          h('output',v.customStyle.text.mobileTitle||v.title),h(child,{chart:v})
        ]))
      ])
    }}).use(ElementPlusSecondary.default).mount(panel)
  `
  })
  const text = page.locator('main input[placeholder="汇总表"]')
  const output = page.locator('main output:visible')
  await text.fill('在租用户统计')
  await expect(output).toHaveText('在租用户统计')
  await page.getByRole('button', { name: 't1' }).click()
  await expect(text).toHaveValue('')
  await text.fill('用户日报统计')
  for (const index of [1, 0, 1, 0]) {
    await page.getByRole('button', { name: 't' + index }).click()
    await expect(text).toHaveValue(index ? '用户日报统计' : '在租用户统计')
    await expect(output).toHaveText(index ? '用户日报统计' : '在租用户统计')
    await expect(page.locator('main .mobile-metric-card:visible strong')).toHaveText(
      index ? '32' : '30'
    )
    await expect(page.locator('main table')).toHaveCount(0)
  }
  await text.fill('')
  await expect(output).toHaveText('汇总表')
  expect(errors).toEqual([])
})
