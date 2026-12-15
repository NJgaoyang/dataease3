// Run from core/core-frontend: node --test tests/policy-runtime/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')

const setup = (service = () => Promise.reject(new Error('unavailable')), preserve = () => Promise.resolve(true)) => {
  const events = new Map()
  const heartbeats = []
  let reloads = 0, intervals = 0, cleared = 0
  let timerId=0
  const retryTimers=new Map()
  const storage = new Map([['user.uid','1'],['user.oid','1'],['user.token','first']])
  const document = {
    body: null, hidden: false,
    addEventListener: (name, handler) => events.set(name, handler),
    removeEventListener: name => events.delete(name)
  }
  const window = {
    location: { reload: () => reloads++ },
    dispatchEvent: event => { if (event.type === 'de-policy-heartbeat') heartbeats.push(event.detail) },
    addEventListener: (name, handler) => events.set(name, handler),
    removeEventListener: name => events.delete(name)
  }
  window.top=window
  const context = {
    exports: {}, document, window, URLSearchParams,
    CustomEvent: class { constructor(type, init) { this.type = type; this.detail = init.detail } },
    setTimeout: (run,ms) => { retryTimers.set(++timerId,{run,ms}); return timerId },
    clearTimeout: id => retryTimers.delete(id),
    setInterval: () => ++intervals,
    clearInterval: () => cleared++,
    require: name => {
      if (name === '@/utils/pageReload') return {reloadPage: () => window.location.reload()}
      if (name === './policyService') return {getPolicyService: async () => service}
      if (name === '@/hooks/web/useCache') return {useCache:()=>({wsCache:{get:key=>storage.get(key)}})}
      if (name === '@/utils/preserveEditorDraft') return {preserveEditorDraft:preserve}
      throw new Error(name)
    }
  }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/config/axios/policyRuntime.ts','utf8'),{
    compilerOptions: {target:ts.ScriptTarget.ES2020,module:ts.ModuleKind.CommonJS}
  }).outputText,context)
  return {...context.exports, window, storage, events, heartbeats, retryTimers, reloads:()=>reloads, intervals:()=>intervals, cleared:()=>cleared}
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
  assert.equal(c.reloads(),0)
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

test('initial transient heartbeat failure quarantines then recovers without a reload', async () => {
  let available = false
  const c = setup(() => available
    ? Promise.resolve({data:{revision:'7'}})
    : Promise.reject(new Error('network unavailable')))
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  const flush = () => new Promise(resolve => setImmediate(resolve))
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(c.observePolicyRevision('7'),false)
  assert.equal(cleared,0)
  available = true
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.equal(cleared,0)
  assert.equal(c.reloads(),0)
  release()
})
test('owned token rotation during a suspended heartbeat recovers in place', async () => {
  let available = true
  const c = setup(() => available
    ? Promise.resolve({data:{revision:'7'}})
    : Promise.reject(new Error('timeout')))
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  const flush = () => new Promise(resolve => setImmediate(resolve))
  await flush()
  available = false
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  c.storage.set('user.token','second')
  c.onPolicyTokenRotated('first','second')
  available = true
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.equal(cleared,0)
  assert.equal(c.reloads(),0)
  release()
})
test('changed login or real authorization denial never resumes old data', async () => {
  let denied = false
  const c = setup(() => denied
    ? Promise.reject({httpStatus:403})
    : Promise.resolve({data:{revision:'7'}}))
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  const flush = () => new Promise(resolve => setImmediate(resolve))
  await flush()
  denied = true
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
  assert.equal(c.reloads(),0)
  denied = false
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  release()
})
test('unverified new login cannot reuse an equal permission generation', async () => {
  const c = setup(() => Promise.resolve({data:{revision:'7'}}))
  let cleared = 0
  const release = c.retainPolicyRuntime(() => cleared++)
  const flush = () => new Promise(resolve => setImmediate(resolve))
  await flush()
  c.storage.set('user.token','different-login')
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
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

test('chart heartbeat provides menu permission revision without a second timer', async () => {
  const c = setup(() => Promise.resolve({data:{revision:'9',broad:'4'}}))
  assert.equal(c.hasPolicyRuntime(),false)
  const a = c.retainPolicyRuntime(()=>assert.fail('unchanged permission'))
  const b = c.retainPolicyRuntime(()=>assert.fail('unchanged permission'))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.hasPolicyRuntime(),true)
  assert.equal(c.intervals(),1)
  assert.deepEqual(c.heartbeats,['4'])
  c.events.get('focus')()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.deepEqual(c.heartbeats,['4','4'])
  a();b()
  assert.equal(c.hasPolicyRuntime(),false)
})

test('heartbeat-only baseline can advance before any data response', async () => {
  let version = '1'
  const c = setup(() => Promise.resolve({data:{revision:version,broad:version}}))
  const release = c.retainPolicyRuntime(()=>assert.fail('no old data to invalidate'))
  const flush = () => new Promise(resolve => setImmediate(resolve))
  await flush()
  version = '2'
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.equal(c.observePolicyRevision('3'),true)
  assert.equal(c.policyRuntimeBlocked(),false)
  release()
})
test('unrelated dataset revision does not block already scoped charts', async () => {
  let version = '1'
  const c = setup(() => Promise.resolve({data:{revision:version,broad:'8',datasets:{'42':'3'}}}))
  const release = c.retainPolicyRuntime(()=>assert.fail('unrelated data change'))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.observePolicyRevision('1','8;42:3'),true)
  version = '2'
  c.events.get('focus')()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.policyRuntimeBlocked(),false)
  release()
})

