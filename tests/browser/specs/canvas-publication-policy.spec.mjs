import { test, expect } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const root = fileURLToPath(new URL('../../../core/core-frontend/', import.meta.url))
const require = createRequire(path.join(root, 'package.json'))
const ts = require('typescript')
const read = name => readFileSync(path.join(root, 'src', name), 'utf8')
const compile = source => ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
}).outputText
const policy = compile(read('config/axios/policyRuntime.ts'))
const preserve = compile(read('utils/preserveEditorDraft.ts'))
const service = read('config/axios/service.ts')
const serviceStart = service.indexOf('service.interceptors.response.use(') + 'service.interceptors.response.use('.length
const serviceEnd = service.indexOf('  async (error: AxiosErrorWidthLoading', serviceStart)
const response = compile('const intercept = ' + service.slice(serviceStart, serviceEnd).trim().replace(/,$/, '') + ';')
const canvas = read('utils/canvasUtils.ts')
const publish = compile(canvas.slice(canvas.indexOf('export async function changeCanvasPublishStatus('),
  canvas.indexOf('export async function recoverPublishedCanvas()')))
const origin = 'http://canvas-policy.test'

// Real Chromium DOM, navigation, actual production response-interceptor code,
// policy runtime, draft-preservation code and publication coordinator.
// Only network responses, user identity and canvas store are test fixtures.
const script = `
const opts = JSON.parse(sessionStorage.getItem('fixture-options') || '{}')
const previous = Number(sessionStorage.getItem('loads') || '0')
sessionStorage.setItem('loads', String(previous+1))
const trace = (v) => { const a = JSON.parse(sessionStorage.getItem('trace') || '[]'); a.push(v); sessionStorage.setItem('trace',JSON.stringify(a)) }
let serverRevision = previous && !opts.publicationScope ? '8' : '7'
const publicationVersion = id => localStorage.getItem('publication:'+id) || '2'
let auth = true, editorCurrent = true, dirty = opts.dirty ? 1 : 0, pending = false, flush
const state = {id:'41',type:opts.type || 'dashboard',contentId:'saved-1',status:2}
const wsCache = {get:k=>({'user.uid':'11','user.oid':'21','user.token':'fixture-session'}[k])}
const captureAuthScope = () => () => auth
const preserveExports = {}
const snapshot = {get snapshotCacheTimes(){return dirty},checkpointDraft(){ trace('checkpoint'); pending=!!dirty; return true }}
const flushCanvasDraft = async () => {
  trace('flush-start')
  if(opts.holdDraft) await new Promise(resolve=>flush=resolve)
  if(opts.failDraft) throw Error('fixture disk error')
  if(pending) {
    const db=await new Promise((resolve,reject)=>{
      const r=indexedDB.open('canvas-policy-draft-fixture',1)
      r.onupgradeneeded=()=>r.result.createObjectStore('drafts')
      r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error)
    })
    await new Promise((resolve,reject)=>{
      const tx=db.transaction('drafts','readwrite')
      tx.objectStore('drafts').put('unsaved fixture edit','41')
      tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error)
    })
    db.close(); pending=false
  }
  trace('flush-complete')
}
const getPolicyService = async () => async req => {
 const scopes=req.headers?.['X-DE-Canvas-Publication-Scope']?.split(',')||[]
 if(scopes.includes(localStorage.getItem('deleted-canvas')))throw {httpStatus:404,category:'NOT_FOUND'}
 const deletions=localStorage.getItem('deletions')||'0'
 trace('heartbeat-'+deletions)
 return {data:{revision:serverRevision,broad:serverRevision,catalog:String(Number(serverRevision)+Number(deletions)),deletions,publications:scopes.map(id=>id+':'+publicationVersion(id)).join(',')}}
}
const requireFixture = name => {
 if(name==='@/hooks/web/useCache') return {useCache:()=>({wsCache})}
 if(name==='@/utils/pageReload') return {reloadPage: reason=>{trace('reload-'+reason);window.location.reload()}}
 if(name==='./policyService') return {getPolicyService}
 if(name==='@/utils/preserveEditorDraft') return preserveExports
 if(name==='@/utils/authSessionScope') return {captureAuthScope}
 if(name==='@/utils/canvasDraftCache') return {flushCanvasDraft,hasPendingCanvasDraft:()=>pending}
 if(name==='@/store/modules/data-visualization/snapshot') return {snapshotStoreWithOut:()=>snapshot}
 throw Error('unmocked dependency '+name)
}
;(function(exports,require){${preserve}})(preserveExports,requireFixture)
const policyExports={}
;(function(exports,require){${policy}})(policyExports,requireFixture)
const {beginPublicationRecovery,isCanvasPublicationAck,observePolicyRevision,observeCanvasPublication,policyRuntimeBlocked,revalidateAfterPublication,retainPolicyRuntime}=policyExports
class CanceledError extends Error {}
const axios = {CanceledError}
const AxiosHeaders = {from:h=>({get:k=>h[k]})}
const obsoleteUserRequest=()=>!auth
const isLink=()=>false
const tryHideLoading=()=>{}
const markErrorContractResponse=()=>{}
const executeVersionHandler=()=>{}
const result_code=0
const rejectBusinessResponse=r=>Promise.reject(Error('business '+r.data.code))
${response}
const reply = (url,body={code:0,data:null},revision=serverRevision,extra={}) => intercept({
 config:{method:'post',url,shareRoute:null,headers:{'X-DE-TOKEN':'fixture-session'}},
 headers:{'x-de-data-policy-revision':revision,...extra},status:200,data:body
})
const curDvInfo={value:state}
const dvMainStore={updateDvInfoCall(status){state.status=status;trace('status-'+status)}}
const captureCanvasSave=()=>({isCurrent:()=>editorCurrent})
const isCurrentCanvasRevision=target=>state.id===target.id&&state.contentId===target.contentId
const checkCanvasRevision=()=>({checkHistory:true})
const ElMessage={success:()=>trace('success')}
const t=k=>k
const getCanvasPublishTarget=()=>state
const componentData={value:[]}
const exports={}
const updatePublishStatus=async ()=>{
 trace('publication-start')
 if(opts.heartbeatFirst){serverRevision='8';window.dispatchEvent(new Event('focus'));await new Promise(r=>setTimeout(r,100))}
 if(opts.switchEditor) editorCurrent=false
 if(opts.switchAccount) auth=false
 if(opts.failPublish) return reply('/dataVisualization/updatePublishStatus',{code:70001})
 if(opts.localPublication) localStorage.setItem('publication:'+state.id,String(Number(publicationVersion(state.id))+1))
 return reply('/dataVisualization/updatePublishStatus',{code:0,data:null},serverRevision,(opts.unchanged||opts.localPublication)?{'x-de-canvas-policy-impact':'unchanged'}:{})
}
${publish}
const observer = new MutationObserver(()=>{
 const heading=[...document.querySelectorAll('h2')].find(el=>el.textContent==='权限与会话验证' && el.getClientRects().length)
 if(heading) trace('security-notice')
})
observer.observe(document.body,{subtree:true,childList:true,characterData:true,attributes:true})
const release=retainPolicyRuntime(()=>{trace('clear');document.getElementById('chart').textContent='cleared'},opts.viewer?()=>true:undefined)
if(opts.otherRuntime) retainPolicyRuntime(()=>trace('other-clear'))
observePolicyRevision(serverRevision)
if(opts.publicationScope) void reply('/dataVisualization/findById',{code:0,data:{id:opts.publicationScope}},serverRevision,{'x-de-canvas-publication-revision':opts.publicationScope+':'+publicationVersion(opts.publicationScope),'x-de-data-policy-deletion-revision':localStorage.getItem('deletions')||'0'})
window.fixture={
 scopedPublish:()=>{localStorage.setItem('publication:'+opts.publicationScope,'3');window.dispatchEvent(new Event('focus'))},
 focus:()=>window.dispatchEvent(new Event('focus')),
 publish:async status=>{try{await exports.changeCanvasPublishStatus(status,{...state});trace('publish-return')}catch(e){trace('publish-rejected')}},
 save:()=>reply('/dataVisualization/updateCanvas',{code:0,data:{status:2}}),
 revoke:(version='8')=>{serverRevision=version;window.dispatchEvent(new Event('focus'))},
 blocked:policyRuntimeBlocked,
 oldResponse:()=>reply('/chartData/getData',{code:0,data:{rows:['old']}},'7').then(()=>true,()=>false),
 releaseDraft:()=>flush?.(),
 trace:()=>JSON.parse(sessionStorage.getItem('trace')||'[]'),
 draft:async()=>new Promise((resolve,reject)=>{
   const r=indexedDB.open('canvas-policy-draft-fixture',1)
   r.onupgradeneeded=()=>r.result.createObjectStore('drafts')
   r.onsuccess=()=>{const db=r.result;const q=db.transaction('drafts').objectStore('drafts').get('41');q.onsuccess=()=>{db.close();resolve(q.result)};q.onerror=()=>reject(q.error)}
 })
}
document.getElementById('publish').onclick=()=>window.fixture.publish(opts.status ?? 1)
document.getElementById('save').onclick=()=>window.fixture.save()
document.getElementById('ready').textContent='ready '+(previous+1)
if(previous && opts.deniedAfterReload)document.getElementById('chart').textContent='access denied'
`

