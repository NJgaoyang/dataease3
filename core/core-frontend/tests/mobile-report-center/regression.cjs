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
test('mobile homepage only mounts the approved three-column grid, and loads only metadata', () => {
  const shell=read('views/mobile/index.vue')
  const home=read('views/mobile/home/index.vue')
  const card=read('views/mobile/components/ReportCard.vue')
  assert.doesNotMatch(shell,/tabbar|Directory|Personal|activeTabbar/)
  assert.match(home,/repeat\(3, minmax\(0, 1fr\)\)/)
  assert.match(home,/appearance\.getName/)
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
  assert.ok(preview.indexOf('await checkMobileDashboard(id)') < preview.indexOf('await initCanvasDataMobile('))
  assert.match(preview,/resourceTable: 'core'/)
  assert.match(preview,/dvInfo.mobileLayout/)
  assert.match(preview,/retainPolicyRuntime\(invalidate\)/)
  assert.match(preview,/<de-preview/)
  assert.match(preview,/<canvas-opt-bar/)
  assert.doesNotMatch(preview,/van-nav-bar|storeApi|storeStatusApi|top-nav_refresh|left-arrow/)
  assert.match(preview,/height: 100% !important/)
})
test('changed Vue templates and scripts parse', () => {
  for(const file of ['views/mobile/index.vue','views/mobile/home/index.vue','views/mobile/components/ReportCard.vue',
    'views/mobile/panel/Mobile.vue','views/mobile/SessionExpired.vue','views/authorization/index.vue']) {
    const {descriptor,errors}=parse(read(file),{filename:file})
    assert.deepEqual(errors,[],file)
    assert.deepEqual(compileTemplate({source:descriptor.template.content,filename:file,id:file}).errors,[],file)
    if(descriptor.scriptSetup) {
      const result=ts.transpileModule(descriptor.scriptSetup.content,{reportDiagnostics:true,compilerOptions:{target:ts.ScriptTarget.ES2020}})
      assert.deepEqual(result.diagnostics.filter(d=>d.category===ts.DiagnosticCategory.Error),[],file)
    }
  }
})
