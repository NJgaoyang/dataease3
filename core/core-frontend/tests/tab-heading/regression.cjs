const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const source = file => readFileSync(path.resolve(__dirname, '../../src', file), 'utf8')
function load(code, context = {}) {
  const exports = {}
  const js = ts.transpileModule(code, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
  new Function('exports', ...Object.keys(context), js)(exports, ...Object.values(context))
  return exports
}
const heading = load(source('custom-component/de-tabs/tabHeading.ts'))
const style = load(source('utils/style.ts'), {
  require: key =>
    key.endsWith('/tabHeading') ? heading : { dvMainStoreWithOut: () => ({ editMode: 'edit' }) },
  document: { getElementById: () => null }
})

test('未开启或没有标题不占高度，留空使用组件名称，深色主题默认白字', () => {
  const tab = { name: '用户' }
  assert.equal(heading.resolveTabHeading(tab).height, 0)
  assert.equal(tab.tabHeading, undefined)
  tab.tabHeading = { enabled: true, text: '   ' }
  const result = heading.resolveTabHeading(tab, true)
  assert.equal(result.title, '用户')
  assert.equal(result.config.color, '#ffffff')
  assert.equal(result.height, 28)
  assert.equal(heading.resolveTabHeading({ tabHeading: tab.tabHeading }).height, 0)
})

test('大屏添加子组件、恢复相对坐标和调整大小时只扣除实际显示的标题和页签', () => {
  const child = { style: { width: 300, height: 113 }, groupStyle: {} }
  const tab = {
    component: 'DeTabs',
    style: { width: 600, height: 300, showTabTitle: true },
    tabHeading: { enabled: true, text: '用户' },
    propValue: [{ componentData: [child] }]
  }
  style.dataVTabComponentAdd(child, tab)
  assert.equal(child.groupStyle.height, 0.5)
  child.style.top = 113
  style.tabInnerStyleRevert(tab)
  assert.equal(child.groupStyle.top, 0.5)
  tab.style.showTabTitle = false
  style.groupSizeStyleAdaptor(tab)
  assert.equal(child.style.height, 136)
  assert.equal(child.style.top, 136)
  tab.tabHeading.enabled = false
  style.groupSizeStyleAdaptor(tab)
  assert.equal(child.style.height, 150)
  tab.style.showTabTitle = true
  style.groupSizeStyleAdaptor(tab)
  assert.equal(child.style.height, 127)
})

test('移动端同步 PC 设计时拷贝整个 Tab 标题，旧设计同步后清除过期标题', () => {
  const panel = source('views/mobile/panel/index.vue')
  const { sync } = load(
    panel.slice(panel.indexOf('const getTabChildren'), panel.indexOf('type MobileDesign')) +
      '\nexport const sync=syncTabPcDesign',
    {
      deepCopy: structuredClone,
      initTabMobileLayout: () => {},
      nextTick: () => {}
    }
  )
  const pc = { propValue: [], tabHeading: { enabled: true, text: '用户', color: '#3370ff' } }
  const mobile = { propValue: [] }
  sync(mobile, pc, [])
  assert.deepEqual(mobile.tabHeading, pc.tabHeading)
  assert.notEqual(mobile.tabHeading, pc.tabHeading)
  sync(mobile, { propValue: [] }, [])
  assert.equal(mobile.tabHeading, undefined)
})

const store = { pcMatrixCount: { x: 72, y: 36 }, mobileInPc: false, inMobile: false }
const grid = load(source('utils/style.ts'), {
  require: () => ({ dvMainStoreWithOut: () => store, isTabCanvas: id => id.includes('--') })
})
const table = {
  id: 'sales',
  component: 'UserView',
  innerType: 'table-normal',
  x: 1,
  y: 1,
  sizeX: 72,
  sizeY: 24
}
const fits = (items, views = {}, id = 'report--tab1') => grid.shouldFillTabTable(id, items, views)

test('单表自动铺满不写回网格，主画布、多组件、超高表、手动调整和手机布局保留原尺寸', () => {
  assert.equal(fits([table]), true)
  for (const type of ['table-normal', 'table-info', 'table-pivot']) {
    assert.equal(fits([table], { sales: { type } }), true)
  }
  assert.equal(fits([table], { sales: { type: 'line' } }), false)
  assert.equal(fits([table], {}, 'canvas-main'), false)
  assert.equal(fits([table, { ...table, id: 'other' }]), false)
  assert.equal(fits([]), false)
  for (const width of [36, 71, 72]) {
    const layer = { ...table, x: 2, sizeX: width, y: 2 }
    const fillHeight = fits([layer, { ...table, id: 'off', isShow: false }])
    assert.equal(fillHeight, true)
    const box = grid.getShapeItemStyle(layer, {
      dvModel: 'dashboard',
      cellHeight: 10,
      cellWidth: 15,
      curGap: 2,
      fillHeight
    })
    assert.equal(box.height, 'calc(100% - 10px)')
    assert.equal(box.left, '15px')
    assert.equal(box.width, width * 15 + 'px')
  }
  for (const patch of [
    { y: 38 },
    { sizeY: 44 },
    { tabManualHeight: true },
    { component: 'VQuery' }
  ]) {
    assert.equal(fits([{ ...table, ...patch }]), false)
  }
  for (const flag of ['mobileInPc', 'inMobile']) {
    store[flag] = true
    assert.equal(fits([table]), false)
    store[flag] = false
  }
  assert.equal(table.sizeY, 24)
})

test('编辑和预览在外框变化时都用内容区高度，拖动表格从当前可见底边开始', () => {
  const item = { ...table, style: {} }
  const props = { dvModel: 'dashboard', cellWidth: 10, cellHeight: 15, curGap: 2 }
  for (const file of ['CanvasCore', 'DePreview']) {
    const code = source('components/data-visualization/canvas/' + file + '.vue')
    const extract = name =>
      code.match(new RegExp('const ' + name + ' = [\\s\\S]*?\\n(?=const |$)'))[0]
    const ref = value => ({ value })
    const setup =
      extract('fillTabTable') +
      extract('getShapeItemShowStyle') +
      (file === 'CanvasCore'
        ? extract('syncInteractionStyle') +
          extract('onResizing') +
          'export {syncInteractionStyle, onResizing}\n'
        : '') +
      'export {getShapeItemShowStyle}'
    const canvas = load(setup, {
      ...grid,
      computed: fn => ({
        get value() {
          return fn()
        }
      }),
      dashboardActive: ref(true),
      canvasId: ref('report--tab1'),
      componentData: ref([item]),
      canvasViewInfo: ref({}),
      cellWidth: ref(props.cellWidth),
      cellHeight: ref(props.cellHeight),
      curGap: ref(props.curGap),
      dvInfo: ref({ type: props.dvModel }),
      fitQueryRows: (_, style) => style,
      mobileLayout: ref(null),
      mobileCardRows: null,
      cardSlots: ref(new Map()),
      mobileInPc: ref(false),
      infoBox: ref({ resizeItem: item, initialHeight: 536 }),
      get: (obj, key) => obj[key],
      resizing: ref(() => {}),
      debounce: () => {},
      container: ref({ clientHeight: 536 })
    })
    assert.equal(canvas.getShapeItemShowStyle(item).height, '100%')
    if (file === 'CanvasCore') {
      canvas.syncInteractionStyle(item)
      assert.equal(item.style.height, 536)
      canvas.onResizing({}, item)
      assert.equal(item.tabManualHeight, undefined)
      assert.equal(canvas.getShapeItemShowStyle(item).height, '536px')
      item.style.height = 360
      canvas.onResizing({}, item)
      assert.equal(item.tabManualHeight, true)
      delete item.isPlayer
    }
    item.tabManualHeight = true
    assert.equal(canvas.getShapeItemShowStyle(item).height, '360px')
    delete item.tabManualHeight
    assert.equal(item.sizeY, 24)
  }
})

test('调整外层高度只恢复独立表格，保留并排组件、其他图表和原始网格', () => {
  const child = { ...table, tabManualHeight: true }
  const other = { ...child, id: 'other' }
  const line = { ...child, innerType: 'line' }
  grid.restoreTabTableHeight(
    [{ componentData: [child] }, { componentData: [other, line] }, { componentData: [line] }, {}],
    {}
  )
  assert.equal(fits([child]), true)
  assert.equal(child.sizeY, 24)
  assert.equal(other.tabManualHeight, true)
  assert.equal(line.tabManualHeight, true)
})