async function open(page, opts = {}) {
  await page.route(origin+'/**', route=>route.request().url().endsWith('/fixture.js')
    ? route.fulfill({contentType:'application/javascript; charset=utf-8',body:script})
    : route.fulfill({contentType:'text/html; charset=utf-8',body:'<!doctype html><html><body><main id="app"><p id="ready"></p><p id="chart">authorized data</p><button id="save">保存</button><button id="publish">发布</button></main><script src="/fixture.js"></script></body></html>'}))
  await page.addInitScript(o=>{sessionStorage.setItem('fixture-options',JSON.stringify(o))},opts)
  await page.goto(origin+(opts.route || (opts.type==='dataV'?'#/dvCanvas?dvId=41':'#/dashboard?resourceId=41')))
  await expect(page.locator('#ready')).toHaveText('ready 1')
}
const trace = page=>page.evaluate(()=>window.fixture.trace())
for (const opts of [{},{heartbeatFirst:true},{type:'dataV',heartbeatFirst:true},{status:0,heartbeatFirst:true}]) {
  test('publication automatically recovers '+JSON.stringify(opts),async({page})=>{
    await open(page,opts)
    await page.getByRole('button',{name:'保存',exact:true}).click()
    await expect(page.locator('#chart')).toBeVisible()
    await page.getByRole('button',{name:'发布',exact:true}).click()
    await expect(page.locator('#ready')).toHaveText('ready 2')
    await expect(page.locator('#chart')).toBeVisible()
    await expect(page.getByRole('heading',{name:'权限与会话验证'})).toHaveCount(0)
    const events=await trace(page)
    expect(events).not.toContain('security-notice')
    expect(events).toContain('success')
    expect(events).toContain('status-'+(opts.status??1))
    expect(events).toContain('flush-complete')
    expect(events.indexOf('clear')).toBeLessThan(events.lastIndexOf('flush-complete'))
  })
}
test('dirty draft is persisted before reload, stale data is hidden meanwhile',async({page})=>{
  await open(page,{dirty:true,holdDraft:true})
  await page.getByRole('button',{name:'发布',exact:true}).click()
  await expect(page.getByRole('heading',{name:'正在同步发布结果'})).toBeVisible()
  await expect(page.getByRole('heading',{name:'权限与会话验证'})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'保存草稿并重新验证'})).toBeHidden()
  await expect(page.locator('#chart')).toBeHidden()
  expect(await page.evaluate(()=>window.fixture.oldResponse())).toBe(false)
  await expect.poll(()=>trace(page)).toContain('flush-start')
  await page.evaluate(()=>window.fixture.releaseDraft())
  await expect(page.locator('#ready')).toHaveText('ready 2')
  expect(await page.evaluate(()=>window.fixture.draft())).toBe('unsaved fixture edit')
})
test('draft write failure retains protection and does not reload',async({page})=>{
  await open(page,{dirty:true,failDraft:true})
  await page.getByRole('button',{name:'发布',exact:true}).click()
  await expect(page.getByText('报表已发布或取消发布。请确认草稿保存成功后重新验证。')).toBeVisible()
  await expect(page.locator('#chart')).toBeHidden()
  expect(await page.evaluate(()=>sessionStorage.getItem('loads'))).toBe('1')
})
test('real permission change without publication remains blocked',async({page})=>{
  await open(page)
  await page.evaluate(()=>window.fixture.revoke())
  await expect(page.getByRole('heading',{name:'权限与会话验证'})).toBeVisible()
  await expect(page.locator('#chart')).toBeHidden()
  expect(await page.evaluate(()=>window.fixture.oldResponse())).toBe(false)
  expect(await page.evaluate(()=>sessionStorage.getItem('loads'))).toBe('1')
})
for(const opts of [{failPublish:true},{switchEditor:true},{switchAccount:true}]){
 test('no automatic reload for obsolete or failed publication '+JSON.stringify(opts),async({page})=>{
  await open(page,opts)
  await page.getByRole('button',{name:'发布',exact:true}).click()
  await expect.poll(()=>trace(page)).toContain(opts.failPublish||opts.switchAccount?'publish-rejected':'publish-return')
  expect(await page.evaluate(()=>sessionStorage.getItem('loads'))).toBe('1')
  expect(await trace(page)).not.toContain('success')
 })
}

