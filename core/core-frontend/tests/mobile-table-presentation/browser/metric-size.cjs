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
    const i18n={useI18n:()=>({t:(k,v)=>({'common.detail':'详情','chart.total_show':'总计','visualization.mobile_update_time':'数据更新','visualization.mobile_back_to_total':'返回总计','visualization.mobile_city_count':v?.count+' 个城市'}[k])})}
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

test('手机总计紧跟下一区块，详情展开、切换 Tab、筛选和旋转后按内容重新排版', async ({ page }) => {
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  const read = file => readFileSync(path.join(src, file), 'utf8')
  const preview = read('components/data-visualization/canvas/DePreview.vue')
  const renderStyle = preview.slice(
    preview.indexOf('const getShapeItemShowStyle ='),
    preview.indexOf('const curGap =')
  )
  await page.addStyleTag({
    content: `
    #report {position:relative;height:620px;overflow:auto}
    .mobile-table-cards {overflow:auto;container-type:inline-size;height:100%}
    .tab-pane {position:relative;height:calc(100% - 100px)}
    .mobile-metric-body {display:flow-root}
    [data-mobile-card-row] {position:absolute;width:100%}
  `
  })
  await page.addScriptTag({
    content: `
    const layout={},auto={}
    ;((exports)=>{${compile(read('utils/mobileReportLayout.ts'))}})(layout)
    ;((exports,require)=>{${compile(
      read('hooks/web/useMobileCardHeight.ts')
    )}})(auto,key=>key==='vue'?Vue:layout)
    document.querySelector('#app').hidden=true
    const root=document.createElement('div')
    document.body.appendChild(root)
    const {h,ref,reactive,computed}=Vue
    const cityRows=Array.from({length:22},(_,i)=>({city:'城市'+i,0:100+i,1:200+i,2:300+i}))
    const chart=id=>({id,component:'UserView',y:1,sizeY:22,isShow:true})
    const tabs=['a','b'].map(name=>({name,componentData:[chart(name)]}))
    const users=reactive({id:'users',component:'DeTabs',y:4,sizeY:25,editableTabsValue:'a',propValue:tabs})
    const query={id:'filter',component:'VQuery',y:1,sizeY:3,propValue:[{visible:true}]}
    const data=reactive([query,users,{id:'orders',component:'DeTabs',y:29,sizeY:20}])
    const current=ref(22)
    window.reportState={users,current,data}
    const card={props:['id'],setup(props){
      const {body}=auto.useMobileCardHeight(()=>props.id)
      const count=computed(()=>props.id==='a'?current.value:1)
      const total=computed(()=>count.value>1?{row:cityRows[0],count:count.value}:undefined)
      return ()=>h('div',{class:'mobile-table-cards',id:props.id,style:{display:users.editableTabsValue===props.id?'block':'none'}},
        h('div',{ref:body,class:'mobile-metric-body'},h(moduleComponent.default,{
          table:{dimensions:[{key:'city',label:'城市'}],measures},rows:cityRows.slice(0,count.value),
          summary:total.value,chartId:props.id,settings:{metricCards:true,metricCardStyle:state.metricCardStyle},
          formatValue:(row,field)=>row[field.key]
        })))
    }}
    const pane={props:['tab'],setup(props){
      const el=ref()
      const rows=auto.useMobileCardRows(()=>layout.mobileFilterLayout(props.tab.componentData),
        ()=>20,()=>el.value,()=>'users--'+props.tab.name,()=>20)
      return ()=>{
        const id=props.tab.name
        const size=rows.value.get(id)?.height || 440
        return h('div',{ref:el,class:'tab-pane',style:{display:users.editableTabsValue===id?'block':'none'}},
          h('div',{'data-mobile-card-row':id,style:{height:size+'px'}},h(card,{id})))
      }
    }}
    Vue.createApp({setup(){
      const report=ref()
      const mobileLayout=computed(()=>layout.mobileFilterLayout(data))
      const cellHeight=ref(20),cellWidth=ref(5),curGap=ref(0),fillTabTable=ref(false),dvInfo=ref({type:'dashboard'})
      const cardSlots=ref(new Map()),fitQueryRows=(_,s)=>s
      const getShapeItemStyle=(item,grid)=>({top:(item.y-1)*grid.cellHeight+'px',height:item.sizeY*grid.cellHeight+'px'})
      const mobileCardRows=auto.useMobileCardRows(()=>mobileLayout.value,()=>cellHeight.value,()=>report.value,()=>"canvas-main",()=>20)
      ${renderStyle}
      return ()=>h('div',{ref:report,id:'report'},mobileLayout.value.charts.map(item=>h('div',{
        'data-mobile-card-row':item.id,id:item.id,style:getShapeItemShowStyle(item)
      },item.id==='users'?[h('header',{style:{height:'100px'}},'用户'),...tabs.map(tab=>h(pane,{tab,key:tab.name}))]:'订单')))
    }}).mount(root)
  `
  })
  const gap = () =>
    page.evaluate(
      () =>
        document.querySelector('#orders').offsetTop -
        document.querySelector('.mobile-table-cards:not([style*="none"]) .mobile-metric-body')
          .offsetHeight -
        100
    )
  const height = () => page.locator('#users').evaluate(el => el.offsetHeight)
  const top = () => page.locator('#orders').evaluate(el => el.offsetTop)
  for (const style of ['color', 'focus', 'simple']) {
    await page.evaluate(style => {
      state.metricCardStyle = style
      reportState.current.value = 22
    }, style)
    await expect.poll(gap).toBe(0)
    const compact = await height()
    expect(compact).toBeLessThan(500)
    await page.getByRole('button', { name: '详情', exact: true }).click()
    await expect.poll(top).toBe(620)
    await expect.poll(height).toBe(620)
    expect(await page.locator('#a').evaluate(el => el.scrollHeight > el.clientHeight)).toBe(true)
    await page.evaluate(() => (reportState.users.editableTabsValue = 'b'))
    await expect.poll(gap).toBe(0)
    await page.evaluate(() => (reportState.users.editableTabsValue = 'a'))
    await expect.poll(top).toBe(620)
    await page.getByRole('button', { name: '返回总计' }).click()
    await expect.poll(top).toBe(compact)
    await page.evaluate(() => (reportState.current.value = 1))
    await expect.poll(gap).toBe(0)
  }
  await page.setViewportSize({ width: 282, height: 600 })
  await expect.poll(gap).toBe(0)
  await page.evaluate(() =>
    reportState.data.push({ id: 'side', component: 'VText', y: 4, sizeY: 5 })
  )
  await expect.poll(top).toBe(500)
  expect(await page.evaluate(() => reportState.users.sizeY)).toBe(25)
  expect(errors).toEqual([])
})

