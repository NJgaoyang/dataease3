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