test('unchanged publication does not clear or reload either the editor or an older report URL',async({page,context})=>{
  const viewer=await context.newPage()
  await open(viewer,{viewer:true,route:'#/preview?dvId=42'})
  await open(page,{unchanged:true})
  for(let i=0;i<3;i++){
    await page.getByRole('button',{name:'保存',exact:true}).click()
    await page.getByRole('button',{name:'发布',exact:true}).click()
    await expect.poll(async()=>(await trace(page)).filter(v=>v==='publish-return').length).toBe(i+1)
    // The mocked server's committed security generation is unchanged.
    await viewer.evaluate(()=>window.fixture.revoke('7'))
    await expect(viewer.locator('#chart')).toHaveText('authorized data')
  }
  for(const p of [page,viewer]){
    await expect(p.locator('#ready')).toHaveText('ready 1')
    await expect(p.locator('#chart')).toHaveText('authorized data')
    expect(await trace(p)).not.toContain('clear')
    expect(await trace(p)).not.toContain('security-notice')
  }
})

for(const route of ['#/preview?dvId=41','#/panel/index?dvId=41','#/screen/index?dvId=41','#/panel/mobile?dvId=41','#/de-link/fixture']){
 test('old read-only link reauthorizes exactly the same URL '+route,async({page})=>{
   await open(page,{viewer:true,route})
   const url=page.url()
   await page.evaluate(()=>window.fixture.revoke())
   await expect(page.locator('#ready')).toHaveText('ready 2')
   expect(page.url()).toBe(url)
   const events=await trace(page)
   expect(events).toContain('clear')
   expect(events).not.toContain('security-notice')
   await expect(page.locator('#chart')).toHaveText('authorized data')
 })
}

