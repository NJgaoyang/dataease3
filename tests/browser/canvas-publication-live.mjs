import { chromium } from '@playwright/test'
import fs from 'node:fs'
import crypto from 'node:crypto'
import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'

const input=JSON.parse(fs.readFileSync(0,'utf8'))
const base=input.base || 'http://127.0.0.1:8100'
if(new URL(base).hostname!=='127.0.0.1') throw Error('Local test environment required')
const prefix='__DE_PUBLISH_TEST_'+crypto.randomBytes(5).toString('hex')
const created=[]
let browser,context,token,stage='setup',passed=0,failed=0
const timeline=[]
const outcomes=[]
const reportPath=fileURLToPath(new URL('./output/publication-live-last.json',import.meta.url))
const record=(event,details={})=>timeline.push({at:new Date().toISOString(),stage,event,...details})
const decimal=value=>typeof value==='string'&&/^[0-9]+$/.test(value)?value:null
const scopes=value=>typeof value==='string'&&/^[0-9:,]*$/.test(value)?value:null
const versionSummary=data=>({revision:decimal(data?.revision),broad:decimal(data?.broad),publications:scopes(data?.publications)})

const ok=(name)=>{passed++;outcomes.push({status:'pass',name});console.log('PASS',name)}
const assertOk=(condition,name)=>{assert.ok(condition,name);ok(name)}
const api=async(path,body,headers={})=>{
 const r=await fetch(base+'/de2api/'+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',...(token?{'X-DE-TOKEN':token}:{}),...headers},...(body===undefined?{}:{body:JSON.stringify(body)}),redirect:'error',signal:AbortSignal.timeout(30000)})
 const j=await r.json()
 if(r.status!==200||j.code!==0)throw Error(path+' HTTP='+r.status+' code='+j.code)
 return {data:j.data,headers:r.headers}
}
const rev=()=>crypto.randomUUID().replaceAll('-','')
const read=async(id,table='core')=>(await api('dataVisualization/findById',{id,busiFlag:'dashboard',resourceTable:table,source:'main'})).data
const publish=async(id,name,contentId)=>api('dataVisualization/updatePublishStatus',{id,type:'dashboard',name,status:1,mobileLayout:false,checkHistory:true,expectedContentId:contentId,activeViewIds:[]})
const newFixture=async(suffix,style)=>{
 const name=prefix+'_'+suffix,contentId=rev()
 const {data:id}=await api('dataVisualization/saveCanvas',{name,pid:0,type:'dashboard',nodeType:'leaf',componentData:'[]',canvasStyleData:style,canvasViewInfo:{},contentId,checkHistory:true,expectedContentId:null,mobileLayout:false})
 assert.ok(typeof id==='string' && /^[1-9][0-9]{0,18}$/.test(id),'Expected exact string resource ID')
 created.push({id:String(id),name})
 console.log('CREATED',id)
 await publish(String(id),name,contentId)
 return {id:String(id),name}
}
const pages=[]
const makePage=async(label)=>{
 const page=await context.newPage()
 const state={errors:0,navigations:0,documents:0}
 page.on('pageerror',()=>{state.errors++;record('pageerror',{page:label})})
 page.on('framenavigated',f=>{if(f===page.mainFrame()){state.navigations++;record('navigation',{page:label,count:state.navigations})}})
 page.on('request',r=>{
  if(r.isNavigationRequest()&&r.resourceType()==='document'){
   try{if(r.frame()===page.mainFrame()){state.documents++;record('document-request',{page:label,count:state.documents})}}catch{}
  }
 })
 page.on('console',message=>{
  const text=message.text()
  if(text.startsWith('[DataEase policy] verification blocked:'))record('policy-blocked',{page:label,reason:text.slice(0,160)})
 })
 page.on('response',async r=>{
  try{
   const path=new URL(r.url()).pathname.replace(/^.*\/de2api\//,'')
   if(!['community/query-policy/revision','community/query-policy/scoped-revision','community/query-policy/bootstrap','dataVisualization/findById','dataVisualization/updateCanvas','dataVisualization/updatePublishStatus'].includes(path))return
   const h=r.headers(), req=r.request().headers()
   const event={page:label,path,http:r.status(),protocol:decimal(req['x-de-canvas-policy-protocol']),requestedScope:scopes(req['x-de-canvas-publication-scope']),security:decimal(h['x-de-data-policy-revision']),publication:scopes(h['x-de-canvas-publication-revision']),impact:h['x-de-canvas-policy-impact']==='unchanged'?'unchanged':null}
   if(path.startsWith('community/query-policy/')){
    const body=await r.json()
    Object.assign(event,versionSummary(body.data),{code:typeof body.code==='number'?body.code:null})
   }
   record('response',event)
  }catch{}
 })
 pages.push({page,state})
 return {page,state}
}
const login=async(page)=>{
 await page.goto(base+'/#/login',{waitUntil:'domcontentloaded'})
 const form=page.locator('.login-form')
 await form.locator('input[type=password]').waitFor({state:'visible',timeout:30000})
 await form.locator('input[type=text]:visible').first().fill(input.account)
 await form.locator('input[type=password]').fill(input.password)
 const [r]=await Promise.all([page.waitForResponse(r=>r.url().includes('/login/localLogin'),{timeout:30000}),form.locator('button.submit').click()])
 const data=await r.json()
 assert.equal(data.code,0,'login rejected')
 token=data.data.token
 assert.ok(token,'login token missing')
 await page.locator('.header-flex').waitFor({state:'visible',timeout:30000})
 await page.locator('.header-flex').getByText(/^(仪表板|Dashboard|Dashboards)$/i).first().waitFor({state:'visible',timeout:30000})
}
const noCover=async(page)=>{
 assert.equal(await page.getByRole('heading',{name:'权限与会话验证',exact:true}).count(),0,'policy cover')
 assert.equal(await page.locator('.canvas-load-error:visible').count(),0,'canvas load error')
}
const openViewer=async(page,fixture)=>{
 const p=page.waitForResponse(r=>r.url().endsWith('/dataVisualization/findById') && String(r.request().postDataJSON()?.id)===fixture.id,{timeout:30000})
 await page.goto(base+'/#/panel/index?dvId='+fixture.id,{waitUntil:'domcontentloaded'})
 const r=await p
 assert.equal((await r.json()).code,0,'viewer API failed')
 await page.locator('.preview-head .canvas-name').filter({hasText:fixture.name}).waitFor({state:'visible',timeout:30000})
 await noCover(page)
}
try{
 stage='login'
 browser=await chromium.launch({headless:true})
 context=await browser.newContext({viewport:{width:1440,height:900},locale:'zh-CN'})
 const editor=await makePage('editor-A')
 await login(editor.page);ok('real browser login and menu ready')
 stage='default-style'
 // Synthetic light-style dashboard: no production components, data sources or material references.
 const style=JSON.stringify({width:1920,height:1080,dvType:'dashboard',themeId:'10001',scale:60,scaleWidth:60,scaleHeight:60,tScale:1,tScaleWidth:1,tScaleHeight:1,screenAdaptor:'widthFirst',dashboardAdaptor:'keepHeightAndWidth',fontFamily:'PingFang',fontSize:14,color:'#000000',backgroundColor:'#f5f6f7',backgroundColorSelect:true,backgroundImageEnable:false,backgroundType:'backgroundColor',background:'',openCommonStyle:false,popupAvailable:true,popupButtonAvailable:true,dashboard:{gap:'yes',gapSize:5,gapMode:'middle',showGrid:false,matrixBase:4,resultMode:'all',resultCount:1000,themeColor:'light',mobileSetting:{customSetting:false,imageUrl:null,backgroundType:'image',color:'#000'}},component:{chartTitle:{},chartColor:{},chartCommonStyle:{},filterStyle:{},tabStyle:{},seniorStyleSetting:{},formatterItem:{}}})
 stage='create'
 const a=await newFixture('A',style),b=await newFixture('B',style)
 ok('two isolated published fixtures')
 stage='menu-protocol'
 const bootstrap=(await api('community/query-policy/bootstrap')).data
 const legacy=(await api('community/query-policy/scoped-revision',[])).data
 const modern=(await api('community/query-policy/scoped-revision',[],{'X-DE-Canvas-Policy-Protocol':'2'})).data
 assertOk(bootstrap.broad===legacy.broad&&bootstrap.broad===modern.broad,'menu versions consistent after actual publications')
 stage='open editor'
 await editor.page.goto(base+'/#/dashboard?resourceId='+a.id,{waitUntil:'domcontentloaded'})
 const button=editor.page.getByRole('button',{name:'发布',exact:true})
 await button.waitFor({state:'visible',timeout:30000})
 await noCover(editor.page);ok('actual editor visible')
 stage='viewers'
 const own=await makePage('viewer-A'),other=await makePage('viewer-B')
 await openViewer(own.page,a);ok('same report old URL opens')
 await openViewer(other.page,b);ok('unrelated report opens')
 const currentVersions=async()=>versionSummary((await api('community/query-policy/revision',undefined,{'X-DE-Canvas-Policy-Protocol':'2','X-DE-Canvas-Publication-Scope':a.id+','+b.id})).data)
 const otherBaseline=await other.page.evaluate(()=>performance.timeOrigin)
 const initialDocuments=other.state.documents
 const initialVersions=await currentVersions()
 record('baseline',{versions:initialVersions})
 const ensureOther=async(name)=>{
  await noCover(other.page)
  await other.page.locator('.preview-head .canvas-name').filter({hasText:b.name}).waitFor({state:'visible',timeout:10000})
  const current=await other.page.evaluate(()=>performance.timeOrigin)
  assert.equal(current,otherBaseline,name+' document changed')
  assert.equal(other.state.documents,initialDocuments,name+' document navigation')
 }
 stage='repeat publish'
 for(let i=0;i<10;i++){
  const r=editor.page.waitForResponse(r=>r.url().endsWith('/dataVisualization/updatePublishStatus'),{timeout:30000})
  const s=editor.page.waitForResponse(r=>r.url().endsWith('/dataVisualization/updateCanvas'),{timeout:30000})
  const [saveResponse,publishResponse]=await Promise.all([s,r,button.click({timeout:15000})])
  assert.equal((await saveResponse.json()).code,0,'save failed')
  assert.equal((await publishResponse.json()).code,0,'publish failed')
  await button.waitFor({state:'visible',timeout:30000})
  await noCover(editor.page);await noCover(other.page)
  await other.page.locator('.preview-head .canvas-name').filter({hasText:b.name}).waitFor({state:'visible',timeout:10000})
  record('repeat-result',{iteration:i+1,versions:await currentVersions(),impact:publishResponse.headers()['x-de-canvas-policy-impact']==='unchanged'?'unchanged':'broad-or-unknown'})
  await ensureOther('repeat '+(i+1))
  ok('real UI save/publish '+(i+1))
 }
 stage='changed publication'
 const beforeSave=await currentVersions()
 record('before-save',{versions:beforeSave})
 const draft=await read(a.id,'snapshot')
 const next=JSON.parse(draft.canvasStyleData);next.width=Number(next.width||1920)+1
 const contentId=rev()
 await api('dataVisualization/updateCanvas',{id:a.id,name:a.name,pid:0,type:'dashboard',nodeType:'leaf',componentData:draft.componentData,canvasStyleData:JSON.stringify(next),canvasViewInfo:draft.canvasViewInfo||{},contentId,checkHistory:true,expectedContentId:draft.contentId,mobileLayout:false})
 const afterSave=await currentVersions()
 record('after-save',{versions:afterSave})
 const ack=await publish(a.id,a.name,contentId)
 const afterPublish=await currentVersions()
 record('after-publish',{versions:afterPublish})
 assertOk(ack.headers.get('x-de-canvas-policy-impact')==='unchanged','changed layout uses local publication')
 await other.page.bringToFront()
 await other.page.waitForTimeout(12000)
 await noCover(other.page)
 await other.page.locator('.preview-head .canvas-name').filter({hasText:b.name}).waitFor({state:'visible',timeout:10000})
 assertOk(beforeSave.revision===afterSave.revision&&afterSave.revision===afterPublish.revision&&beforeSave.broad===afterPublish.broad,'layout save and publish preserve global security versions')
 const publicationOf=(versions,id)=>versions.publications?.split(',').find(item=>item.startsWith(id+':'))
 assertOk(publicationOf(beforeSave,b.id)===publicationOf(afterPublish,b.id)&&!!publicationOf(afterPublish,b.id),'unrelated report publication revision unchanged')
 await ensureOther('changed publication')
 ok('unrelated page stays mounted across heartbeat')
 stage='cold navigation'
 await own.page.reload({waitUntil:'domcontentloaded'})
 await own.page.locator('.preview-head .canvas-name').filter({hasText:a.name}).waitFor({state:'visible',timeout:30000})
 await noCover(own.page);ok('reopened published link visible')
 const fresh=await makePage('cold-navigation')
 await fresh.page.goto(base+'/#/workbranch/index',{waitUntil:'domcontentloaded'})
 await fresh.page.locator('.header-flex').waitFor({state:'visible',timeout:30000})
 await fresh.page.locator('.header-flex').getByText(/^(仪表板|Dashboard|Dashboards)$/i).first().waitFor({state:'visible',timeout:30000})
 ok('cold menu navigation after publication')
 assertOk(pages.every(p=>p.state.errors===0),'no uncaught browser errors')
}catch(e){
 failed++
 const message=String(e.message).split('\n')[0].slice(0,250)
 outcomes.push({status:'fail',stage,message})
 record('failure',{message})
 console.log('FAIL stage='+stage+' '+message)
}
finally{
 await browser?.close().catch(()=>{})
 for(const f of created.reverse()){
  try{
   const current=await read(f.id,'snapshot')
   assert.equal(current.name,f.name,'Fixture identity mismatch; refusing cleanup')
   await api('dataVisualization/deleteLogic',{id:f.id,busiFlag:'dashboard'})
   console.log('CLEANED',f.id)
  }
  catch{failed++;console.log('CLEANUP FAILED',f.id)}
 }
 if(token)try{await api('logout')}catch{}
 try{
  fs.mkdirSync(fileURLToPath(new URL('./output/',import.meta.url)),{recursive:true})
  fs.writeFileSync(reportPath,JSON.stringify({passed,failed,stage,outcomes,timeline},null,2),{mode:0o600})
  console.log('REPORT '+reportPath)
 }catch{failed++;console.log('REPORT WRITE FAILED')}
 console.log('SUMMARY passed='+passed+' failed='+failed)
 process.exitCode=failed?1:0
}
