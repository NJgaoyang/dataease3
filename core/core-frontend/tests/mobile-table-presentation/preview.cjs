const { test } = module.require('node:test')
const assert = module.require('node:assert/strict')
const { readFileSync } = module.require('node:fs')
const { runInNewContext } = module.require('node:vm')
const { parse } = module.require('@vue/compiler-sfc')
const ts = module.require('typescript')
const { fixtureScript } = module.require('../mobile-config-message/harness.cjs')
const compile = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
const layout = {}
const location = { pathname: '/mobile.html', hash: '#/panel' }
runInNewContext(compile(readFileSync('src/utils/mobileReportLayout.ts', 'utf8')), {
  exports: layout,
  window: { location }
})

test('编辑器手机预览和手机报表识别相同，其他页面继续使用各自布局', () => {
  for (const [hash, expected] of [
    ['#/panel', true],
    ['#/panel/mobile?dvId=123', true],
    ['#/preview', false],
    ['#/panel/other', false]
  ]) {
    location.hash = hash
    assert.equal(layout.isMobileReportPreview(), expected)
  }
  location.hash = '#/panel'
  location.pathname = '/index.html'
  assert.equal(layout.isMobileReportPreview(), false)
})
test('移走筛选后单表铺满，多个组件只允许末行补齐高度，并排或重叠时保留原宽度', () => {
  const filter = { id: 'q', component: 'VQuery', propValue: [{ visible: true }], y: 1, sizeY: 5 }
  const table = { id: 't', component: 'UserView', y: 6, sizeY: 20 }
  const other = { ...table, id: 'other', y: 26 }
  const { charts } = layout.mobileFilterLayout([filter, table])
  assert.equal(layout.mobileCardSlot(table, charts), 'single')
  assert.equal(layout.mobileCardSlot(table, [table, other]), 'row')
  assert.equal(layout.mobileCardSlot(other, [table, other]), 'last')
  assert.equal(layout.mobileCardSlot(table, [table, { ...other, y: 25 }]), 'shared')
  assert.equal(layout.mobileCardSlot(table, [table, { ...other, y: 6 }]), 'shared')
  assert.equal(layout.mobileCardSlot(filter, [filter, table]), '')
  assert.equal(table.y, 6)
  assert.equal(table.sizeY, 20)
})
test('PC 初始预览保存原始条件，反复切换保留编辑位置，预览试选不写回设计稿', () => {
  const parent = { postMessage: msg => replies.push(msg) }
  const replies = []
  const noop = () => undefined
  const store = {
    setComponentData(value) {
      this.componentData = value
    },
    setCanvasViewInfo(value) {
      this.canvasViewInfo = value
    },
    setInMobile(value) {
      this.inMobile = value
    },
    setFirstLoadMap: noop,
    setCurComponent: noop,
    setMobileInPc: noop,
    setCanvasStyle: noop,
    updateCurDvInfo: noop
  }
  const stub = {
    ref: value => ({ value }),
    defineAsyncComponent: noop,
    onBeforeMount: noop,
    onBeforeUnmount: noop,
    useAppearanceStoreWithOut: () => ({}),
    useAppStoreWithOut: () => ({}),
    dvMainStoreWithOut: () => store,
    deepCopy: structuredClone,
    withMobileReportFilters: layout.withMobileReportFilters,
    clearCanvasLinkageFilters: noop,
    clearCanvasViewLinkageFilters: noop,
    default: { emit: noop }
  }
  const context = { require: () => stub, exports: {}, window: { parent } }
  const { descriptor } = parse(readFileSync('src/views/mobile/panel/index.vue', 'utf8'))
  runInNewContext(
    compile(descriptor.scriptSetup.content + '\n;globalThis.receive=hanedleMessage'),
    context
  )
  const pc = {
    URL,
    document: { baseURI: 'https://editor.example/' },
    window: { innerHeight: 1000 }
  }
  runInNewContext(fixtureScript() + ';fixture.setPreview=setPreview', pc)
  const f = pc.fixture
  const send = data => context.receive({ source: parent, data })
  const child = { postMessage: send }
  f.newWindow.value = { contentWindow: child }
  f.state.componentData.value = [
    {
      id: 'q',
      component: 'VQuery',
      inMobile: true,
      my: 1,
      mx: 1,
      mSizeY: 5,
      mSizeX: 72,
      style: {},
      events: {},
      commonBackground: {},
      propValue: [{ defaultValue: '2026-12', selectValue: '2026-12' }]
    }
  ]
  f.state.canvasViewInfo.value = { q: { customAttr: {}, customStyle: {} } }
  f.handler({ source: child, origin: f.origin.value, data: { type: 'panelInit' } })
  assert.equal(store.inMobile, true)
  store.componentData[0].propValue[0].selectValue = '2026-11'
  store.canvasViewInfo.q.customStyle.previewOnly = true
  f.mobileStatusChange('mobileSave')
  assert.equal(replies.at(-1).value.q.propValue[0].selectValue, '2026-12')
  f.setPreview(false)
  assert.equal(store.inMobile, false)
  assert.equal(store.canvasViewInfo.q.customStyle.previewOnly, undefined)
  store.componentData[0].y = 9
  f.setPreview(true)
  assert.equal(store.componentData[0].y, 9)
  store.componentData[0].y = 1
  f.mobileStatusChange('mobilePatch')
  assert.equal(replies.at(-1).value.q.y, 9)
  f.setPreview(false)
  assert.equal(store.componentData[0].y, 9)
})