test('confirmed publication clears old data and reloads only after the local draft is preserved', async () => {
  let complete
  const c = setup(() => Promise.resolve({data:{revision:'7',broad:'3'}}),
    () => new Promise(resolve => {complete = resolve}))
  let cleared = 0
  c.retainPolicyRuntime(() => cleared++)
  await new Promise(resolve => setImmediate(resolve))
  c.observePolicyRevision('7')
  const recovery = c.revalidateAfterPublication(() => true)
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
  assert.equal(c.observePolicyRevision('8'),false)
  assert.equal(c.reloads(),0)
  complete(true)
  assert.equal(await recovery,true)
  assert.equal(c.reloads(),1)
  assert.equal(c.policyRuntimeBlocked(),true)
})

test('publication recovery retains protection when draft persistence fails or editor changes', async () => {
  for (const mode of ['failed','changed']) {
    let current = true
    const c = setup(() => Promise.resolve({data:{revision:'7'}}), async () => {
      if (mode === 'changed') current = false
      return mode !== 'failed'
    })
    c.retainPolicyRuntime(() => {})
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(await c.revalidateAfterPublication(() => current),false)
    assert.equal(c.reloads(),0)
    assert.equal(c.policyRuntimeBlocked(),true)
  }
  const c = setup()
  assert.equal(await c.revalidateAfterPublication(() => false),false)
  assert.equal(c.policyRuntimeBlocked(),false)
})

test('publication acknowledgement exception never admits chart data or failed requests', () => {
  const c = setup()
  const path = '/dataVisualization/updatePublishStatus'
  assert.equal(c.isCanvasPublicationAck('post',path,200,{code:0,data:null}),true)
  assert.equal(c.isCanvasPublicationAck('post',path,200,{code:0}),true)
  for (const args of [
    ['get',path,200,{code:0}],
    ['post',path,403,{code:0}],
    ['post',path,200,{code:70001}],
    ['post',path,200,{code:0,data:{rows:[1]}}],
    ['post','/chartData/getData',200,{code:0}],
    ['post',path+'?x=1',200,{code:0}]
  ]) assert.equal(c.isCanvasPublicationAck(...args),false)
})

