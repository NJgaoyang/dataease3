const {test}=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const vm=require('node:vm')
const ts=require('typescript')
const path=require('node:path')
const root=path.resolve(__dirname,'../..')
const read=p=>fs.readFileSync(path.resolve(root,p),'utf8')
const parse=p=>ts.createSourceFile(p,read(p),ts.ScriptTarget.Latest,true)

test('real frontend legacy editor style adaptation matches the narrowly allowed backend defaults',async()=>{
 const {merge}=await import('lodash-es')
 const chart=parse('src/views/chart/components/editor/util/chart.ts')
 const values={}
 for(const st of chart.statements)if(ts.isVariableStatement(st))for(const d of st.declarationList.declarations){
  const k=d.name.getText(chart)
  if(['DEFAULT_COLOR_CASE_LIGHT','DEFAULT_COLOR_CASE_DARK','SENIOR_STYLE_SETTING_LIGHT','formatterItem'].includes(k))values[k]=vm.runInNewContext('('+d.initializer.getText(chart)+')',{isEnLocal:false})
 }
 const live=parse('../../tests/browser/canvas-publication-live.mjs')
 let fixture
 function visit(node){
  if(ts.isVariableDeclaration(node)&&node.name.getText(live)==='style'&&ts.isCallExpression(node.initializer))fixture=JSON.parse(vm.runInNewContext(node.initializer.getText(live)))
  ts.forEachChild(node,visit)
 }
 visit(live)
 assert.ok(fixture)
 const after=JSON.parse(JSON.stringify(fixture))
 const canvas=parse('src/utils/canvasUtils.ts')
 const history=canvas.statements.find(n=>ts.isFunctionDeclaration(n)&&n.name?.getText(canvas)==='historyAdaptor').getText(canvas).replace(/^export /,'')
 const store=parse('src/store/modules/data-visualization/dvMain.ts')
 let method
 function walk(node){
  if(ts.isMethodDeclaration(node)&&node.name.getText(store)==='setCanvasStyle')method=node.getText(store)
  ts.forEachChild(node,walk)
 }
 walk(store)
 assert.ok(method)
 const context={...values,deepCopy:x=>JSON.parse(JSON.stringify(x)),merge,clearCanvasLinkageFilters:()=>{},clearCanvasViewLinkageFilters:()=>{},wsCache:{get:()=> 'current'},historyItemAdaptor:()=>{},after}
 vm.runInNewContext(ts.transpileModule(history+'\nhistoryAdaptor(after,[],{}, {dvType:"dashboard"},3);\n({'+method+'}).setCanvasStyle(after);',{compilerOptions:{target:ts.ScriptTarget.ES2022}}).outputText,context)
 const java=read('../core-backend/src/main/java/io/dataease/visualization/manage/PublicationStyleCompatibility.java')
 const defaults=JSON.parse(java.match(/JSON\.readTree\("""([\s\S]*?)"""\)/)[1]).light
 // Mirror only the Java missing-default normalization; Java tests separately
 // execute the actual comparator and check material/unknown property rejection.
 function fill(o,d){
  for(const [k,v] of Object.entries(d)){
   if(!Object.hasOwn(o,k))o[k]=JSON.parse(JSON.stringify(v))
   else if(o[k]&&v&&typeof o[k]==='object'&&typeof v==='object'&&!Array.isArray(o[k])&&!Array.isArray(v))fill(o[k],v)
  }
 }
 fill(fixture,defaults)
 fill(after,defaults)
 for(const k of ['width','height','scale','scaleWidth','scaleHeight','tScale','tScaleWidth','tScaleHeight']){delete fixture[k];delete after[k]}
 assert.deepEqual(JSON.parse(JSON.stringify(after)),fixture)
})
