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
  await b.openMiniProgramDashboard('7534457799065997312')
  assert.deepEqual(b.urls,['/pages/report/view?dvId=7534457799065997312'])
  assert.throws(()=>b.miniProgramPreviewUrl('https://evil.invalid','7'))
  assert.throws(()=>b.miniProgramPreviewUrl('/pages/bi/preview','7&token=abc'))
  assert.throws(()=>b.miniProgramPreviewUrl('/pages/../view','7'))
})
test('native navigation failure is explicit; ordinary browser does not enter native bridge', async () => {
  const b = bridge(true,'/mobile.html',true)
  b.configureMiniProgramView('/index')
  await assert.rejects(b.openMiniProgramDashboard('7'))
  assert.deepEqual(b.urls,['/pages/bi/preview?dvId=7'])
  const ordinary=bridge(false)
  ordinary.configureMiniProgramView('/index')
  assert.equal(ordinary.isMiniProgramView(),false)
  await assert.rejects(ordinary.openMiniProgramDashboard('7'))
  assert.deepEqual(ordinary.urls,[])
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
    assert.equal(context.brand(), '宜租了BI')
  }
  appearance.getName = '自定义名称'
  assert.equal(context.brand(), '自定义名称')
  assert.match(home,/flex: 0 0 48px/)
  assert.match(home,/listMobileDashboards\(\)/)
  assert.doesNotMatch(home,/search|van-tabs|shortcutOption|share\/query|interactiveStore|数据分析平台|仪表板列表|共.*个/)
  assert.match(card,/aspect-ratio: 1 \/ 1\.08/)
  assert.match(card,/-webkit-line-clamp: 2/)
  assert.match(card,/:aria-label="report.name"/)
  assert.match(home,/captureAuthScope/)
  assert.match(home,/de-permission-invalidated/)
  assert.match(home,/positionKey/)
  assert.match(home,/openMiniProgramDashboard\(report.id\)/)
  assert.match(home,/path: '\/panel\/mobile'/)
})
test('preview checks published dashboard first and retains original canvas, no secondary navigation', () => {
  const preview=read('views/mobile/panel/Mobile.vue')
  assert.ok(preview.indexOf('await checkMobileDashboard(id)') < preview.indexOf('await initPreview('))
  assert.match(preview,/resourceTable: 'core'/)
  assert.match(preview,/if \(!desktopLayout && !dvInfo.mobileLayout\)/)
  assert.match(preview,/desktopLayout \? initCanvasData : initCanvasDataMobile/)
  assert.match(preview,/setMobileInPc\(!desktopLayout\)/)
  assert.match(preview,/setInMobile\(!desktopLayout\)/)
  assert.match(preview,/setInMobile\(false\)/)
  assert.match(read('components/data-visualization/canvas/DePreview.vue'),/isMobileReportPreview\(\) \? inMobile.value : isMobile\(\)/)
  assert.match(preview,/retainPolicyRuntime\(invalidate\)/)
  assert.match(preview,/<de-preview/)
  assert.match(preview,/<canvas-opt-bar/)
  assert.doesNotMatch(preview,/van-nav-bar|storeApi|storeStatusApi|top-nav_refresh|left-arrow/)
  assert.match(preview,/height: 100% !important/)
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

test('tablet detection handles iPad desktop UA, Android tablets, named tablet models and phone landscape', () => {
  const context = { exports: {}, window: { location: { pathname: '/mobile.html', hash: '#/panel/mobile?dvId=123' } } }
  vm.runInNewContext(ts.transpileModule(read('utils/mobileReportLayout.ts'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  const { isReportTablet, useDesktopReportLayout, isTabletReportEntry, isMobileReportPreview } = context.exports
  const tablets = [
    { userAgent: 'Mozilla/5.0 (iPad; CPU OS 18_0 like Mac OS X) Mobile/15E148' },
    { userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15) Safari', maxTouchPoints: 5 },
    { userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel C) Chrome Safari' },
    { userAgent: 'Mozilla/5.0 (Linux; Android 14; HUAWEI MatePad) Mobile Safari' },
    { userAgent: 'Mozilla/5.0 (Linux; Android 14; SM-T970) Mobile Safari' }
  ]
  for (const device of tablets) {
    assert.equal(isReportTablet(device), true)
    assert.equal(useDesktopReportLayout(device, 600), true)
    assert.equal(useDesktopReportLayout(device, 1280), true)
    assert.equal(isTabletReportEntry('/workbranch/index', device), true)
    assert.equal(isTabletReportEntry('/login', device), true)
    assert.equal(isTabletReportEntry('/preview', device), false)
    assert.equal(isTabletReportEntry('/de-link/abc', device), false)
  }
  for (const device of [
    { userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0) Mobile Safari' },
    { userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) Chrome Mobile Safari' }
  ]) {
    assert.equal(isReportTablet(device), false)
    assert.equal(useDesktopReportLayout(device, 393), false)
    assert.equal(useDesktopReportLayout(device, 900), false)
  }
  const pc = { userAgent: 'Mozilla/5.0 (Windows NT 10.0) Chrome', maxTouchPoints: 10 }
  const mac = { userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X) Safari', maxTouchPoints: 0 }
  for (const device of [pc, mac]) {
    assert.equal(isReportTablet(device), false)
    assert.equal(isTabletReportEntry('/workbranch/index', device), false)
    assert.equal(useDesktopReportLayout(device, 767), false)
    assert.equal(useDesktopReportLayout(device, 768), true)
  }
  assert.equal(isMobileReportPreview(), true)
  context.window.location.hash = '#/preview'
  assert.equal(isMobileReportPreview(), false)
  const guard = read('permission.ts')
  assert.match(guard, /isMobile\(\) \|\|\s+isReportTablet\(\)/)
  assert.match(guard, /isMobile\(\) \|\| isTabletReportEntry\(to.path\)/)
})