test('22 城市只取首批和全量统计，滑到底部才取下一批，收起后不会续取', async ({ page }) => {
  const requests = []
  await page.route('https://cards.test/list*', async route => {
    const url = new URL(route.request().url())
    const number = Number(url.searchParams.get('page'))
    requests.push(number)
    const rows = Array.from({ length: number === 3 ? 2 : 10 }, (_, idx) => {
      const n = (number - 1) * 10 + idx + 1
      return { city: '城市' + n, 0: n, 1: n, 2: n }
    })
    await route.fulfill({
      json: {
        rows,
        citySummary:
          number === 1
            ? { cityKey: 'city', count: 22, total: 22, row: { 0: '253', 1: '253', 2: '253' } }
            : undefined
      },
      headers: { 'access-control-allow-origin': '*' }
    })
  })
  const paging = compile(readFileSync(path.join(src, 'hooks/web/useMobileCardPages.ts'), 'utf8'))
  await page.addScriptTag({ path: require.resolve('decimal.js') })
  await page.addScriptTag({
    content: `
    const paging={}
    ;((exports,require)=>{${paging}})(paging,k=>k==='vue'?Vue:{default:Decimal})
    document.querySelector('#app').hidden=true
    const mount=document.createElement('div')
    document.body.appendChild(mount)
    const {h,shallowRef}=Vue
    const fetchPage=async page=>(await fetch('https://cards.test/list?page='+page)).json()
    Vue.createApp({setup(){
      const model=shallowRef(null)
      const pages=paging.useMobileCardPages(model)
      fetchPage(1).then(first=>{
        model.value={...first,cityKey:'city',mode:'card-list',dimensions:[{key:'city',label:'城市'}],measures:measures.map(m=>({...m,additive:true}))}
        pages.reset({total:22,pageSize:10,current:()=>true,fetch:async page=>(await fetchPage(page)).rows})
      })
      return ()=>h('main',{style:'height:380px;overflow:auto;container-type:inline-size',onScroll:pages.scroll},
        model.value?[h(moduleComponent.default,{table:model.value,chartId:'test',summary:pages.summary.value,rows:pages.rows.value,
          settings:{metricCards:true},formatValue:(r,f)=>r[f.key]},{
          default:()=>pages.more.value?h('div',{ref:pages.tail},'正在加载'):null
        })]:[])
    }}).mount(mount)
  `
  })
  const scroll = () =>
    page.locator('main').evaluate(el => {
      el.scrollTop = el.scrollHeight
      for (let i = 0; i < 4; i++) el.dispatchEvent(new Event('scroll'))
    })
  const cities = page.locator('main .mobile-entity-title')
  const bar = page.locator('main .city-summary-bar')
  await expect(bar).toContainText('22 个城市')
  await expect(page.locator('main strong').first()).toHaveText('253')
  await scroll()
  expect(requests).toEqual([1])
  await bar.getByRole('button', { name: '详情' }).click()
  await expect(cities).toHaveCount(10)
  expect(requests).toEqual([1])
  await scroll()
  await expect(cities).toHaveCount(20)
  await bar.getByRole('button', { name: '返回总计' }).click()
  await expect(cities).toHaveCount(0)
  await scroll()
  expect(requests).toEqual([1, 2])
  await bar.getByRole('button', { name: '详情' }).click()
  await expect(cities).toHaveCount(20)
  await scroll()
  await expect(cities).toHaveCount(22)
  await scroll()
  expect(requests).toEqual([1, 2, 3])
})

