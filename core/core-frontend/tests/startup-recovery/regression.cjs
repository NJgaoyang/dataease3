const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const {test} = require('node:test')
const compile = source => ts.transpileModule(source, {
  compilerOptions: {module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}
}).outputText
const helpers = () => {
  const delays=[]
  const context={exports:{},console:{warn(){}},setTimeout:(fn,ms)=>{delays.push(ms);fn()}}
  vm.runInNewContext(compile(fs.readFileSync('src/utils/startupRecovery.ts','utf8')),context)
  return {...context.exports,delays}
}
test('network and policy conflict reads retry at most twice with bounded delay',async()=>{
  const h=helpers()
  let count=0
  assert.equal(await h.retryStartupRead(async()=>{
    if(++count<3) throw {httpStatus:409,code:50005}
    return 'verified'
  },()=>true),'verified')
  assert.deepEqual(h.delays,[250,750])
  count=0
  await assert.rejects(h.retryStartupRead(async()=>{
    count++;throw {transportCode:'ERR_NETWORK'}
  },()=>true),e=>e.transportCode==='ERR_NETWORK')
  assert.equal(count,3)
})
test('401, 403, unrelated conflict, cancellation and malformed responses never retry',async()=>{
  const h=helpers()
  for(const error of [{httpStatus:401},{httpStatus:403},{httpStatus:409,code:50003},
    {code:'ERR_CANCELED'},new Error('malformed bootstrap'),{httpStatus:403,code:'ERR_NETWORK'}]){
    let calls=0
    await assert.rejects(h.retryStartupRead(async()=>{calls++;throw error},()=>true),e=>e===error)
    assert.equal(calls,1)
  }
  assert.deepEqual(h.delays,[])
})
test('old session cannot commit a late read or retry after identity changes',async()=>{
  const h=helpers()
  let current=true
  await assert.rejects(h.retryStartupRead(async()=>{current=false;return 'old'},()=>current),/Obsolete startup/)
  current=true
  let calls=0
  await assert.rejects(h.retryStartupRead(async()=>{calls++;current=false;throw {code:50005,httpStatus:409}},()=>current))
  assert.equal(calls,1)
})
test('optional configuration does not swallow authentication or session cancellation',async()=>{
  const h=helpers()
  assert.equal(await h.optionalStartupConfig(async()=>{throw new Error('unavailable')},'safe'),'safe')
  for(const error of [{httpStatus:401},{httpStatus:403},{code:'ERR_CANCELED'}])
    await assert.rejects(h.optionalStartupConfig(async()=>{throw error},'safe'),e=>e===error)
})
const desktop=({revisions,treeError,bootstrapError}={})=>{
  const source=fs.readFileSync('src/permission.ts','utf8')
  const segment=source.slice(source.indexOf('let routeDisposers:'),source.indexOf('let backgroundPermissionFlight:'))
  let ready=false,clearCount=0,bootstrapCount=0,treeCount=0,installed=0,scope=true
  const calls=[]
  const context={
    Date, captureAuthScope:()=>()=>scope,
    permissionStore:{
      get getIsAddRouters(){return ready},get getAddRouters(){return [{name:'workbranch'}]},
      getCurrentPath:'/workbranch/index',setCurrentPath(){},
      clear(){ready=false;clearCount++},generateRoutes:async()=>{},
      setIsAddRouters(v){ready=v;calls.push(v?'ready':'not-ready')}
    },
    interactiveStore:{clear(){},initInteractive:async()=>{treeCount++;if(treeError)throw treeError},notifyCatalogChanged(){}},
    userStore:{clearRoleFlags(){},refreshRoleFlags:async()=>{}},
    router:{addRoute(){installed++;return()=>{installed--}}},
    readPermissionBootstrap:async()=>{bootstrapCount++;if(bootstrapError)throw bootstrapError;return {broad:'7',menus:[],user:{}}},
    readPermissionRevision:async()=>revisions?.shift()??'7',
    permissionRouteSnapshot:()=> 'same',isCatalogOnlyRefresh:()=>false
  }
  vm.runInNewContext(compile(segment)+'\nthis.testApi={refreshPermissions,error:()=>permissionFailure}',context)
  return {...context.testApi,stats:()=>({ready,clearCount,bootstrapCount,treeCount,installed,calls}),invalidate:()=>{scope=false}}
}
test('real desktop refresh rejects inconsistent generation and rebuilds only after coherent retry',async()=>{
  const ctx=desktop({revisions:['8','7']})
  const h=helpers()
  await h.retryStartupRead(async()=>{
    if(!await ctx.refreshPermissions(false,true))throw ctx.error()
  },()=>true)
  const stats=ctx.stats()
  assert.equal(stats.bootstrapCount,2)
  assert.equal(stats.treeCount,2)
  assert.equal(stats.installed,1)
  assert.equal(stats.ready,true)
  assert.deepEqual(stats.calls.filter(x=>x==='ready'),['ready'])
})
test('real desktop refresh fails closed after repeated conflict and never installs ready state',async()=>{
  const ctx=desktop({revisions:['8','8','8']})
  await assert.rejects(helpers().retryStartupRead(async()=>{
    if(!await ctx.refreshPermissions(false,true))throw ctx.error()
  },()=>true),e=>e.httpStatus===409)
  const stats=ctx.stats()
  assert.equal(stats.ready,false)
  assert.equal(stats.installed,0)
  assert.equal(stats.bootstrapCount,3)
})
test('real desktop authorization and tree errors leave no authorized routes on failure',async()=>{
  for(const option of [{bootstrapError:{httpStatus:401}},{treeError:{httpStatus:403}}]){
    const ctx=desktop(option)
    await assert.rejects(helpers().retryStartupRead(async()=>{
      if(!await ctx.refreshPermissions(false,true))throw ctx.error()
    },()=>true))
    assert.equal(ctx.stats().ready,false)
    assert.equal(ctx.stats().installed,0)
    assert.equal(ctx.stats().bootstrapCount,1)
  }
})
