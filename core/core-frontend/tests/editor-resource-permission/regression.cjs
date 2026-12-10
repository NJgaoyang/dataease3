const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const ts = require('typescript')
const vm = require('node:vm')
const root = resolve(__dirname, '../../src')
const read = path => readFileSync(resolve(root,path),'utf8')
const transpile = source => ts.transpileModule(source,{
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText

function fixture() {
  const listeners = new Map(), timers = new Map(), intervals = new Map()
  let n = 0, session = true, target = { id:'9007199254740993123', opt: undefined }
  let response = async () => ({data:'Repeat'})
  const requests = [], denied = []
  const context = {
    exports:{},
    require: name => name === '@/config/axios'
      ? {default:{post: async req => { requests.push(req); return response(req) }}}
      : {captureAuthScope: () => () => session},
    window:{
      addEventListener:(name,fn) => listeners.set(name,fn),
      removeEventListener:(name,fn) => { if(listeners.get(name)===fn) listeners.delete(name) }
    },
    setTimeout: fn => {timers.set(++n,fn);return n},
    clearTimeout:id=>timers.delete(id),
    setInterval: fn=>{intervals.set(++n,fn);return n},
    clearInterval:id=>intervals.delete(id),
  }
  vm.runInNewContext(transpile(read('utils/editorResourcePermission.ts')),context)
  const flush = async () => {for(let i=0;i<15;i++) await Promise.resolve()}
  const tick = async () => {const list=[...timers.values()];timers.clear();list.forEach(fn=>fn());await flush()}
  const emit = (key,oldValue='old',newValue='{}') => listeners.get('storage')?.({key,oldValue,newValue})
  return {
    ...context.exports, requests, denied, listeners, timers, intervals, emit, flush, tick,
    response: fn => {response=fn}, setSession:value=>{session=value}, setTarget:value=>{target=value},
    start:key=>context.exports.watchEditorAccess(key,()=>target,id=>denied.push(id)),
    heartbeat:()=>{for(const fn of intervals.values())fn()}
  }
}
test('server manage check treats both content-version results as authorized, without trusting local role/cache', async()=>{
  const f=fixture()
  assert.equal(await f.probeEditorAccess('9007199254740993123'),'allowed')
  assert.equal(f.requests[0].url,'/dataVisualization/checkCanvasChange')
  assert.equal(f.requests[0].data.id,'9007199254740993123')
  for(const data of ['Success','Repeat']){
    f.response(async()=>({data}))
    assert.equal(await f.probeEditorAccess('7'),'allowed')
  }
  for(const failure of [{category:'FORBIDDEN'},{httpStatus:403},{code:70001},{httpStatus:401},{category:'UNAUTHENTICATED'}]){
    f.response(async()=>{throw failure})
    assert.equal(await f.probeEditorAccess('7'),'denied')
  }
  f.response(async()=>{throw {httpStatus:503}})
  assert.equal(await f.probeEditorAccess('7'),'unavailable')
  f.response(async()=>({data:null}))
  assert.equal(await f.probeEditorAccess('7'),'unavailable')
})
for(const key of ['panel-weight','screen-weight']){
 test(key+': iframe clears and repopulates cache; coalesced server check does not close authorized editor',async()=>{
  const f=fixture();const stop=f.start(key)
  f.emit(key,'{"7":7}','{}')
  f.emit(key,'{}','{"7":7}')
  f.emit(key,'{"7":7}','{"7":7}')
  await f.tick()
  assert.equal(f.requests.length,1)
  assert.equal(f.denied.length,0)
  f.response(async()=>{throw {httpStatus:503}})
  f.heartbeat();await f.tick()
  assert.equal(f.denied.length,0)
  f.response(async()=>{throw {category:'FORBIDDEN'}})
  f.heartbeat();await f.tick()
  assert.deepEqual(f.denied,['9007199254740993123'])
  stop()
  assert.equal(f.listeners.size,0)
  assert.equal(f.timers.size,0)
  assert.equal(f.intervals.size,0)
 })
}
test('late denial for a previous target and unmounted editors cannot close a new editor',async()=>{
  const f=fixture();const stop=f.start('panel-weight')
  let reject
  f.response(()=>new Promise((_yes,no)=>{reject=no}))
  f.emit('panel-weight');await f.tick()
  f.setTarget({id:'8',opt:'copy'})
  reject({httpStatus:403});await f.flush()
  assert.equal(f.denied.length,0)
  f.emit('panel-weight');await f.tick()
  stop()
  reject({httpStatus:403});await f.flush()
  assert.equal(f.denied.length,0)
})
test('identity changes fail closed even when the next server response could allow the resource',async()=>{
  const f=fixture();const stop=f.start('panel-weight')
  f.setSession(false)
  f.emit('de_v3_user.oid')
  await f.tick()
  assert.deepEqual(f.denied,['9007199254740993123'])
  assert.equal(f.requests.length,0)
  stop()
})
test('editors use authoritative permission probes and invalidate saves on real revocation',()=>{
  for(const [file,key] of [['views/dashboard/index.vue','panel-weight'],['views/data-visualization/indexV3.vue','screen-weight']]){
    const source=read(file)
    assert.match(source,/await probeEditorAccess\(String\(resourceId\)\)/)
    assert.match(source,new RegExp("watchEditorAccess\\(\\s*'"+key+"'"))
    assert.doesNotMatch(source,/check\(wsCache.get\('(panel|screen)-weight'\)/)
    assert.match(source,/editorSession.fail\(\)/)
    assert.match(source,/stopEditorPermissionWatch\?\.\(\)/)
  }
})