test('fresh viewer load after policy change cannot retain a previously authorized chart',async({page})=>{
  await open(page,{viewer:true,route:'#/preview?dvId=41',deniedAfterReload:true})
  await page.evaluate(()=>window.fixture.revoke())
  await expect(page.locator('#ready')).toHaveText('ready 2')
  await expect(page.locator('#chart')).toHaveText('access denied')
  expect(await page.evaluate(()=>window.fixture.oldResponse())).toBe(false)
})

for(const opts of [
 {viewer:true,route:'#/preview?dvId=41&editPreview=true'},
 {viewer:true,route:'#/panel/index?dvId=41',otherRuntime:true},
 {viewer:true,route:'#/preview?dvId=41',openDialog:true},
 {viewer:true,route:'#/preview?dvId=41',repeatMarker:true}
]){
 test('no automatic navigation when preview recovery is unsafe '+JSON.stringify(opts),async({page})=>{
  await open(page,opts)
  if(opts.openDialog) await page.evaluate(()=>{
    const dialog=document.createElement('div')
    dialog.setAttribute('role','dialog');dialog.textContent='unsent configuration'
    document.body.append(dialog)
  })
  if(opts.repeatMarker) await page.evaluate(()=>{
    sessionStorage.setItem('de-policy-preview-recovery',JSON.stringify(['#/preview','41','11','21','8']))
  })
  await page.evaluate(()=>window.fixture.revoke())
  await expect(page.getByRole('heading',{name:'权限与会话验证'})).toBeVisible()
  await expect(page.locator('#chart')).toBeHidden()
  expect(await page.evaluate(()=>sessionStorage.getItem('loads'))).toBe('1')
 })
}