test('independent report publication changes only block the observing report', async () => {
  const flush = () => new Promise(resolve => setImmediate(resolve))
  let aVersion='2', bVersion='4'
  const requests=[]
  const make=()=>setup(req=>{
    const ids=req.headers?.['X-DE-Canvas-Publication-Scope']
    requests.push(ids)
    return Promise.resolve({data:{revision:'7',broad:'3',publications:ids?.split(',').map(id=>id+':'+(id==='41'?aVersion:bVersion)).join(',')}})
  })
  const a=make(), b=make()
  assert.equal(a.observeCanvasPublication('41:2'),true)
  assert.equal(b.observeCanvasPublication('42:4'),true)
  let aClear=0, bClear=0
  a.retainPolicyRuntime(()=>aClear++)
  b.retainPolicyRuntime(()=>bClear++)
  await flush()
  aVersion='3'
  a.events.get('focus')()
  b.events.get('focus')()
  await flush()
  assert.equal(a.policyRuntimeBlocked(),true)
  assert.equal(b.policyRuntimeBlocked(),false)
  assert.equal(aClear,1)
  assert.equal(bClear,0)
  assert.ok(requests.includes('41') && requests.includes('42'))
})

test('an obsolete or malformed publication response never overwrites the baseline', () => {
  const c=setup()
  c.observeCanvasPublication('41:2')
  c.retainPolicyRuntime(()=>{})
  assert.equal(c.observeCanvasPublication('41:1'),false)
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.equal(c.observeCanvasPublication('41:2'),true)
  assert.equal(c.observeCanvasPublication('41:bad'),false)
  assert.equal(c.policyRuntimeBlocked(),true)
})

test('missing publication heartbeat quarantines old data and only resumes after complete verification', async () => {
  const flush=()=>new Promise(resolve=>setImmediate(resolve))
  let complete=true
  const c=setup(()=>Promise.resolve({data:{revision:'7',broad:'3',...(complete?{publications:'41:2'}:{})}}))
  c.observeCanvasPublication('41:2')
  const release=c.retainPolicyRuntime(()=>assert.fail('transient verification should not destroy data'))
  await flush()
  complete=false
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  complete=true
  c.events.get('focus')()
  await flush()
  assert.equal(c.policyRuntimeBlocked(),false)
  release()
})

test('static published metadata retains pre-mount security baseline and negotiates scoped protocol', async () => {
  const flush = () => new Promise(resolve => setImmediate(resolve))
  let request
  const c = setup(req => {
    request = req
    return Promise.resolve({data:{revision:'8',broad:'4',publications:'41:2'}})
  })
  assert.equal(c.observeCanvasPublication('41:2','7'),true)
  let cleared=0
  c.retainPolicyRuntime(()=>cleared++)
  await flush()
  assert.equal(request.headers['X-DE-Canvas-Policy-Protocol'],'3')
  assert.equal(request.headers['X-DE-Canvas-Publication-Scope'],'41')
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(cleared,1)
})

test('independent deletion keeps verified unrelated preview but blocks deleted scope and unscoped editor', async () => {
  const flush=()=>new Promise(resolve=>setImmediate(resolve))
  let deletion='1', removed=false
  const make=(id,preview)=> {
    const c=setup(req=>{
      const scopes=req.headers?.['X-DE-Canvas-Publication-Scope']
      if(removed&&scopes==='41')return Promise.reject({httpStatus:404,category:'NOT_FOUND'})
      return Promise.resolve({data:{revision:'7',broad:'3',catalog:deletion==='1'?'4':'5',deletions:deletion,publications:scopes?scopes+':2':''}})
    })
    c.window.location.hash=preview?'#/panel/index?dvId='+id:'#/dashboard?resourceId='+id
    if(preview)c.observeCanvasPublication(id+':2','7','1')
    c.retainPolicyRuntime(()=>{},preview?()=>true:undefined)
    if(!preview)c.observePolicyRevision('7',undefined,'1')
    return c
  }
  const deleted=make('41',true),other=make('42',true),editor=make('42',false)
  await flush()
  removed=true;deletion='2'
  for(const c of [deleted,other,editor])c.events.get('focus')()
  await flush()
  assert.equal(deleted.policyRuntimeBlocked(),true)
  assert.equal(other.policyRuntimeBlocked(),false)
  assert.equal(editor.policyRuntimeBlocked(),true)
  assert.equal(other.observePolicyRevision('7',undefined,'1'),false)
  assert.equal(other.observePolicyRevision('7',undefined,'2'),true)
  assert.ok(other.heartbeats.includes('5'))
})


