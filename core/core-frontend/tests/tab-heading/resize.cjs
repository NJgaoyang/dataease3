const { test, expect } = module.require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const { readFileSync } = module.require('node:fs')
const path = module.require('node:path')
const { parse, compileScript, compileStyleAsync } = module.require('@vue/compiler-sfc')
const ts = module.require('typescript')
const src = path.resolve(__dirname, '../../src')
const compile = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText

// 使用实际的嵌套画布、选中框、尺寸算法和鼠标事件。隔离数据查询、存储及旁路工具栏。
test('PC 编辑器先缩短内表再拖动外层 Tab，分页贴底，切换页签保留宽度', async ({ page }) => {
  const errors = []
  page.on('console', m => {
    if (m.type() === 'error') errors.push(m.text())
  })
  page.on('pageerror', e => {
    errors.push(e.message)
    console.error(e.stack)
  })
  await page.setContent('<div id="app"></div>')
  for (const name of [
    'vue/dist/vue.runtime.global.prod.js',
    'element-plus-secondary/dist/index.full.min.js',
    'lodash/lodash.min.js',
    'jquery/dist/jquery.min.js'
  ])
    await page.addScriptTag({ path: require.resolve(name) })
  await page.addStyleTag({ path: require.resolve('element-plus-secondary/dist/index.css') })
  await page.addStyleTag({
    content:
      '*{box-sizing:border-box}body{margin:0}#app{width:1084px;height:720px} .sample-table{display:flex;flex-direction:column;justify-content:flex-end;background:#f5faff} .pager{height:24px}'
  })
  const scripts = {}
  for (const file of [
    'utils/translate.ts',
    'utils/calculateComponentPositionAndSize.ts',
    'custom-component/de-tabs/tabHeading.ts',
    'utils/style.ts',
    'utils/backgroundStyleUtils.ts',
    'components/data-visualization/canvas/Shape.vue',
    'components/data-visualization/canvas/DragShadow.vue',
    'components/data-visualization/canvas/CanvasCore.vue',
    'views/canvas/DeCanvas.vue',
    'custom-component/de-tabs/DeCustomTab.vue',
    'custom-component/de-tabs/Component.vue'
  ]) {
    const name = path.parse(file).name
    const filename = path.join(src, file)
    const code = readFileSync(filename, 'utf8')
    if (file.endsWith('.ts')) {
      scripts[name] = compile(code)
      continue
    }
    const id = 'data-v-' + name
    const { descriptor } = parse(code, { filename })
    scripts[name] = compile(compileScript(descriptor, { id, inlineTemplate: true }).content)
    for (const style of descriptor.styles) {
      const result = await compileStyleAsync({
        id,
        filename,
        source: style.content,
        preprocessLang: style.lang,
        scoped: style.scoped
      })
      expect(result.errors).toEqual([])
      await page.addStyleTag({ content: result.code })
    }
  }
  await page.evaluate(scripts => {
    const { h, reactive, toRefs } = Vue
    const noop = () => {}
    const stub = { __esModule: true, default: { render: () => h('span') } }
    const bus = { on: noop, off: noop, emit: noop, all: new Map() }
    const editorMap = {}
    const make = (id, component, canvasId, sizeX, sizeY) => ({
      id,
      component,
      canvasId,
      isShow: true,
      commonBackground: {},
      x: 1,
      y: 1,
      sizeX,
      sizeY,
      groupStyle: {},
      style: { top: 0, left: 0, width: 600, height: 300, rotate: 0 }
    })
    const tab = reactive({
      ...make('outer', 'DeTabs', 'canvas-main', 72, 30),
      editableTabsValue: 'tab0',
      tabHeading: { enabled: true, text: '用户' },
      commonBackground: { innerPadding: 12 },
      titleBackground: { enable: false, active: { innerImage: '' }, inActive: { innerImage: '' } },
      propValue: ['在租', '日报'].map((title, i) => ({
        title,
        name: 'tab' + i,
        componentData: [
          { ...make('t' + i, 'UserView', 'outer--tab' + i, 72 - i, 24), innerType: 'table-normal' }
        ]
      }))
    })
    Object.assign(tab.style, { showTabTitle: true, headHorizontalPosition: 'left', fontSize: 14 })
    const store = reactive({
      curComponent: tab,
      componentData: [tab],
      dvInfo: { type: 'dashboard' },
      editMode: 'edit',
      mobileInPc: false,
      inMobile: false,
      canvasViewInfo: { t0: { type: 'table-normal' }, t1: { type: 'table-normal' } },
      pcMatrixCount: { x: 72, y: 36 },
      canvasStyleData: { width: 1080, height: 720, scale: 100, dashboard: { gap: 'no' } },
      areaData: { components: [] },
      editorMap,
      batchOptStatus: false,
      canvasState: {},
      curBatchOptComponents: [],
      linkageSettingStatus: false,
      curLinkageView: {},
      tabCollisionActiveId: null,
      tabMoveInActiveId: null,
      tabMoveOutComponentId: null,
      mainScrollTop: 0,
      hiddenListStatus: false,
      fullscreenFlag: false,
      isCtrlOrCmdDown: false,
      setShapeStyle(style) {
        Object.assign(this.curComponent.style, style)
      },
      getEditor(id) {
        editorMap[id] = document.getElementById('editor-' + id)
      },
      setBashMatrixInfo: noop,
      setCanvasStyleScale: noop,
      setDataPrepareState: noop,
      setEditMode: noop,
      setInEditorStatus: noop,
      setClickComponentStatus: noop
    })
    window.editorStore = store
    const deps = {
      ...stub,
      storeToRefs: toRefs,
      dvMainStoreWithOut: () => store,
      composeStoreWithOut: () => store,
      snapshotStoreWithOut: () => ({
        recordSnapshotCache: noop,
        recordSnapshotCacheWithPositionChange: noop,
        snapshotCatchToStore: noop
      }),
      contextmenuStoreWithOut: () => ({}),
      useI18n: () => ({ t: k => k }),
      useEmitt: () => ({ emitter: bus }),
      useLatestQuery: noop,
      provideQueryScope: noop,
      useChartRefreshTimer: noop,
      provideChartRuntimeCache: () => ({ id: 'mock' }),
      isMainCanvas: id => id === 'canvas-main',
      isTabCanvas: id => id.includes('--'),
      isGroupCanvas: () => false,
      isGroupOrTabCanvas: id => id.includes('--'),
      isDashboard: () => true,
      componentPreSort: noop,
      checkJoinTab: () => false,
      itemCanvasPathCheck: () => false,
      getTransformParams: () => ({ tOffsetSpeed: 1 }),
      useQueryRows: () => (_, style) => style,
      flushCanvasDraft: noop
    }
    const sample = {
      render: () =>
        h('div', { class: 'sample-table' }, [h('div', { class: 'pager' }, '共22条 1 2 3')])
    }
    const modules = {
      vue: Vue,
      'lodash-es': _,
      jquery: { default: $ },
      eventBus: { default: bus },
      components: { default: type => (type === 'DeTabs' ? modules.Component.default : sample) },
      'element-resize-detector': {
        default: () => ({
          listenTo: (el, fn) => new ResizeObserver(() => fn()).observe(el),
          uninstall: noop
        })
      },
      router: { default: { currentRoute: Vue.ref({ query: {} }) } },
      g2plot_tooltip_carousel: { default: { resume: noop, paused: noop } }
    }
    for (const [name, code] of Object.entries(scripts)) {
      const exports = {}
      new Function('exports', 'require', code)(
        exports,
        key =>
          modules[
            key
              .split('/')
              .pop()
              .replace(/\.vue$/, '')
          ] || deps
      )
      if (exports.default) exports.default.__scopeId = 'data-v-' + name
      modules[name] = exports
    }
    const app = Vue.createApp({
      render: () =>
        h(modules.DeCanvas.default, {
          canvasStyleData: store.canvasStyleData,
          componentData: store.componentData,
          canvasViewInfo: store.canvasViewInfo
        })
    })
    app.config.globalProperties.$t = k => k
    app.directive('loading', {})
    app.use(ElementPlusSecondary, { namespace: 'ed' }).mount('#app')
  }, scripts)
  const drag = async (id, delta) => {
    const point = page.locator('#shape-id-' + id + ' > .shape-outer > .shape-point').nth(5)
    await expect(point).toBeVisible({ timeout: 3500 })
    const box = await point.boundingBox()
    await page.mouse.move(box.x + 4, box.y + 4)
    await page.mouse.down()
    await page.mouse.move(box.x + 4, box.y + 4 + delta, { steps: 4 })
    await page.mouse.up()
  }
  const gap = () =>
    page.evaluate(() => {
      const outer = document.querySelector('#shape-id-outer')
      const pager = outer.querySelector('.tab-content-custom:not(.switch-hidden) .pager')
      return outer.getBoundingClientRect().bottom - pager.getBoundingClientRect().bottom
    })
  const pager = page.locator('#shape-id-t0 .pager')
  await expect(pager).toBeVisible({ timeout: 4000 })
  await expect(page.locator('.render-active')).toHaveCount(0)
  await expect.poll(gap).toBeCloseTo(16.4, 0)
  await page.evaluate(() => {
    editorStore.curComponent = editorStore.curComponent.propValue[0].componentData[0]
  })
  await drag('t0', -139)
  await expect.poll(gap).toBeGreaterThan(110)
  await page.evaluate(() => {
    editorStore.curComponent = editorStore.componentData[0]
  })
  await drag('outer', -80)
  await expect.poll(() => page.locator('#shape-id-outer').evaluate(el => el.offsetHeight)).toBe(520)
  await expect.poll(gap).toBeCloseTo(16.4, 0)
  await drag('outer', 60)
  await expect.poll(() => page.locator('#shape-id-outer').evaluate(el => el.offsetHeight)).toBe(580)
  await expect.poll(gap).toBeCloseTo(16.4, 0)
  await page.getByText('日报', { exact: true }).click()
  await expect(page.locator('#shape-id-t1 .pager')).toBeVisible()
  await expect(page.locator('.render-active')).toHaveCount(0)
  expect(
    await page.locator('#shape-id-t1').evaluate(el => el.offsetWidth / el.parentElement.offsetWidth)
  ).toBeCloseTo(71 / 72, 2)
  await expect.poll(gap).toBeCloseTo(16.4, 0)
  await page.getByText('在租', { exact: true }).click()
  await expect.poll(gap).toBeCloseTo(16.4, 0)
  expect(errors).toEqual([])
})