test('同一 Tab 内空卡片、普通表格和图表随数据伸缩，分页和下方组件不被覆盖', async ({ page }) => {
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  const read = file => readFileSync(path.join(src, file), 'utf8')
  const chart = read('views/chart/components/views/components/ChartComponentS2.vue')
  const measure = chart.slice(
    chart.indexOf('const initScroll = () => {'),
    chart.indexOf('  if (scrollTimer)', chart.indexOf('const initScroll = () => {'))
  )
  await page.addScriptTag({ path: path.resolve(src, '../node_modules/@antv/s2/dist/s2.min.js') })
  await page.addStyleTag({
    content: `
    #report {position:relative;height:600px;overflow:auto}
    #pane {position:relative;height:calc(100% - 70px);overflow:auto}
    [data-mobile-card-row] {position:absolute;width:100%}
    .card-body {overflow:auto;height:100%}
    #sheet-box {height:calc(100% - 32px);overflow:hidden}
    #sheet {height:100%}
    #pager {height:32px}
  `
  })
  await page.addScriptTag({
    content: `
    const layout={},auto={}
    ;((exports)=>{${compile(read('utils/mobileReportLayout.ts'))}})(layout)
    ;((exports,require)=>{${compile(
      read('hooks/web/useMobileCardHeight.ts')
    )}})(auto,key=>key==='vue'?Vue:layout)
    document.querySelector('#app').hidden=true
    const {h,ref,reactive,onMounted}=Vue
    const root=document.createElement('div')
    document.body.appendChild(root)
    const item=(id,y,sizeY,component='UserView')=>({id,y,sizeY,component})
    const contents=reactive([item('first',1,8),item('second',9,9),item('chart',18,3)])
    const tabs={...item('tab',1,25,'DeTabs'),editableTabsValue:'a',propValue:[{name:'a',componentData:contents}]}
    const report=[tabs,item('next',26,5)]
    const mode=ref(0)
    const card={setup(){
      const {body}=auto.useMobileCardHeight(()=>'first')
      return ()=>h('div',{class:'card-body'},h('div',{ref:body,style:{height:(mode.value||54)+'px'}},mode.value?'明细':'暂无数据'))
    }}
    const ordinaryTable={setup(){
      const {table,sheetHeight}=auto.useMobileCardHeight(()=>'second')
      const PAGE_CHARTS=['table-normal','table-info'], view=ref({type:'table-normal'}),mobileTable=ref({mode:'table'})
      let myChart
      ${measure}
      }
      window.loadRows=async count=>{
        myChart?.destroy()
        const data=Array.from({length:count},(_,index)=>({city:'城市'+index,value:index}))
        data.push({city:'总计',value:200})
        myChart=new S2.TableSheet(table.value,{fields:{columns:['city','value']},data},
          {width:360,height:250,frozen:{trailingRowCount:1},style:{dataCell:{height:30},colCell:{height:30}}})
        await myChart.render()
        initScroll()
        return myChart.facet.getContentHeight()
      }
      onMounted(async()=>{window.readyHeight=await loadRows(2)})
      return ()=>[h('div',{id:'sheet-box'},h('div',{ref:table,id:'sheet'})),h('div',{id:'pager'},'1 / 2')]
    }}
    function canvas(id,items,render){
      const el=ref()
      const height=ref(430)
      onMounted(()=>new ResizeObserver(()=>height.value=el.value.clientHeight).observe(el.value))
      const cell=()=>id==='report'?20:height.value/20
      const rows=auto.useMobileCardRows(()=>layout.mobileFilterLayout(items),cell,()=>el.value,()=>id==='report'?'canvas-main':'tab--a',()=>20)
      return ()=>h('div',{id,ref:el},items.map(item=>{
        const size=rows.value.get(item.id)
        const top=(item.y-1)*cell()+(size?.shift||0)
        return h('div',{id:item.id,'data-mobile-card-row':item.id,
          style:{top:top+'px',height:(size?.height||item.sizeY*cell())+'px'}},render(item.id))
      }))
    }
    const pane={setup:()=>canvas('pane',contents,id=>id==='first'?h(card):id==='second'?h(ordinaryTable):'折线图')}
    Vue.createApp({setup:()=>canvas('report',report,id=>id==='tab'?[h('div',{style:{height:'70px'}},'标题'),h(pane)]:'订单')}).mount(root)
    window.changeHeight=n=>mode.value=n
    window.geometry=()=>['first','second','chart','next'].map(id=>{
      const el=document.getElementById(id)
      return [el.offsetTop,el.offsetHeight]
    })
  `
  })
  expect(errors).toEqual([])
  await page.waitForFunction(() => window.readyHeight > 0)
  const initial = await page.evaluate(() => window.readyHeight)
  expect(initial).toBeGreaterThanOrEqual(120)
  const check = async (first, table) => {
    const second = Math.min(530, table + 32)
    const chart = first + second
    await expect
      .poll(() => page.evaluate(() => window.geometry()))
      .toEqual([
        [0, first],
        [first, second],
        [chart, 65],
        [70 + chart + 65, 100]
      ])
  }
  await check(54, initial)
  await page.evaluate(() => window.changeHeight(210))
  await check(210, initial)
  const long = await page.evaluate(() => window.loadRows(25))
  expect(long).toBeGreaterThan(600)
  await check(210, long)
  await page.evaluate(() => window.changeHeight(0))
  const short = await page.evaluate(() => window.loadRows(1))
  await check(54, short)
  expect(
    await page.locator('#pane').evaluate(el => el.scrollHeight - el.clientHeight)
  ).toBeLessThanOrEqual(1)
  expect(errors).toEqual([])
})

