const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const ts = require('typescript')
const vm = require('node:vm')
const root = resolve(__dirname, '../../src')
const read = name => readFileSync(resolve(root, name), 'utf8')

function bridge(mini = true, pathname = '/mobile.html', fail = false) {
  const state = new Map()
  const urls = []
  let reloaded = false
  const window = {
    __wxjs_environment: mini ? 'miniprogram' : 'browser',
    location: { pathname, hash: '#/index', reload: () => { reloaded = true } },
    history: { replaceState: (_a, _b, url) => urls.push(url) },
    setTimeout,
    wx: { miniProgram: {
      getEnv: cb => cb({ miniprogram: mini }),
      navigateTo: ({url,success,fail: reject}) => { urls.push(url); fail ? reject() : success() }
    } }
  }
  const context = { exports: {}, window, navigator: { userAgent: '' }, sessionStorage: {
    getItem: key => state.get(key) || null,
    setItem: (key,val) => state.set(key,val),
    removeItem: key => state.delete(key)
  }, setTimeout, clearTimeout, URLSearchParams }
  vm.runInNewContext(ts.transpileModule(read('utils/miniProgramNavigation.ts'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  return { ...context.exports, urls, state, window, reloaded: () => reloaded }
}

test('native navigation passes only a string dashboard ID, with configurable registered page', async () => {
  const b = bridge()
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=%2Fpages%2Freport%2Fview')
  assert.equal(b.isMiniProgramView(),true)
  assert.equal(await b.openMiniProgramDashboard('7534457799065997312'), true)
  assert.deepEqual(b.urls,['/pages/report/view?dvId=7534457799065997312'])
  assert.throws(()=>b.miniProgramPreviewUrl('https://evil.invalid','7'))
  assert.throws(()=>b.miniProgramPreviewUrl('/pages/bi/preview','7&token=abc'))
  assert.throws(()=>b.miniProgramPreviewUrl('/pages/../view','7'))
})
test('三参数免登录在微信中直接走网页预览，不依赖 SDK 或上一次登录的原生页', async () => {
  const b = bridge()
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=%2Fpages%2Fbi%2Fpreview')
  b.configureMiniProgramView('/index?miniProgram=1')
  assert.equal(b.isMiniProgramView(), true)
  assert.equal(await b.openMiniProgramDashboard('7534457799065997312'), false)
  assert.deepEqual(b.urls, [])
  delete b.window.wx
  assert.equal(await b.openMiniProgramDashboard('7'), false)
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=https://evil.invalid')
  assert.equal(await b.openMiniProgramDashboard('7'), false)
})
test('native navigation failure is explicit; ordinary browser does not enter native bridge', async () => {
  const b = bridge(true,'/mobile.html',true)
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=/pages/bi/preview')
  await assert.rejects(b.openMiniProgramDashboard('7'))
  assert.deepEqual(b.urls,['/pages/bi/preview?dvId=7'])
  const ordinary=bridge(false)
  ordinary.configureMiniProgramView('/index')
  assert.equal(ordinary.isMiniProgramView(),false)
  assert.equal(await ordinary.openMiniProgramDashboard('7'), false)
  assert.deepEqual(ordinary.urls,[])
})
test('signed mini program presentation does not require native navigation in a browser', async () => {
  const b = bridge(false)
  b.configureMiniProgramView('/index?miniProgram=1')
  assert.equal(b.isMiniProgramView(), true)
  assert.equal(await b.openMiniProgramDashboard('7'), false)
  // No SDK or document exists in this VM: a plain browser must return before loading it.
  delete b.window.wx
  assert.equal(await b.openMiniProgramDashboard('7'), false)
  assert.deepEqual(b.urls, [])
})
test('an existing bridge can confirm native navigation even without UA or environment hints', async () => {
  const b = bridge()
  b.window.__wxjs_environment = 'browser'
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=/pages/bi/preview')
  assert.equal(b.isMiniProgramEnvironment(), false)
  assert.equal(await b.openMiniProgramDashboard('7'), true)
  assert.deepEqual(b.urls, ['/pages/bi/preview?dvId=7'])
})
test('a detected native environment never silently falls back when getEnv disagrees', async () => {
  const b = bridge(false)
  b.window.__wxjs_environment = 'miniprogram'
  b.configureMiniProgramView('/index?miniProgram=1&miniProgramPreviewPath=/pages/bi/preview')
  await assert.rejects(b.openMiniProgramDashboard('7'), /Not a mini program/)
  assert.deepEqual(b.urls, [])
})
test('session expiration is native-friendly on mobile and does not change desktop or share routes', () => {
  const mini=bridge()
  assert.equal(mini.recoverMobileReportSession(),true)
  assert.deepEqual(mini.urls,['/mobile.html#/session-expired'])
  assert.equal(mini.reloaded(),true)
  const ordinary=bridge(false)
  assert.equal(ordinary.recoverMobileReportSession(),true)
  assert.deepEqual(ordinary.urls,['/mobile.html#/login'])
  const pc=bridge(true,'/index.html')
  assert.equal(pc.recoverMobileReportSession(),false)
  mini.window.location.hash='#/de-link/abc'
  assert.equal(mini.recoverMobileReportSession(),false)
})
test('mobile homepage mounts the responsive grid and loads only metadata', () => {
  const shell=read('views/mobile/index.vue')
  const home=read('views/mobile/home/index.vue')
  const card=read('views/mobile/components/ReportCard.vue')
  assert.doesNotMatch(shell,/tabbar|Directory|Personal|activeTabbar/)
  assert.match(home,/repeat\(3, minmax\(0, 1fr\)\)/)
  for (const [width,columns] of [[600,4],[768,5],[1024,6]]) {
    const rule = new RegExp('@media \\(min-width: ' + width + 'px\\)\\s*\\{\\s*\\.report-grid\\s*\\{\\s*grid-template-columns: repeat\\(' + columns + ', minmax\\(0, 1fr\\)\\)')
    assert.match(home,rule)
  }
  assert.match(home,/max-width: 1200px/)
  assert.match(home,/appearance\.getName/)
  const brandSource = home.slice(home.indexOf('const brand = computed('), home.indexOf('const reports = ref'))
  const appearance = { getName: '' }
  const context = { appearance, computed: fn => fn }
  vm.runInNewContext(brandSource + '\nthis.brand = brand', context)
  for (const name of ['', 'DataEase', '  DataEase  ']) {
    appearance.getName = name
    assert.equal(context.brand(), '宜租乐BI')
  }
  appearance.getName = '自定义名称'
  assert.equal(context.brand(), '自定义名称')
  assert.match(home,/flex: 0 0 48px/)
  assert.match(home,/mobileCatalog\(background \? revision : undefined\)/)
  assert.match(home, /v-for="report in reports"/)
  assert.doesNotMatch(home, /type="search"|catalog-tools|listOnly|localStorage/)
  assert.doesNotMatch(card, /report_modified|updatedAt|<small/)
  assert.match(home,/loading.value = !background/)
  assert.doesNotMatch(home,/van-tabs|shortcutOption|share\/query|interactiveStore|数据分析平台|仪表板列表|共.*个/)
  assert.match(card,/aspect-ratio: 1 \/ 1\.08/)
  assert.match(card,/-webkit-line-clamp: 2/)
  assert.match(card,/:aria-label="report.name"/)
  assert.match(home,/captureAuthScope/)
  assert.match(home,/de-permission-invalidated/)
  assert.match(home,/positionKey/)
  assert.match(home,/const opened = await openMiniProgramDashboard\(report.id\)/)
  assert.match(home,/if \(!opened && scope\?\.\(\)\)/)
  assert.doesNotMatch(home,/if \(isMiniProgramView\(\)\)/)
  assert.match(home,/path: '\/panel\/mobile'/)
})
test('preview checks published dashboard first and retains original canvas, no secondary navigation', () => {
  const preview=read('views/mobile/panel/Mobile.vue')
  const authorization = preview.indexOf("checkMobileDashboard(id, query.fork('authorize'))")
  assert.ok(authorization > 0 && authorization < preview.indexOf('await initPreview('))
  assert.doesNotMatch(preview, /canvasDownload|downloadCanvas|imgUtils|from '@\/utils\/canvasUtils'/)
  assert.match(preview, /class="report-skeleton"/)
  assert.match(preview,/resourceTable: 'core'/)
  assert.match(preview,/if \(dvInfo\.mobileLayout !== true\)/)
  assert.match(preview,/selectedDesktop \? initCanvasData : initCanvasDataMobile/)
  assert.match(preview,/setMobileInPc\(!selectedDesktop\)/)
  assert.match(preview,/setInMobile\(!selectedDesktop\)/)
  assert.match(preview,/setInMobile\(false\)/)
  assert.match(read('components/data-visualization/canvas/DePreview.vue'),/isMobileReportPreview\(\) \? inMobile.value : isMobile\(\)/)
  assert.match(preview,/retainPolicyRuntime\(invalidate, \(\) => true\)/)
  const surface = read('views/mobile/panel/MobileReportCanvas.vue')
  assert.match(preview, /<mobile-report-canvas/)
  assert.match(read('views/mobile/panel/MobileInPc.vue'), /<mobile-report-canvas/)
  assert.match(surface, /<mobile-report-header/)
  assert.match(surface, /<de-preview/)
  assert.match(surface, /<canvas-opt-bar/)
  assert.doesNotMatch(preview,/van-nav-bar|storeApi|storeStatusApi|top-nav_refresh|left-arrow/)
  assert.match(surface, /height: 100% !important/)
})
test('changed Vue templates and scripts parse', () => {
  for(const file of ['views/mobile/index.vue','views/mobile/home/index.vue','views/mobile/components/ReportCard.vue',
    'views/mobile/panel/Mobile.vue','views/mobile/SessionExpired.vue','views/authorization/index.vue',
    'components/data-visualization/canvas/DePreview.vue','components/visualization/CanvasOptBar.vue']) {
    const {descriptor,errors}=parse(read(file),{filename:file})
    assert.deepEqual(errors,[],file)
    assert.deepEqual(compileTemplate({source:descriptor.template.content,filename:file,id:file}).errors,[],file)
    if(descriptor.scriptSetup) {
      const result=ts.transpileModule(descriptor.scriptSetup.content,{reportDiagnostics:true,compilerOptions:{target:ts.ScriptTarget.ES2020}})
      assert.deepEqual(result.diagnostics.filter(d=>d.category===ts.DiagnosticCategory.Error),[],file)
    }
  }
})

test('canvas mode uses exactly the CSS viewport boundary, independent of device identity', () => {
  const context = { exports: {}, window: { innerWidth: 768, location: { pathname: '/mobile.html', hash: '#/panel/mobile?dvId=123' } } }
  vm.runInNewContext(ts.transpileModule(read('utils/mobileReportLayout.ts'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  const { useDesktopReportLayout, observeReportLayout, isResponsiveReportEntry, isMobileReportPreview } = context.exports
  for (const width of [320, 599, 600, 767, 767.9]) assert.equal(useDesktopReportLayout(width), false)
  for (const width of [768, 769, 1023, 1024, 1440]) assert.equal(useDesktopReportLayout(width), true)
  assert.equal(useDesktopReportLayout(), true)
  context.window.innerWidth = 767
  assert.equal(useDesktopReportLayout(), false)
  for (const path of ['/', '/login', '/workbranch/index']) assert.equal(isResponsiveReportEntry(path), true)
  for (const path of ['/preview', '/dashboard', '/de-link/abc', '/admin-login']) assert.equal(isResponsiveReportEntry(path), false)
  assert.equal(isMobileReportPreview(), true)
  context.window.location.hash = '#/preview'
  assert.equal(isMobileReportPreview(), false)

  const listeners = new Set()
  const viewport = {
    innerWidth: 390,
    addEventListener: (name, fn) => { assert.equal(name, 'resize'); listeners.add(fn) },
    removeEventListener: (name, fn) => { assert.equal(name, 'resize'); listeners.delete(fn) }
  }
  const changes = []
  const stop = observeReportLayout(mode => changes.push(mode), viewport)
  for (const width of [599, 600, 767, 768, 800, 1024, 1023, 768, 767, 600, 390, 768]) {
    viewport.innerWidth = width
    for (const listener of listeners) listener()
  }
  assert.deepEqual(changes,[true,false,true])
  stop()
  assert.equal(listeners.size,0)
  const guard = read('permission.ts')
  assert.match(guard, /if \(!useDesktopReportLayout\(\) \|\| isMiniProgramEnvironment\(\)\)/)
  assert.match(guard, /const responsiveEntry = isResponsiveReportEntry\(to.path\)/)
  const preview = read('views/mobile/panel/Mobile.vue')
  assert.match(preview,/releaseLayout = observeReportLayout/)
  assert.match(preview,/releaseLayout\?\.\(\)/)
  assert.match(preview,/canvasQuery.invalidate\(\)/)
  assert.match(preview,/const selectedDesktop = desktopLayout.value/)
  assert.match(preview,/accessInvalidated \|\| \(scope && !scope\(\)\)/)
  assert.match(preview,/current === generation && auth\(\)/)
})
test('signed mini program redirect works even on a wide desktop-like WebView', () => {
  const b = bridge(false,'/index.html')
  const redirect = '/index?miniProgram=1&miniProgramPreviewPath=%2Fpages%2Freport%2Fview'
  assert.equal(b.isMiniProgramLogin(redirect),true)
  assert.equal(b.isMiniProgramLogin('/workbranch/index'),false)
  b.configureMiniProgramView(redirect,true)
  b.window.location.pathname='/mobile.html'
  assert.equal(b.isMiniProgramView(),true)
  assert.equal(b.state.get('de-mini-program-preview-path'),'/pages/report/view')
  b.configureMiniProgramView('/workbranch/index',true)
  assert.equal(b.isMiniProgramView(),false)
  const page=read('views/authorization/index.vue')
  assert.match(page,/miniProgram.value = isMiniProgramLogin\(data.redirectUrl\)/)
  assert.match(page,/configureMiniProgramView\(data.redirectUrl, mobileTarget\)/)
  assert.match(page,/externalLoginDestination\(data.redirectUrl, mobileTarget, miniProgram.value\)/)
})

test('live preview switches published canvases across 768px, cancels old work, and stays closed after revocation', async () => {
  const { descriptor } = parse(read('views/mobile/panel/Mobile.vue'))
  const callbacks = {}
  const ref = value => ({ value })
  const calls = []
  let generation = 0
  let authorized = true
  let layoutListener
  let stopCount = 0
  let policyInvalidator
  const store = {
    setMobileInPc: value => calls.push(['mobileInPc', value]),
    setInMobile: value => calls.push(['inMobile', value]),
    setNowPanelTrackInfo() {},
    setNowPanelJumpInfoInner() {}
  }
  const query = {
    invalidate: () => { generation++ },
    start: () => {
      const version = ++generation
      const request = { isCurrent: () => version === generation, finish() {}, fork: () => request }
      return request
    }
  }
  const pending = []
  const init = mode => (id, options, callback) => new Promise(resolve => {
    pending.push({ mode, id, options, callback, resolve })
  })
  const dependencies = {
    vue: {
      reactive: value => value, ref, shallowRef: ref,
      nextTick: fn => Promise.resolve().then(fn),
      onMounted: fn => { callbacks.mount = fn },
      onBeforeUnmount: fn => { callbacks.unmount = fn },
      watch: () => {}
    },
    'vue-router_2': { useRoute: () => ({ query: { dvId: '123' } }) },
    '@/hooks/web/useQueryScope': { useLatestQuery: () => query },
    '@/utils/mobileReportLoader': {
      takeReportClick: () => 0,
      loadMobileReportRuntime: async () => ({
        initCanvasData: init('pc'), initCanvasDataMobile: init('mobile'),
        dvMainStoreWithOut: () => store, MobileReportCanvas: {}
      })
    },
    '@/utils/mobileReportLayout': {
      useDesktopReportLayout: () => false,
      observeReportLayout: fn => { layoutListener = fn; return () => { stopCount++ } }
    },
    '@/utils/authSessionScope': { captureAuthScope: () => () => authorized },
    '@/api/mobile/report': { checkMobileDashboard: async (id, req) => { calls.push(['check', id, req.isCurrent()]) } },
    '@/config/axios/policyRuntime': { retainPolicyRuntime: fn => { policyInvalidator = fn; return () => {} } }
  }
  const context = {
    exports: {}, performance, require: name => dependencies[name] || {},
    window: { addEventListener() {}, removeEventListener() {} },
    document: { addEventListener() {}, removeEventListener() {} },
    console
  }
  const code = descriptor.scriptSetup.content + '\nthis.inspect = () => ({ state, loading, error })'
  vm.runInNewContext(ts.transpileModule(code, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  const flush = async () => { for (let i=0;i<12;i++) await Promise.resolve() }
  const payload = name => ({ canvasDataResult: [], canvasStyleResult: { name }, dvInfo: { type: 'dashboard', status: 1, mobileLayout: true }, canvasViewInfoPreview: {} })
  callbacks.mount()
  await flush()
  assert.equal(pending[0].mode,'mobile')
  layoutListener(true)
  await flush()
  assert.equal(pending[1].mode,'pc')
  assert.equal(pending[0].options.queryRequest.isCurrent(),false)
  assert.equal(pending[0].options.isCurrent(),false)
  pending[0].callback(payload('stale mobile'))
  pending[0].resolve()
  await flush()
  assert.equal(context.inspect().state.canvasStylePreview,null)
  pending[1].callback(payload('pc'))
  pending[1].resolve()
  await flush()
  assert.equal(context.inspect().state.canvasStylePreview.name,'pc')
  assert.equal(context.inspect().loading.value,false)
  layoutListener(false)
  await flush()
  assert.equal(pending[2].mode,'mobile')
  const disabled = payload('disabled after authorization')
  disabled.dvInfo.mobileLayout = false
  pending[2].callback(disabled)
  pending[2].resolve()
  await flush()
  assert.equal(context.inspect().state.canvasStylePreview,null)
  assert.match(context.inspect().error.value,/未开启移动端/)
  layoutListener(true)
  await flush()
  assert.equal(pending[3].mode,'pc')
  pending[3].callback(disabled)
  pending[3].resolve()
  await flush()
  assert.equal(context.inspect().state.canvasStylePreview,null)
  assert.match(context.inspect().error.value,/未开启移动端/)
  layoutListener(false)
  await flush()
  policyInvalidator()
  layoutListener(true)
  pending[4].callback(payload('revoked'))
  pending[4].resolve()
  await flush()
  assert.equal(pending.length,5)
  assert.equal(context.inspect().state.canvasStylePreview,null)
  assert.match(context.inspect().error.value,/权限或会话已变化/)
  assert.equal(calls.filter(call => call[0]==='check').length,5)
  callbacks.unmount()
  assert.equal(stopCount,1)
  assert.equal(calls.at(-1)[1],false)
})
