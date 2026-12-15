const assert=require('node:assert/strict')
const fs=require('node:fs')
const vm=require('node:vm')
const ts=require('typescript')
const {test}=require('node:test')
const {reactive,watch,nextTick}=require('vue')
const compile=source=>ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}}).outputText
const setup=()=>{
 const calls=[],storage=new Map([['user.uid','11'],['user.oid','21'],['user.token','first']])
 const window={
   location:new URL('http://fixture.test/#/workbranch/index'),
   open(url,target){
     const child={closed:false,location:new URL(url,window.location.href),focuses:0,draft:'',focus(){this.focuses++}}
     calls.push({url,target,child})
     return child
   }
 }
 const auth={exports:{},require:()=>({useCache:()=>({wsCache:{get:key=>storage.get(key)}})})}
 vm.runInNewContext(compile(fs.readFileSync('src/utils/authSessionScope.ts','utf8')),auth)
 const context={exports:{},window,URL,URLSearchParams,require:name=>{
   if(name.endsWith('useCache'))return {useCache:()=>({wsCache:{get:key=>storage.get(key)}})}
   if(name.endsWith('authSessionScope'))return auth.exports
   throw new Error(name)
 }}
 vm.runInNewContext(compile(fs.readFileSync('src/utils/openReportEditor.ts','utf8')),context)
 const open=(id='9007199254740993',type='dashboard',target='_blank')=>context.exports.openReportEditor(
   type==='dataV'?'#/dvCanvas?dvId='+id:'#/dashboard?resourceId='+id,type,id,target)
 return {open,calls,storage,window,auth:auth.exports}
}
test('repeat edits and exact Snowflake IDs reuse the existing editor without changing its URL',()=>{
 const c=setup()
 const first=c.open()
 first.draft='unsaved'
 assert.equal(c.open(),first)
 assert.equal(first.draft,'unsaved')
 assert.equal(first.focuses,1)
 assert.equal(c.calls.length,1)
 assert.notEqual(c.open('9007199254740992'),first)
 assert.notEqual(c.open('9007199254740993','dataV'),first)
 assert.equal(c.calls.length,3)
})
test('rapid double clicks share the pending blank window, then reuse the loaded editor',()=>{
 const c=setup(),first=c.open()
 first.location=new URL('about:blank')
 assert.equal(c.open(),first)
 first.location=new URL(c.calls[0].url)
 assert.equal(c.open(),first)
 assert.equal(c.calls.length,1)
 first.location=new URL('about:blank')
 assert.notEqual(c.open(),first)
})
test('closed, unrelated and cross-origin windows are never navigated or reused',()=>{
 const c=setup(),first=c.open()
 first.closed=true
 const second=c.open()
 assert.notEqual(second,first)
 second.location=new URL('http://fixture.test/#/dashboard?resourceId=5')
 const third=c.open()
 assert.notEqual(third,second)
 assert.equal(second.location.hash,'#/dashboard?resourceId=5')
 Object.defineProperty(third,'location',{get(){throw new Error('cross origin')}})
 assert.notEqual(c.open(),third)
 assert.equal(c.calls.length,4)
})
test('account, organization and login generation changes isolate editor handles',()=>{
 const c=setup(),first=c.open()
 c.storage.set('user.oid','22')
 const second=c.open()
 assert.notEqual(second,first)
 c.storage.set('user.oid','21')
 assert.notEqual(c.open(),first)
 const fourth=c.open()
 c.auth.invalidateAuthSession()
 assert.notEqual(c.open(),fourth)
 c.storage.set('user.uid','12')
 assert.notEqual(c.open(),first)
})
test('same editor route in current page does not create another window; self mode is retained',()=>{
 const c=setup()
 c.window.location=new URL('http://fixture.test/#/dashboard?resourceId=9007199254740993')
 assert.equal(c.open(),c.window)
 assert.equal(c.calls.length,0)
 c.open('1','dashboard','_self')
 assert.equal(c.calls[0].target,'_self')
})
test('actual preview watcher ignores rebuilt route objects but detects changed resource params',async()=>{
 const routeWatch=reactive({path:'/de-link/one',params:{uuid:'one',other:['a','b']}})
 const context={exports:{},routeWatch,watch,reloadPage:()=>reloads++}
 let reloads=0
 vm.runInNewContext(compile(fs.readFileSync('src/utils/previewRouteKey.ts','utf8')),context)
 context.stablePreviewParams=context.exports.stablePreviewParams
 const src=fs.readFileSync('src/views/data-visualization/PreviewCanvas.vue','utf8')
 const start=src.indexOf('watch([() => routeWatch.path')
 // Prettier may place the watch arguments on a separate line.
 const watchStart=start>=0?start:src.indexOf('watch(\n  [() => routeWatch.path')
 assert.ok(watchStart>=0)
 const end=src.indexOf('\n\nlet p =',watchStart)
 assert.ok(end>watchStart)
 vm.runInNewContext('this.stop='+src.slice(watchStart,end),context)
 routeWatch.params={other:['a','b'],uuid:'one'}
 await nextTick()
 assert.equal(reloads,0)
 routeWatch.params={uuid:'two',other:['a','b']}
 await nextTick()
 assert.equal(reloads,1)
 routeWatch.params={uuid:'two',other:['b','a']}
 await nextTick()
 assert.equal(reloads,2)
 context.stop()
})