test('a scoped publication refreshes only the older link of that report, without changing global security',async({page,context})=>{
  const other=await context.newPage()
  await open(page,{viewer:true,publicationScope:'41',route:'#/preview?dvId=41'})
  await open(other,{viewer:true,publicationScope:'42',route:'#/preview?dvId=42'})
  await page.evaluate(()=>window.fixture.scopedPublish())
  await expect(page.locator('#ready')).toHaveText('ready 2')
  await other.evaluate(()=>window.fixture.focus())
  await expect(other.locator('#ready')).toHaveText('ready 1')
  await expect(other.locator('#chart')).toHaveText('authorized data')
  expect(await trace(other)).not.toContain('clear')
  expect(await trace(page)).not.toContain('security-notice')
})

test('ten changed local publications keep the editor and unrelated link active',async({page,context})=>{
  const other=await context.newPage()
  const own=await context.newPage()
  await open(page,{localPublication:true})
  await open(other,{viewer:true,publicationScope:'42',route:'#/preview?dvId=42'})
  await open(own,{viewer:true,publicationScope:'41',route:'#/preview?dvId=41'})
  for(let i=0;i<10;i++){
    await page.getByRole('button',{name:'保存',exact:true}).click()
    await page.getByRole('button',{name:'发布',exact:true}).click()
    await expect.poll(async()=>(await trace(page)).filter(v=>v==='publish-return').length).toBe(i+1)
    await other.evaluate(()=>window.fixture.focus())
    await expect(other.locator('#ready')).toHaveText('ready 1')
    await expect(other.locator('#chart')).toHaveText('authorized data')
  }
  await own.evaluate(()=>window.fixture.focus())
  await expect(own.locator('#ready')).toHaveText('ready 2')
  await expect(page.locator('#ready')).toHaveText('ready 1')
  expect(await trace(other)).not.toContain('clear')
  expect(await trace(page)).not.toContain('security-notice')
})

test('isolated deletion denies the old report without reloading an unrelated authorized preview',async({page,context})=>{
  const other=await context.newPage()
  await open(page,{viewer:true,publicationScope:'41',route:'#/panel/index?dvId=41'})
  await open(other,{viewer:true,publicationScope:'42',route:'#/panel/index?dvId=42'})
  await expect.poll(()=>trace(page)).toContain('heartbeat-0')
  await expect.poll(()=>trace(other)).toContain('heartbeat-0')
  await page.evaluate(()=>{
    localStorage.setItem('deleted-canvas','41')
    localStorage.setItem('deletions','1')
    window.fixture.focus()
  })
  await expect(page.locator('#chart')).toBeHidden()
  await expect(page.getByRole('heading',{name:'权限与会话验证'})).toBeVisible()
  await other.evaluate(()=>window.fixture.focus())
  await expect.poll(()=>trace(other)).toContain('heartbeat-1')
  await expect(other.locator('#ready')).toHaveText('ready 1')
  await expect(other.locator('#chart')).toHaveText('authorized data')
  expect(await trace(other)).not.toContain('clear')
})
