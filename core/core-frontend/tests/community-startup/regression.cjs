// Run from core/core-frontend: node --test tests/community-startup/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')

const load = (path, imports) => {
  const context = { exports: {}, require: name => {
    if (!(name in imports)) throw new Error(name)
    return imports[name]
  } }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync(path, 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, esModuleInterop: true }
  }).outputText, context)
  return context.exports
}

test('community frontend has no legacy license state or remote extension loader', () => {
  const app = fs.readFileSync('src/store/modules/app.ts', 'utf8')
  assert.doesNotMatch(app, /getXpackValid|xpackValid|setXpackValid/)
  assert.equal(fs.existsSync('src/api/plugin.ts'), false)
  const loader = fs.readFileSync('src/components/plugin/src/adapters.ts', 'utf8')
  assert.match(loader, /PluginLoadError\(\s*'UNAVAILABLE'/)
  assert.doesNotMatch(loader, /new Function|axios|request\.get/)
})
test('community HMAC uses the status endpoint and fails closed on malformed responses', async () => {
  const urls = []
  let body = { code: 0, data: { version: 2, enabled: false } }
  const api = load('src/config/axios/hmacTransport.ts', {
    axios: {
      get: () => assert.fail('unexpected XPack request'),
      request: async config => { urls.push(config.url); return { data: body } }
    },
    './config': { config: { request_timeout: 1000 } }
  })
  assert.equal((await api.requestHmac('/de2api')).enabled, false)
  assert.deepEqual(urls, ['/de2api/perSetting/hmac/info'])
  body = { code: 0, data: null }
  await assert.rejects(api.requestHmac('/de2api'), /initialization_failed/)
})

test('cold permission bootstrap retains final version and auth-scope checks', () => {
  const code = fs.readFileSync('src/permission.ts', 'utf8')
  assert.match(code, /await readPermissionBootstrap\(\)/)
  assert.match(code, /refreshRoleFlags\(isCurrent, bootstrap\.user\)/)
  assert.match(code, /await interactiveStore\.initInteractive\(true, isCurrent\)/)
  assert.match(code, /\(await readPermissionRevision\(\)\) !== revision/)
  assert.match(code, /generation === permissionGeneration && scope\(\)/)
})

test('cold permission bootstrap hydrates the complete profile without a second profile request', async () => {
  const user = { id: '1', oid: '10', name: 'User', language: 'zh-CN', systemAdmin: false, orgAdmin: true }
  let data = { broad: '7', menus: [], user }
  let calls = 0
  const api = load('src/api/permissionBootstrap.ts', {
    '@/config/axios/policyService': {
      getPolicyService: async () => async config => {
        calls++
        assert.equal(config.url, '/community/query-policy/bootstrap')
        return { data }
      }
    }
  })
  const profiles = []
  const hydrate = async value => { profiles.push(value); return true }
  const result = await api.preparePermissionBootstrap(() => true, hydrate)
  assert.equal(result, data)
  assert.equal(profiles[0], user)
  assert.equal(calls, 1)

  data = { broad: '7', menus: [], user: { id: '1', oid: '10', systemAdmin: false, orgAdmin: true } }
  await api.preparePermissionBootstrap(() => true, hydrate)
  assert.equal(profiles[1], undefined)
  const before = calls
  assert.equal(await api.preparePermissionBootstrap(() => false, hydrate), undefined)
  assert.equal(calls, before)
  assert.equal(profiles.length, 2)
  assert.equal(await api.preparePermissionBootstrap(() => true, async () => false), undefined)
  // Profile hydration itself advances the identity generation; a successful
  // committed hydrate must not be rejected by the pre-hydration scope.
  let current = true
  assert.equal(await api.preparePermissionBootstrap(() => current, async () => {
    current = false
    return true
  }), data)
})

test('permission bootstrap rejects malformed or missing role identity', async () => {
  const api = load('src/api/permissionBootstrap.ts', {
    '@/config/axios/policyService': {
      getPolicyService: async () => async () => ({
        data: { broad: '1', menus: [], user: { id: '1', oid: '10', systemAdmin: 'true' } }
      })
    }
  })
  await assert.rejects(api.readPermissionBootstrap(), /Invalid permission bootstrap/)
})

test('retired route components cannot be restored by stale menu records', () => {
  const { isRetiredMenuComponent } = load('src/utils/retiredMenuComponent.ts', {})
  for (const component of [
    'menu/system/report', '/menu/system/report/index',
    'menu/system/sync', 'menu/setting/plugin/index', '/menu/data/data-filling',
    'menu/spreadsheet', '/menu/spreadsheet/index', 'menu/data/spreadsheet/index'
  ]) assert.equal(isRetiredMenuComponent(component), true)
  for (const component of [null, 'Layout', 'menu/system/sysuser', 'visualized/data/dataset',
    'menu/system/reporting', 'menu/setting/plugin-settings', 'menu/spreadsheet-preview'
  ]) assert.equal(isRetiredMenuComponent(component), false)
  assert.match(fs.readFileSync('src/router/establish.ts', 'utf8'),
    /if \(isRetiredMenuComponent\(router\.component\)\) continue/)
})

test('scheduled report management source and route are physically removed', () => {
  for (const path of ['src/views/menu/system/report', 'src/views/pages/menu/system/report']) {
    assert.equal(fs.existsSync(path), false, path)
  }
})

test('legacy threshold forms have no deleted report API or disabled remote notification dependencies', () => {
  const { parse, compileTemplate } = require('@vue/compiler-sfc')
  for (const name of ['ThresholdWarnForm', 'BatchReciDialog']) {
    const filename = 'src/views/component/threshold-warning/form/' + name + '.vue'
    const source = fs.readFileSync(filename, 'utf8')
    assert.doesNotMatch(source, /menu\/system\/report\/api|queryCategoryStatusApi|larkGroupOptionApi|larksuiteGroupOptionApi|webhookOptionsApi/)
    const { descriptor, errors } = parse(source, { filename })
    assert.deepEqual(errors, [])
    assert.deepEqual(compileTemplate({
      source: descriptor.template.content, filename, id: filename
    }).errors, [])
  }
})


test('cold permission recovery clears only the current explicitly rejected login', () => {
  const { recoverColdPermissionSession } = load('src/api/permissionBootstrap.ts', {
    '@/config/axios/policyService': {}
  })
  let clears = 0
  const clear = () => clears++
  for (const error of [new Error('timeout'), { httpStatus: 403, category: 'FORBIDDEN' }, { httpStatus: 503 }, undefined]) {
    assert.equal(recoverColdPermissionSession(error, () => true, clear), false)
  }
  assert.equal(recoverColdPermissionSession({ httpStatus: 401 }, () => false, clear), false)
  assert.equal(clears, 0)
  assert.equal(recoverColdPermissionSession({ httpStatus: 401 }, () => true, clear), true)
  assert.equal(recoverColdPermissionSession({ category: 'UNAUTHENTICATED' }, () => true, clear), true)
  assert.equal(clears, 2)
})

test('menu bootstrap and verification use the same protocol after report publication', async () => {
  const user = {id:'1',oid:'10',name:'User',language:'zh-CN',systemAdmin:true,orgAdmin:false}
  const api = load('src/api/permissionBootstrap.ts', {
    '@/config/axios/policyService': {
      getPolicyService: async () => async config => {
        assert.equal(config.headers?.['X-DE-Canvas-Policy-Protocol'], '2')
        return {data: config.url.endsWith('/bootstrap')
          ? {broad:'7',menus:[],user}
          : {broad:config.headers?.['X-DE-Canvas-Policy-Protocol']==='2'?'7':'8'}}
      }
    }
  })
  const before = await api.readPermissionBootstrap()
  assert.equal(await api.readPermissionRevision(), before.broad)
})

test('resource generation changes alone retain identical authorized route snapshots', () => {
  const { permissionRouteSnapshot } = load('src/api/permissionBootstrap.ts', {
    '@/config/axios/policyService': {}
  })
  const baseline={broad:'7',menus:[{name:'panel',children:[{name:'index'}]}],
    user:{id:'1',oid:'10',systemAdmin:false,orgAdmin:true}}
  const copy=()=>JSON.parse(JSON.stringify(baseline))
  const key=permissionRouteSnapshot(baseline,false)
  let next=copy();next.broad='8'
  assert.equal(permissionRouteSnapshot(next,false),key)
  next=copy();next.menus[0].children=[]
  assert.notEqual(permissionRouteSnapshot(next,false),key)
  next=copy();next.user.orgAdmin=false
  assert.notEqual(permissionRouteSnapshot(next,false),key)
  next=copy();next.user.oid='11'
  assert.notEqual(permissionRouteSnapshot(next,false),key)
  assert.notEqual(permissionRouteSnapshot(baseline,true),key)
  const code=fs.readFileSync('src/permission.ts','utf8')
  assert.match(code,/if \(!keepRoutes\) clearPermissionState\(\)/)
  assert.match(code,/await interactiveStore\.initInteractive\(true, isCurrent\)/)
  assert.match(code,/if \(\(await readPermissionRevision\(\)\) !== revision\)/)
})

test('catalog-only refresh requires unchanged actual security and broad scope',()=>{
  const {isCatalogOnlyRefresh}=load('src/api/permissionBootstrap.ts',{'@/config/axios/policyService':{}})
  const before={broad:'7',policyBroad:'4',security:'6',deletions:'3'}
  const next={...before,broad:'8',deletions:'4'}
  assert.equal(isCatalogOnlyRefresh(before,next),true)
  assert.equal(isCatalogOnlyRefresh(before,{...next,security:'7'}),false)
  assert.equal(isCatalogOnlyRefresh(before,{...next,policyBroad:'5'}),false)
  assert.equal(isCatalogOnlyRefresh(before,{...next,deletions:undefined}),false)
})
