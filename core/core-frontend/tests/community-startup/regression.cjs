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
