const {test}=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const vm=require('node:vm')
const ts=require('typescript')
const compile=path=>ts.transpileModule(fs.readFileSync(path,'utf8'),{
 compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}
}).outputText
const setup=()=>{
 let id=0, reloads=0
 const scheduled=new Map(),storage=new Map()
 const window={location:{href:'http://fixture/#/preview?dvId=1',reload:()=>reloads++},
 sessionStorage:{setItem:(key,value)=>storage.set(key,value)}}
 const helper={exports:{},window}
 vm.runInNewContext(compile('src/utils/pageReload.ts'),helper)
 const ctx={exports:{},window,require:()=>helper.exports,setTimeout:(cb,ms)=>{
   scheduled.set(++id,{cb,ms});return id
 },clearTimeout:id=>scheduled.delete(id)}
 vm.runInNewContext(compile('src/utils/reportRefreshTimer.ts'),ctx)
 return {timer:ctx.exports.createReportRefreshTimer(),window,scheduled,storage,
 reloads:()=>reloads, reloadPage:helper.exports.reloadPage}
}
test('one active report timer retains the configured delay and records its cause',()=>{
 const c=setup(),owner=c.timer.begin()
 owner.schedule(true,5,'minute')
 const obsolete=[...c.scheduled.values()][0]
 owner.schedule(true,2,'second')
 obsolete.cb()
 assert.equal(c.reloads(),0)
 assert.equal(c.scheduled.size,1)
 const pending=[...c.scheduled.values()][0]
 assert.equal(pending.ms,2000)
 pending.cb()
 assert.equal(c.reloads(),1)
 const record=JSON.parse(c.storage.get('de-pending-auto-reload'))
 assert.equal(record.reason,'report-timer')
 assert.equal(typeof record.at,'number')
 assert.deepEqual(Object.keys(record).sort(),['at','reason'])
})
test('superseded loads cannot rearm a timer even if old callback was queued',()=>{
 const c=setup(),old=c.timer.begin()
 old.schedule(true,1,'minute')
 const pending=[...c.scheduled.values()][0]
 const next=c.timer.begin()
 assert.equal(c.scheduled.size,0)
 old.schedule(true,1,'second')
 pending.cb()
 assert.equal(c.reloads(),0)
 assert.equal(c.scheduled.size,0)
 next.schedule(true,3,'second')
 assert.equal(c.scheduled.size,1)
})
test('leaving the route or disposing a component prevents stale reloads',()=>{
 for(const dispose of [false,true]){
   const c=setup(),owner=c.timer.begin()
   owner.schedule(true,1,'second')
   const pending=[...c.scheduled.values()][0]
   if(dispose)c.timer.dispose()
   else c.window.location.href='http://fixture/#/dashboard?resourceId=2'
   pending.cb()
   owner.schedule(true,1,'second')
   assert.equal(c.reloads(),0)
   assert.equal(owner.current(),!dispose)
   if(dispose)assert.equal(c.scheduled.size,0)
 }
})
test('disabled or invalid timeout cannot schedule a reload',()=>{
 const c=setup(),owner=c.timer.begin()
 for(const amount of [0,-1,undefined,'bad',Infinity,2147483648]){
   owner.schedule(true,amount,'minute')
   assert.equal(c.scheduled.size,0)
 }
 owner.schedule(false,1,'second')
 assert.equal(c.scheduled.size,0)
})
test('blocked session storage cannot prevent required security reload',()=>{
 const c=setup()
 c.window.sessionStorage.setItem=()=>{throw new Error('storage unavailable')}
 c.reloadPage('policy-generation')
 assert.equal(c.reloads(),1)
})