test('查看预览独立于编辑按钮，设计器预览把查询移入侧栏，编辑模式不移除查询组件', () => {
  const config = module.require('../mobile-config-message/harness.cjs').descriptor.template.content
  assert.match(config, /:aria-pressed="preview" @click="setPreview\(true\)"/)
  assert.match(config, /:aria-pressed="!preview" @click="setPreview\(false\)"/)
  const { descriptor } = parse(
    readFileSync('src/components/data-visualization/canvas/DePreview.vue', 'utf8')
  )
  const code = descriptor.scriptSetup.content
  const query = { id: 'q', component: 'VQuery', propValue: [{ visible: true }], y: 1, sizeY: 4 }
  const chart = { id: 't', component: 'UserView', y: 5, sizeY: 12 }
  const context = {
    props: { designerPreview: true },
    dashboardActive: { value: true },
    canvasId: { value: 'canvas-main' },
    isMainCanvas: id => id === 'canvas-main',
    isMobileReportPreview: () => false,
    inMobile: { value: true },
    showPosition: { value: 'preview' },
    baseComponentData: { value: [query, chart] },
    computed: fn => fn,
    mobileFilterLayout: layout.mobileFilterLayout
  }
  runInNewContext(
    code.slice(code.indexOf('const mobileLayout ='), code.indexOf('const dataVTransformFlag =')) +
      ';this.layout=mobileLayout',
    context
  )
  assert.deepEqual(context.layout().filters, [query])
  assert.deepEqual(context.layout().charts, [chart])
  context.inMobile.value = false
  assert.equal(context.layout(), null)
  context.inMobile.value = true
  context.props.designerPreview = false
  assert.equal(context.layout(), null)
})

