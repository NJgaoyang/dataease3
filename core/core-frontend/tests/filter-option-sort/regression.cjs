const {test}=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const vm=require('node:vm')
const ts=require('typescript')
const {parse,compileScript,compileTemplate}=require('@vue/compiler-sfc')
const compile=source=>ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2020,module:ts.ModuleKind.CommonJS}}).outputText
const context={exports:{}}
vm.runInNewContext(compile(fs.readFileSync('src/custom-component/v-query/option-sort.ts','utf8')),context)
const {getOptionOrder,sortOptions}=context.exports
const order=(values,config)=>Array.from(sortOptions(values,config,x=>x,x=>x==='_empty_$'))
test('legacy source order and explicit dataset direction are preserved',()=>{
 assert.equal(getOptionOrder({optionValueSource:0,sort:'asc'}),'default')
 assert.equal(getOptionOrder({optionValueSource:2,sort:'asc'}),'default')
 assert.equal(getOptionOrder({displayType:'9'}),'asc')
 assert.equal(getOptionOrder({optionValueSource:1,sort:'desc'}),'desc')
 const values=['10','2','1']
 assert.deepEqual(order(values,{optionValueSource:2}),values)
 assert.deepEqual(order(values,{optionValueSource:1,sort:'desc',sortId:'rank',displayId:'name'}),values)
})
test('exact numeric sort avoids long identifier precision loss and retains empty sentinel',()=>{
 const values=['9007199254740993','10','-2.1','9007199254740992','2','-2.01','_empty_$']
 assert.deepEqual(order(values,{optionValueSource:0,optionOrder:'asc'}),
  ['_empty_$','-2.1','-2.01','2','10','9007199254740992','9007199254740993'])
 assert.deepEqual(order(values,{optionValueSource:2,optionOrder:'desc'}),
  ['_empty_$','9007199254740993','9007199254740992','10','2','-2.01','-2.1'])
 assert.deepEqual(values,['9007199254740993','10','-2.1','9007199254740992','2','-2.01','_empty_$'])
})
test('month text and unpadded month numbers use natural chronological order',()=>{
 assert.deepEqual(order(['2025-12','2026-2','2026-10','2026-1'],{optionValueSource:0,optionOrder:'desc'}),
  ['2026-10','2026-2','2026-1','2025-12'])
})
test('custom ranks reorder authorized candidates only and keep unranked values stable',()=>{
 assert.deepEqual(order(['B','A','D','C'],{optionValueSource:0,optionOrder:'customSort',sortList:['missing','C','A']}),
  ['C','A','B','D'])
})
test('actual tree mapping sorts each sibling level without changing ids or moving nodes',()=>{
 const source=parse(fs.readFileSync('src/custom-component/v-query/Tree.vue','utf8')).descriptor.scriptSetup.content
 const ast=ts.createSourceFile('tree.ts',source,ts.ScriptTarget.Latest,true)
 const dfs=ast.statements.find(node=>ts.isVariableStatement(node)&&node.declarationList.declarations.some(d=>d.name.getText(ast)==='dfs'))
 assert.ok(dfs)
 const runtime={sortOptions,config:{value:{displayType:'9',optionOrder:'desc'}}}
 vm.runInNewContext(compile(dfs.getText(ast))+'\nthis.mapTree=dfs',runtime)
 const rows=[{id:'a',text:'A',children:[{id:'a2',text:'2'},{id:'a10',text:'10'}]},
 {id:'b',text:'B',children:[{id:'b1',text:'1'}]}]
 const result=runtime.mapTree(rows)
 assert.deepEqual(Array.from(result,x=>x.id),['b','a'])
 assert.deepEqual(Array.from(result[1].children,x=>x.id),['a10','a2'])
 assert.equal(result[1].value,'a')
 runtime.config.value.optionOrder='customSort';runtime.config.value.sortList=['A','2','B','10']
 const custom=runtime.mapTree(rows)
 assert.deepEqual(Array.from(custom,x=>x.id),['a','b'])
 assert.deepEqual(Array.from(custom[0].children,x=>x.id),['a2','a10'])
 assert.deepEqual(rows.map(x=>x.id),['a','b'])
})
test('filter config, draggable editor and all rendering components compile',()=>{
 for(const file of ['QueryConditionConfiguration','CustomSortFilter','Select','Tree','Component']){
  const filename='src/custom-component/v-query/'+file+'.vue'
  const parsed=parse(fs.readFileSync(filename,'utf8'),{filename})
  assert.equal(parsed.errors.length,0)
  const script=compileScript(parsed.descriptor,{id:file})
  const tpl=compileTemplate({source:parsed.descriptor.template.content,id:file,filename,compilerOptions:{bindingMetadata:script.bindings}})
  assert.equal(tpl.errors.length,0,JSON.stringify(tpl.errors))
 }
})
