// Run from core/core-frontend: node --test tests/session-refresh/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')
const setup = () => {
  const storage = new Map([['user.token','a'],['user.uid','1'],['user.oid','10'],['user.exp',1]])
  const calls = []
  let queue = []
  const requestStore = {
    get getRequestList(){ return queue },
    cleanCacheRequest(){ queue = [] },
    addCacheRequest(request){ queue.push(request) }
  }
  const userStore = {
    setToken: value => storage.set('user.token',value),
    setExp: value => storage.set('user.exp',value),
    setTime: value => storage.set('user.time',value)
  }
  const cache = { useCache: () => ({ wsCache: { get: key => storage.get(key) } }) }
  const auth = { exports: {}, require: () => cache }
  const compile = path => ts.transpileModule(fs.readFileSync(path,'utf8'),{
    compilerOptions:{target:ts.ScriptTarget.ES2020,module:ts.ModuleKind.CommonJS}
  }).outputText
  vm.runInNewContext(compile('src/utils/authSessionScope.ts'), auth)
  const context = { exports: {}, require: name => {
    if (name.includes('useCache')) return cache
    if (name.includes('authSessionScope')) return auth.exports
    if (name === './policyRuntime') return { onPolicyTokenRotated: () => undefined }
    if (name.includes('api/login')) return { refreshApi: () => new Promise((resolve,reject) => calls.push({resolve,reject})) }
    if (name.includes('modules/user')) return { useUserStoreWithOut: () => userStore }
    if (name.includes('modules/request')) return { useRequestStoreWithOut: () => requestStore }
    if (name.includes('utils/utils')) return { isLink: () => false }
    throw new Error(name)
  }}
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/config/axios/refresh.ts','utf8'),{
    compilerOptions:{target:ts.ScriptTarget.ES2020,module:ts.ModuleKind.CommonJS}
  }).outputText,context)
  const request = () => context.exports.configHandler({url:'/chart/data',headers:{}})
  return {storage,calls,request,auth:auth.exports}
}
test('same session shares a refresh and releases its requests with the refreshed token', async () => {
  const c = setup()
  const a = c.request(), b = c.request()
  assert.equal(c.calls.length,1)
  c.calls[0].resolve({data:{token:'a-new',exp:Date.now()+100000}})
  assert.equal((await a).headers['X-DE-TOKEN'],'a-new')
  assert.equal((await b).headers['X-DE-TOKEN'],'a-new')
})
test('a new session cannot accept an old refresh even if stored identity returns to the same values', async () => {
  const c = setup()
  const a = c.request()
  const rejected = assert.rejects(a,/session changed/)
  c.auth.invalidateAuthSession()
  c.calls[0].resolve({data:{token:'obsolete',exp:Date.now()+100000}})
  await rejected
  assert.equal(c.storage.get('user.token'),'a')
})
test('malformed refresh expiry cannot replace the existing credential', async () => {
  const c = setup()
  const a = c.request()
  const rejected = assert.rejects(a,/invalid credentials or expiry/)
  c.calls[0].resolve({data:{token:'bad',exp:1}})
  await rejected
  assert.equal(c.storage.get('user.token'),'a')
})
test('logout during refresh cannot resurrect the session', async () => {
  const c = setup()
  const a = c.request()
  const rejected = assert.rejects(a,/session changed/)
  c.storage.delete('user.token')
  c.calls[0].resolve({data:{token:'a-new',exp:123}})
  await rejected
  assert.equal(c.storage.has('user.token'),false)
})
for (const outcome of ['resolve','reject']) {
  test('old refresh '+outcome+' cannot affect a new account queue',async () => {
    const c = setup()
    const a = c.request()
    const rejected = assert.rejects(a,/session changed/)
    c.storage.set('user.token','b')
    c.storage.set('user.uid','2')
    c.storage.set('user.oid','20')
    const b = c.request()
    await rejected
    assert.equal(c.calls.length,2)
    c.calls[0][outcome](outcome==='resolve'?{data:{token:'a-new',exp:123}}:new Error('old failure'))
    await Promise.resolve()
    await Promise.resolve()
    assert.equal(c.storage.get('user.token'),'b')
    c.calls[1].resolve({data:{token:'b-new',exp:Date.now()+100000}})
    assert.equal((await b).headers['X-DE-TOKEN'],'b-new')
  })
}