test('移动端标题按 Tab 子图独立保存，重开恢复，清空沿用 PC 标题且不改动 PC 图表', () => {
  const pc = {
    URL,
    document: { baseURI: 'https://editor.example/' },
    window: { innerHeight: 1000 }
  }
  runInNewContext(fixtureScript() + ';fixture.views=canvasViewInfoMobile', pc)
  const f = pc.fixture
  const child = { postMessage: () => {} }
  f.newWindow.value = { contentWindow: child }
  const send = (type, value) =>
    f.handler({ source: child, origin: f.origin.value, data: { type, value } })
  f.state.componentData.value = [
    {
      id: 'tab',
      component: 'DeTabs',
      inMobile: true,
      propValue: ['a', 'b'].map(id => ({ componentData: [{ id, component: 'UserView' }] }))
    }
  ]
  const original = Object.fromEntries(
    ['a', 'b'].map(id => [
      id,
      { id, title: '汇总表', customAttr: {}, customStyle: { text: { show: true } } }
    ])
  )
  f.state.canvasViewInfo.value = original
  send('panelInit', true)
  f.views.value.a.customStyle.text.mobileTitle = '在租用户统计'
  f.views.value.b.customStyle.text.mobileTitle = '用户日报统计'
  send('mobileSaveFromMobile', {})
  assert.equal(original.a.customStyle.text.mobileTitle, undefined)
  assert.equal(original.a.title, '汇总表')
  assert.equal(original.b.customStyleMobile.text.mobileTitle, '用户日报统计')
  send('panelInit', true)
  const view = { value: f.views.value.a }
  const ctx = { view, mobileInPc: { value: true }, inMobile: { value: false }, computed: fn => fn }
  const code = parse(readFileSync('src/views/chart/components/views/index.vue', 'utf8')).descriptor
    .scriptSetup.content
  runInNewContext(
    compile(
      code.slice(code.indexOf('const displayTitle ='), code.indexOf('const titleShow =')) +
        ';globalThis.title=displayTitle'
    ),
    ctx
  )
  assert.equal(ctx.title(), '在租用户统计')
  view.value = f.views.value.b
  ctx.mobileInPc.value = false
  assert.equal(ctx.title(), '汇总表')
  ctx.inMobile.value = true
  assert.equal(ctx.title(), '用户日报统计')
  view.value.customStyle.text.mobileTitle = ''
  assert.equal(ctx.title(), '汇总表')
  send('mobileSaveFromMobile', {})
  send('panelInit', true)
  assert.equal(f.views.value.a.customStyle.text.mobileTitle, '在租用户统计')
  assert.equal(f.views.value.b.customStyle.text.mobileTitle, '')
})

test('只加入 Tab 的旧布局也能读取关联的主画布筛选，隐藏、移除和无关条件不补入', async () => {
  const chart = { id: 'c', component: 'UserView', innerType: 'table-normal' }
  const tab = {
    id: 'tabs',
    component: 'DeTabs',
    inMobile: true,
    editableTabsValue: 'a',
    propValue: [
      { name: 'a', componentData: [chart] },
      { name: 'b', componentData: [{ ...chart, id: 'd' }] },
      { name: 'c', componentData: [{ ...chart, id: 'e' }] },
      { name: 'hidden', hidden: true, componentData: [{ ...chart, id: 'hidden' }] }
    ]
  }
  const field = {
    visible: true,
    checkedFields: ['c', 'd', 'e'],
    checkedFieldsMap: { c: 'city', d: 'city', e: 'city' }
  }
  const query = {
    id: 'query',
    component: 'VQuery',
    isShow: true,
    propValue: [field],
    y: 1,
    sizeY: 3
  }
  const input = [
    tab,
    query,
    {
      ...query,
      id: 'date',
      inMobile: false,
      propValue: [{ ...field, checkedFieldsMap: { c: 'date', d: 'date', e: 'date' } }]
    },
    { ...query, id: 'removed', inMobile: false, mobileFilterExcluded: true },
    { ...query, id: 'invisible', isShow: false },
    { ...query, id: 'pop', category: 'hidden' },
    {
      ...query,
      id: 'unused',
      propValue: [{ visible: true, checkedFields: ['hidden'], checkedFieldsMap: { hidden: 'x' } }]
    }
  ]
  const pc = {
    URL,
    document: { baseURI: 'https://editor.example/' },
    window: { innerHeight: 1000 }
  }
  runInNewContext(fixtureScript(), pc)
  const f = pc.fixture
  let payload
  const child = {
    postMessage: msg => {
      payload = msg.value
    }
  }
  f.newWindow.value = { contentWindow: child }
  f.state.componentData.value = structuredClone(input)
  f.handler({ source: child, origin: f.origin.value, data: { type: 'panelInit' } })
  const preview = layout.withMobileReportFilters(
    payload.componentData,
    payload.previewQueries,
    payload.canvasViewInfo
  )
  assert.equal(payload.componentData.length, 1)
  assert.deepEqual(
    Array.from(preview, item => item.id),
    ['tabs', 'query', 'date']
  )
  const canvas = readFileSync('src/utils/canvasUtils.ts', 'utf8')
  const ctx = {
    exports: {},
    withMobileReportFilters: layout.withMobileReportFilters,
    initCanvasDataPrepare: async (id, params, callback) =>
      callback({
        canvasDataResult: structuredClone(input),
        canvasViewInfoPreview: {},
        dvInfo: { id }
      }),
    dvMainStore: new Proxy({}, { get: () => () => {} }),
    initTabMobileLayout: () => {},
    getPanelAllLinkageInfo: async () => ({}),
    queryVisualizationJumpInfo: async () => ({})
  }
  runInNewContext(
    compile(
      canvas.slice(
        canvas.indexOf('export function initCanvasDataMobile'),
        canvas.indexOf('export function checkCanvasChangePre')
      )
    ),
    ctx
  )
  const mobile = await ctx.exports.initCanvasDataMobile(
    'x',
    { awaitLoad: true },
    ({ canvasDataResult }) => canvasDataResult
  )
  assert.deepEqual(
    Array.from(mobile, item => item.id),
    ['tabs', 'query', 'date']
  )
  for (const components of [preview, mobile]) {
    for (const tab of ['a', 'b', 'c']) {
      components[0].editableTabsValue = tab
      const { filters, charts } = layout.mobileFilterLayout(components)
      assert.deepEqual(
        Array.from(filters, f => f.id),
        ['query', 'date']
      )
      assert.deepEqual(
        Array.from(charts, c => c.id),
        ['tabs']
      )
    }
  }
  assert.equal(layout.withMobileReportFilters(mobile, [query], {}).length, 3)
  assert.equal(
    layout.withMobileReportFilters(
      [tab],
      [{ ...query, propValue: [{ visible: true, auto: true, dataset: { id: 'ds' } }] }],
      { c: { tableId: 'ds' } }
    ).length,
    2
  )
  assert.equal(query.y, 1)
})
test('主画布和当前 Tab 共用一个入口，子布局只压缩自己占用的行', () => {
  const q = id => ({ id, component: 'VQuery', propValue: [{ visible: true }], y: 1, sizeY: 3 })
  const a = q('a'),
    b = q('b'),
    global = q('global')
  const tabs = {
    component: 'DeTabs',
    editableTabsValue: 'a',
    y: 4,
    sizeY: 12,
    propValue: [
      { name: 'a', componentData: [a, { component: 'UserView', y: 4, sizeY: 10 }] },
      { name: 'b', componentData: [b] }
    ]
  }
  const layoutFor = () => layout.mobileFilterLayout([global, tabs])
  assert.deepEqual(layoutFor().filters, [global, a])
  assert.equal(layoutFor().offsets.get(4), 3)
  const nested = layout.mobileFilterLayout(tabs.propValue[0].componentData)
  assert.equal(nested.charts.length, 1)
  assert.equal(nested.offsets.get(4), 3)
  tabs.editableTabsValue = 'b'
  assert.deepEqual(layoutFor().filters, [global, b])
  b.isShow = false
  assert.deepEqual(layoutFor().filters, [global])
  assert.equal(layout.mobileFilterLayout([tabs]).filters.length, 0)
})

