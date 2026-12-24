const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')

function compile(source, globals) {
  const js = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
  const exports = {}
  vm.runInNewContext(js, { exports, ...globals })
  return exports
}

function loader({ native = false, fail = false, fallback = false } = {}) {
  const queued = new Map()
  const imports = []
  const navigator = { connection: {}, onLine: true }
  const document = { hidden: false }
  const schedule = fn => queued.set(1, fn) && 1
  const cancel = id => queued.delete(id)
  const window = fallback
    ? { setTimeout: schedule, clearTimeout: cancel }
    : { requestIdleCallback: schedule, cancelIdleCallback: cancel }
  const api = compile(fs.readFileSync('src/utils/mobileReportLoader.ts', 'utf8'), {
    window,
    navigator,
    document,
    performance,
    require(name) {
      if (name === './miniProgramNavigation') return { hasNativeReportPage: () => native }
      assert.equal(name, '@/views/mobile/panel/mobileReportRuntime')
      imports.push(name)
      if (fail && imports.length === 1) throw new Error('offline')
      return { MobileReportCanvas: {} }
    }
  })
  return { ...api, imports, navigator, document, idle: () => queued.get(1)?.() }
}

test('空闲加载与点击共用组件请求，计时只消费一次，取消后不串到下一页', async () => {
  const app = loader()
  app.scheduleMobileReportWarmup(() => true)
  assert.equal(app.imports.length, 0)
  app.idle()
  const first = app.loadMobileReportRuntime()
  assert.equal(first, app.loadMobileReportRuntime())
  await first
  assert.equal(app.imports.length, 1)
  const clear = app.markReportClick('1')
  assert.equal(app.takeReportClick('2'), undefined)
  assert.equal(typeof app.takeReportClick('1'), 'number')
  assert.equal(app.takeReportClick('1'), undefined)
  clear()
  app.markReportClick('2')()
  assert.equal(app.takeReportClick('2'), undefined)
})

test('弱网、省流、后台、无权限、原生预览和已卸载首页不预加载', async () => {
  for (const mode of ['slow', 'saveData', 'hidden', 'revoked', 'native', 'cancel']) {
    const app = loader({ native: mode === 'native', fallback: mode === 'cancel' })
    const cancel = app.scheduleMobileReportWarmup(() => mode !== 'revoked')
    if (mode === 'slow') app.navigator.connection.effectiveType = '2g'
    if (mode === 'saveData') app.navigator.connection.saveData = true
    if (mode === 'hidden') app.document.hidden = true
    if (mode === 'cancel') cancel()
    app.idle()
    await Promise.resolve()
    assert.equal(app.imports.length, 0, mode)
  }
})

test('空闲加载失败后允许点击重试', async () => {
  const app = loader({ fail: true, fallback: true })
  app.scheduleMobileReportWarmup(() => true)
  app.idle()
  await new Promise(resolve => setImmediate(resolve))
  assert.ok((await app.loadMobileReportRuntime()).MobileReportCanvas)
  assert.equal(app.imports.length, 2)
})

test('手机、小程序和宽屏移动入口禁用全部导出，保留明细和 PC 原有权限', () => {
  const src = fs.readFileSync('src/utils/utils.ts', 'utf8')
  const helpers = src.slice(
    src.indexOf('export const isMobileClient'),
    src.indexOf('export const formatExt')
  )
  for (const mode of ['mobile', 'mini', 'phone', 'pc', 'share']) {
    const api = compile(helpers, {
      window: { location: { pathname: mode === 'mobile' ? '/bi/mobile.html' : '/index.html' } },
      isMobile: () => mode === 'phone',
      isMiniProgramEnvironment: () => mode === 'mini',
      useLinkStoreWithOut: () => ({ getLinkToken: mode === 'share', visitorPermissions: 1 })
    })
    assert.equal(api.shareAllows(1), true)
    assert.deepEqual(
      Array.from(api.exportPermission(9, null)),
      mode === 'pc' ? [1, 1, 1] : [0, 0, 0]
    )
    assert.deepEqual(Array.from(api.exportPermission(1, null)), [0, 0, 0])
  }
})