test('柜效总计显示 9.95，切换明细显示每城原值，返回后保留总计', async ({ page }) => {
  const paging = compile(readFileSync(path.join(src, 'hooks/web/useMobileCardPages.ts'), 'utf8'))
  await page.addScriptTag({ path: require.resolve('decimal.js') })
  await page.addScriptTag({
    content: `
    const paging = {}
    ;((exports,require)=>{${paging}})(paging,k=>k==='vue'?Vue:{default:Decimal})
    const city={id:'1',dataeaseName:'city',name:'标准城市',deType:0}
    const metrics=['在租用户数','纳入运营统计的电柜数','柜效'].map((name,i)=>({
      id:String(i+2),name,dataeaseName:'m'+i,deType:3,agg:i===2
    }))
    const pc={basicStyle:{showSummary:true,seriesSummary:[{field:'m2',summary:'custom',show:true,originName:'round(sum([2])/sum([3]),2)'}]}}
    const old={basicStyle:{showSummary:false,seriesSummary:[{field:'m2',summary:'sum'}]}}
    const report={type:'table-normal',xAxis:[city],yAxis:metrics,customAttr:utils.mobileTableAttributes(pc,old),
      data:{fields:[city,...metrics],tableRow:[{city:'深圳市',m0:4896,m1:567,m2:8.63},{city:'西安市',m0:2346,m1:281,m2:8.35}],
      customSumResult:{m2:9.95},mobileCitySummary:{cityKey:'city',total:20,count:20,row:{m0:'50516',m1:'5079',m2:'187.25'}}}}
    const model=Vue.shallowRef(utils.resolveMobileTable(report,20,true))
    const pages=paging.useMobileCardPages(model)
    pages.reset({pageSize:2,total:20,current:()=>true})
    state.table=model.value
    state.rows=pages.rows.value
    state.summary=pages.summary.value
    `
  })
  const bar = page.locator('.city-summary-bar')
  await expect(bar).toContainText('20 个城市')
  await expect(page.locator('strong')).toHaveText(['50516', '5079', '9.95'])
  await bar.getByRole('button', { name: '详情' }).click()
  await expect(page.locator('strong')).toHaveText(['4896', '567', '8.63', '2346', '281', '8.35'])
  await bar.getByRole('button', { name: '返回总计' }).click()
  await expect(page.locator('strong').last()).toHaveText('9.95')
})