test('主动移除的共用筛选不会在重开预览时出现，重新添加后只展示一个入口', () => {
  const pc = {
    URL,
    document: { baseURI: 'https://editor.example/' },
    window: { innerHeight: 1000 }
  }
  runInNewContext(fixtureScript() + ';fixture.addToMobile=addToMobile', pc)
  const f = pc.fixture
  let payload
  const child = {
    postMessage: message => {
      if (message.type === 'panelInit') payload = message.value
    }
  }
  f.newWindow.value = { contentWindow: child }
  const query = {
    id: 'q',
    component: 'VQuery',
    inMobile: true,
    isShow: true,
    propValue: [{ visible: true, checkedFields: ['chart'], checkedFieldsMap: { chart: 'city' } }]
  }
  f.state.componentData.value.push(query)
  const send = (type, value) =>
    f.handler({ source: child, origin: f.origin.value, data: { type, value } })
  const open = () => {
    send('panelInit')
    const items = layout.withMobileReportFilters(
      payload.componentData,
      payload.previewQueries,
      payload.canvasViewInfo
    )
    return layout.mobileFilterLayout(items).filters
  }
  assert.equal(open().length, 1)
  send('delFromMobile', 'q')
  assert.equal(query.inMobile, false)
  assert.equal(open().length, 0)
  f.addToMobile(query)
  assert.equal(query.inMobile, true)
  assert.equal(query.mobileFilterExcluded, undefined)
  assert.equal(open().length, 1)
})
