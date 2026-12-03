// Run from core/core-frontend: node --test tests/policy-runtime/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')

const setup = (service = () => Promise.reject(new Error('unavailable'))) => {
  const events = new Map()
  let reloads = 0, intervals = 0, cleared = 0
  const document = {
    body: null, hidden: false,
    addEventListener: (name, handler) => events.set(name, handler),
    removeEventListener: name => events.delete(name)
  }
  const window = {
    location: { reload: () => reloads++ },
    addEventListener: (name, handler) => events.set(name, handler),
    removeEventListener: name => events.delete(name)
  }
  const context = {
    exports: {}, document, window,
    setInterval: () => ++intervals,
    clearInterval: () => cleared++,
    require: name => { if (name === './service') return {service}; throw new Error(name) }
  }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/config/axios/policyRuntime.ts','utf8'),{
    compilerOptions: {target:ts.ScriptTarget.ES2020,module:ts.ModuleKind.CommonJS}
  }).outputText,context)
  return {...context.exports, events, reloads:()=>reloads, intervals:()=>intervals, cleared:()=>cleared}
}

test('mounted charts are invalidated only once when revision changes', () => {
  const c = setup()
  let count = 0
  const a = c.retainPolicyRuntime(()=>count++)
  const b = c.retainPolicyRuntime(()=>count++)
  c.observePolicyRevision('1')
  c.observePolicyRevision('1')
  assert.equal(count,0)
  c.observePolicyRevision('2')
  assert.equal(count,2)
  assert.equal(c.policyRuntimeBlocked(),true)
  c.observePolicyRevision('3')
  assert.equal(c.reloads(),1)
  a();b()
  assert.equal(c.cleared(),1)
})
test('unmounted chart generations do not preserve the last observed revision', () => {
  const c = setup()
  const a = c.retainPolicyRuntime(()=>assert.fail('obsolete chart'))
  c.observePolicyRevision('1')
  a()
  assert.equal(c.events.size,0)
  const b = c.retainPolicyRuntime(()=>assert.fail('fresh chart'))
  c.observePolicyRevision('2')
  assert.equal(c.policyRuntimeBlocked(),false)
  b()
})

test('new generation polls even while the previous request is pending', async () => {
  const requests = []
  const c = setup(() => new Promise(resolve => requests.push(resolve)))
  const flush = () => new Promise(resolve => setImmediate(resolve))
  const a = c.retainPolicyRuntime(() => assert.fail('obsolete chart'))
  await flush()
  assert.equal(requests.length,1)
  a()
  const b = c.retainPolicyRuntime(() => assert.fail('fresh chart'))
  await flush()
  assert.equal(requests.length,2)
  requests[1]({data:{revision:'2'}})
  await flush()
  requests[0]({data:{revision:'1'}})
  await flush()
  assert.equal(c.policyRuntimeBlocked(),false)
  c.observePolicyRevision('2')
  assert.equal(c.reloads(),0)
  b()
})

test('initial heartbeat failure fails closed', async () => {
  const c = setup()
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
  assert.equal(c.reloads(),0)
  release()
})
test('restored browser history cannot reuse previously authorized chart data', async () => {
  const c = setup(() => Promise.resolve({data:{revision:'7'}}))
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  await new Promise(resolve => setImmediate(resolve))
  c.events.get('pageshow')({persisted:false})
  assert.equal(c.policyRuntimeBlocked(),false)
  c.events.get('pageshow')({persisted:true})
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
  release()
})