test('transient policy conflicts retry quickly in place only after a complete verified heartbeat', async()=>{
  let failure=true, requests=0, clears=0
  const c=setup(()=>{requests++;return failure?Promise.reject({httpStatus:409,code:50005}):Promise.resolve({data:{revision:'7'}})})
  const flush=()=>new Promise(resolve=>setImmediate(resolve))
  const release=c.retainPolicyRuntime(()=>clears++)
  await flush()
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(c.observePolicyRevision('7'),false)
  assert.equal(c.retryTimers.size,1)
  const first=[...c.retryTimers.entries()][0]
  assert.equal(first[1].ms,250)
  c.retryTimers.delete(first[0]);first[1].run()
  await flush()
  const second=[...c.retryTimers.entries()][0]
  assert.equal(second[1].ms,750)
  failure=false
  c.retryTimers.delete(second[0]);second[1].run()
  await flush()
  assert.equal(requests,3)
  assert.equal(c.policyRuntimeBlocked(),false)
  assert.equal(clears,0)
  assert.equal(c.reloads(),0)
  assert.equal(c.retryTimers.size,0)
  release()
})

test('fast heartbeat retries stop after two failures and do not bypass real revocation',async()=>{
  let error={httpStatus:409,code:50005},clears=0
  const c=setup(()=>Promise.reject(error))
  const flush=()=>new Promise(resolve=>setImmediate(resolve))
  const release=c.retainPolicyRuntime(()=>clears++)
  await flush()
  for(const ms of [250,750]){
    const [id,timer]=[...c.retryTimers.entries()][0]
    assert.equal(timer.ms,ms)
    c.retryTimers.delete(id);timer.run();await flush()
  }
  assert.equal(c.retryTimers.size,0)
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(clears,0)
  error={httpStatus:403}
  c.events.get('focus')();await flush()
  assert.equal(clears,1)
  assert.equal(c.policyRuntimeBlocked(),true)
  assert.equal(c.retryTimers.size,0)
  assert.equal(c.reloads(),0)
  release()
})

test('unmount or denial cancels queued fast policy retry',async()=>{
  for(const deny of [false,true]){
    let error={httpStatus:503},requests=0
    const c=setup(()=>{requests++;return Promise.reject(error)})
    const release=c.retainPolicyRuntime(()=>{})
    const flush=()=>new Promise(resolve=>setImmediate(resolve))
    await flush()
    const [,timer]=[...c.retryTimers.entries()][0]
    if(deny){error={httpStatus:401};c.events.get('focus')();await flush()}
    else release()
    assert.equal(c.retryTimers.size,0)
    const prior=requests
    timer.run();await flush()
    assert.equal(requests,prior)
    if(deny)release()
  }
})

test('a canceled fast retry cannot run or cancel the replacement after a focus poll',async()=>{
  let requests=0
  const c=setup(()=>{requests++;return Promise.reject({httpStatus:409,code:50005})})
  const release=c.retainPolicyRuntime(()=>{})
  const flush=()=>new Promise(resolve=>setImmediate(resolve))
  await flush()
  const stale=[...c.retryTimers.values()][0]
  c.events.get('focus')();await flush()
  const replacement=[...c.retryTimers.values()][0]
  assert.notEqual(stale,replacement)
  assert.equal(replacement.ms,750)
  stale.run();await flush()
  assert.equal(requests,2)
  assert.deepEqual([...c.retryTimers.values()],[replacement])
  release()
})