test('无分组的指标卡跨页展示全量更新时间，切换筛选和横竖屏不保留旧值', async ({ page }) => {
  await page.evaluate(() => {
    const stamp = { id: '9007199254740993', name: '更新时间', dataeaseName: 'stamp', deType: 1 }
    const amount = { id: '2', name: '新增人数', dataeaseName: 'amount', deType: 2 }
    window.applyRange = (total, mobileUpdatedAt) => {
      const report = {
        type: 'table-normal',
        xAxis: [stamp],
        yAxis: [amount],
        customAttr: { basicStyle: { tablePageMode: 'page', tablePageSize: 1 } },
        data: {
          fields: [stamp, amount],
          tableRow: [{ stamp: '2026-12-10 10:00:00', amount: 21 }],
          mobileUpdatedAt
        }
      }
      state.table = utils.resolveMobileTable(report, total, true, { updatedField: stamp.id })
      state.rows = state.table.rows
    }
    window.applyRange(22, '2026-12-16 22:15:01')
  })
  const date = page.locator('.metric-updated')
  for (const width of [320, 390, 430, 740, 375]) {
    await page.setViewportSize({ width, height: width > 700 ? 390 : 760 })
    await expect(date).toHaveText('数据更新 2026-12-16 22:15:01')
    await expect(page.locator('.city-summary-bar')).toHaveCount(0)
    await expect(page.locator('strong')).toHaveText('21')
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
      width
    )
  }
  await page.evaluate(() => window.applyRange(1))
  await expect(date).toHaveText('数据更新 2026-12-10 10:00:00')
  await page.evaluate(() => window.applyRange(22))
  await expect(date).toHaveCount(0)
})

test('模拟小程序跳转只传报表 ID，同一 WebView 恢复已应用日期，权限变化立即清除', async ({
  page
}) => {
  const { buildSync } = module.require('esbuild')
  const bundle = buildSync({
    stdin: {
      contents: `export * from './utils/miniProgramNavigation'
        export * from './utils/mobileFilterMemory'
        export * from './utils/mobileReportDate'`,
      resolveDir: src
    },
    alias: { '@': src },
    write: false,
    bundle: true,
    format: 'iife',
    globalName: 'bridge'
  }).outputFiles[0].text
  const url = 'http://127.0.0.1/mobile.html'
  await page.route(url, route =>
    route.fulfill({ contentType: 'text/html; charset=utf-8', body: '<main></main>' })
  )
  await page.goto(url)
  await page.addScriptTag({ content: bundle })
  const result = await page.evaluate(async () => {
    const urls = []
    window.__wxjs_environment = 'miniprogram'
    window.wx = {
      miniProgram: {
        getEnv: done => done({ miniprogram: true }),
        navigateTo: ({ url, success }) => {
          urls.push(url)
          success()
        }
      }
    }
    const report = { id: '9007199254740993', contentId: 'v1' }
    bridge.configureMiniProgramView(
      '/index?miniProgram=1&miniProgramPreviewPath=%2Fpages%2Freports%2Fview'
    )
    await bridge.openMiniProgramDashboard(report.id)
    const filters = () => [
      {
        component: 'VQuery',
        id: 'q1',
        propValue: [
          {
            id: 'd',
            visible: true,
            displayType: 1,
            timeType: 'fixed',
            timeGranularity: 'day',
            defaultValueCheck: true,
            defaultValue: '2026-12-10',
            selectValue: '2026-12-16'
          }
        ]
      }
    ]
    bridge.rememberMobileSelections(report, filters(), () => true)
    const open = () => {
      const items = filters()
      bridge.restoreMobileSelections(report, items)
      return bridge.mobileReportDate(items, false)
    }
    const restored = open()
    window.dispatchEvent(new Event('de-permission-invalidated'))
    return { urls, restored, fresh: open() }
  })
  expect(result).toEqual({
    urls: ['/pages/reports/view?dvId=9007199254740993'],
    restored: '2026-12-16',
    fresh: '2026-12-10'
  })
})
