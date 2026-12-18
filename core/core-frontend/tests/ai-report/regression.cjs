const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const vm = require('node:vm')

const source = fs.readFileSync(path.resolve(__dirname, '../../src/views/ai-report/reportDraft.ts'), 'utf8')
const code = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true }
}).outputText

const load = (options = {}) => {
  const seen = []
  const defaults = { customAttr: { base: true, basicStyle: { colors: ['#000000'], innerRadius: 10 }, misc: { pieInnerRadius: 0 }, indicator: {}, indicatorName: {} }, customStyle: { text: { show: false } }, senior: {} }
  const canvas = { dashboard: { gap: 'yes' }, component: {} }
  const exports = {}
  const imports = {
    '@/views/chart/components/editor/util/chart': { BASE_VIEW_CONFIG: defaults, getViewConfig: type => type === options.menuMissing ? null : {value:type,icon:type,render:type==='indicator'?'custom':'antv'} },
    '@/views/chart/components/editor/util/dataVisualization': { DEFAULT_CANVAS_STYLE_DATA_LIGHT: canvas, DEFAULT_CANVAS_STYLE_DATA_DARK: {themeId:'10002'}, DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK: {themeId:'10002', dataVActualSizeVersion:1, width:1920,height:1080} },
    '@/views/chart/components/js/panel': {
      getChartView(render, type) {
        if (type === 'bad' || type === options.rendererMissing) return undefined
        seen.push([render, type])
        return {
          name: type,
          render,
          properties: options.editable === false ? [] : ['title-selector'],
          axis: type === 'indicator' ? ['yAxis'] : type === 'table-info' ? ['xAxis'] : ['xAxis','yAxis'],
          axisConfig: { xAxis: { type: 'd' }, yAxis: { type: options.metricRole || 'q', limit: options.metricLimit } },
          drawChart: options.drawable === false ? undefined : () => {},
          setupDefaultOptions: view => {
            view.customAttr.chart = type
            if (options.missingStyle) delete view.customAttr.basicStyle.colors
            return view
          }
        }
      }
    },
    'lodash-es': { cloneDeep: structuredClone }
  }
  vm.runInNewContext(code, { exports, require: name => imports[name] })
  return { appearance: exports.reportAppearance, requirePlan: exports.requireNativeReportPlan, defaults, seen }
}

test('only native appearance defaults are sent, not model resource IDs, filters or axes', () => {
  const { appearance, defaults, seen } = load()
  const result = appearance({
    name: 'sales',
    charts: [
      { type: 'indicator', title: 'sum', dimensions: [], metrics: [{ fieldId: '1328420982603517952', aggregation: 'sum' }] },
      { type: 'bar', title: 'regions', dimensions: ['123'], metrics: [{ fieldId: '456', aggregation: 'sum' }] }
    ]
  })
  assert.deepEqual(seen, [['custom','indicator'],['antv','bar']])
  assert.equal(result.appearances.length, 2)
  assert.equal(result.appearances[0].customAttr.chart, 'indicator')
  assert.equal(result.appearances[1].customAttr.chart, 'bar')
  assert.equal(JSON.parse(result.canvasStyleData).dvType, 'dashboard')
  assert.deepEqual(Object.keys(result.appearances[0]), ['customAttr','customStyle','senior','nativeType','nativeRender'])
  assert.ok(!JSON.stringify(result).includes('1328420982603517952'))
  assert.equal(defaults.customAttr.chart, undefined)
})

test('rejects empty, oversized and unregistered chart plans', () => {
  const { appearance } = load()
  assert.throws(() => appearance({ charts: [] }), /invalid plan/)
  const bar = {type:'bar',title:'sales',dimensions:['1'],metrics:[{fieldId:'2',aggregation:'sum'}]}
  assert.equal(appearance({ charts: Array(24).fill(bar) }).appearances.length, 24)
  assert.throws(() => appearance({ charts: Array(25).fill(bar) }), /invalid plan/)
  assert.throws(() => appearance({ charts: [{type:'bad'}] }), /chart unavailable/)
})

test('rejects a missing native editor entry, missing renderer or incompatible native axis before saving', () => {
  const plan = {charts: [{type: 'bar', title: '销售', dimensions: ['1'], metrics: [{fieldId:'2'}, {fieldId:'3'}]}]}
  assert.throws(() => load({menuMissing:'bar'}).requirePlan(plan), /chart unavailable/)
  assert.throws(() => load({rendererMissing:'bar'}).appearance(plan), /chart unavailable/)
  assert.throws(() => load({metricLimit:1}).appearance(plan), /chart unavailable/)
  assert.throws(() => load({metricRole:'d'}).appearance(plan), /chart unavailable/)
  assert.throws(() => load({editable:false}).appearance(plan), /chart unavailable/)
  assert.throws(() => load({drawable:false}).appearance(plan), /chart unavailable/)
  assert.throws(() => load({missingStyle:true}).appearance(plan), /chart unavailable/)
  assert.throws(() => load().appearance({...plan,design:{theme:'light',positions:[{donut:true}]}}), /chart unavailable/)
  assert.throws(() => load().appearance({charts:[{type:'indicator',dimensions:['1'],metrics:[{fieldId:'2'}]}]}), /chart unavailable/)
})

test('admits only the native shapes supported by simple and stacked series', () => {
  const { appearance } = load()
  const single = [{ fieldId: '2', aggregation: 'sum' }]
  const pair = [...single, { fieldId: '3', aggregation: 'sum' }]
  const prepare = (type, metrics, dimensions = ['1']) =>
    appearance({ charts: [{ type, title: '销售', metrics, dimensions }] }).appearances[0]
  for (const type of ['bar-stack', 'bar-stack-horizontal', 'area-stack']) {
    assert.equal(prepare(type, pair).nativeType, type)
    assert.throws(() => prepare(type, single), /chart unavailable/)
  }
  for (const type of ['pie-rose', 'pie-donut-rose', 'waterfall', 'circle-packing', 'funnel']) {
    assert.equal(prepare(type, single).nativeType, type)
    assert.throws(() => prepare(type, pair), /chart unavailable/)
    assert.throws(() => prepare(type, single, []), /chart unavailable/)
  }
  assert.equal(prepare('scatter', pair).nativeType, 'scatter')
  assert.throws(() => prepare('__proto__', single), /chart unavailable/)
  assert.throws(() => prepare('constructor', single), /chart unavailable/)
  assert.throws(() => prepare('pie-donut', single), /chart unavailable/)
})

const append = () => {
  const exports = {}
  const source = fs.readFileSync(path.resolve(__dirname, '../../src/views/ai-report/appendReport.ts'), 'utf8')
  vm.runInNewContext(ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
  }).outputText, { exports })
  return exports.appendReportPatch
}
test('append retains existing content and lays out the new chart below it', () => {
  const existing = [{ id: '100', y: 4, sizeY: 6, component: 'UserView' }]
  const views = { '100': { id: '100', name: 'original' } }
  const patch = { componentData: JSON.stringify([{id:'101',component:'UserView',x:1,y:1,sizeX:36,sizeY:4,style:{top:0}}]), canvasViewInfo: {'101':{id:'101'}} }
  const result = append()(existing, views, patch)
  assert.equal(result.components[0], existing[0])
  assert.equal(result.components[1].y, 10)
  assert.equal(result.views['100'], views['100'])
  assert.equal(existing.length,1)
  assert.equal(Object.keys(views).length,1)
})
test('append rejects duplicate or mismatched chart identities before changing the canvas', () => {
  const views = {'100':{id:'100'}}
  const patch = id => ({componentData:JSON.stringify([{id,component:'UserView',x:1,y:1,sizeX:36,sizeY:4}]),canvasViewInfo:{[id]:{id:'100'}}})
  assert.throws(() => append()([],views,patch('100')),/invalid chart/)
  assert.throws(() => append()([],views,patch('101')),/invalid chart/)
})

test('replacement retains native grid and rejects referenced charts before mutation', () => {
  const components = [{id:'100',component:'UserView',x:13,y:5,sizeX:24,sizeY:10,style:{left:200,top:100,width:400,height:200}}]
  const views = {'100':{id:'100',tableId:'19',type:'bar'}}
  const patch = {replaceId:'100',componentData:JSON.stringify([{id:'101',component:'UserView',x:1,y:1,sizeX:36,sizeY:14,style:{}}]),canvasViewInfo:{'101':{id:'101',tableId:'19',type:'line'}}}
  const next=append()(components,views,patch)
  assert.equal(next.components[0].id,'101')
  assert.equal(next.components[0].x,13)
  assert.equal(next.components[0].y,5)
  assert.equal(next.components[0].sizeX,24)
  assert.equal(next.components[0].style.top,100)
  assert.equal(next.views['100'],undefined)
  assert.equal(components[0].id,'100')
  assert.throws(()=>append()(components,views,patch,[{'100#field':['other']}]),/dependencies/)
  assert.throws(()=>append()([...components,{id:'200',component:'VQuery',propValue:[{checkedFields:['100']}]}],views,patch),/dependencies/)
})
test('native filter patch binds only freshly generated charts of the same dataset', () => {
  const chart={id:'101',component:'UserView',x:1,y:7,sizeX:36,sizeY:14,style:{}}
  const selector={id:'102',component:'VQuery',x:1,y:1,sizeX:72,sizeY:6,style:{},
    propValue:[{checkedFields:['101'],checkedFieldsMap:{'101':'9'},dataset:{id:'19'},field:{id:'9'}}]}
  const patch={componentData:JSON.stringify([selector,chart]),canvasViewInfo:{'101':{id:'101',type:'bar',tableId:'19'},'102':{id:'102',type:'VQuery'}}}
  const next=append()([],{},patch)
  assert.equal(next.components.length,2)
  assert.equal(next.views['102'].type,'VQuery')
  selector.propValue[0].checkedFields=['999']
  patch.componentData=JSON.stringify([selector,chart])
  assert.throws(()=>append()([],{},patch),/invalid query binding/)
})

test('screen appearance uses native dark actual-size canvas without mutating dashboard defaults', () => {
  const { appearance } = load()
  const plan = {charts:[{type:'bar',title:'Screen',dimensions:['1'],metrics:[{fieldId:'2',aggregation:'sum'}]}]}
  const screen = JSON.parse(appearance(plan,'dataV').canvasStyleData)
  const board = JSON.parse(appearance(plan).canvasStyleData)
  assert.equal(screen.dvType,'dataV')
  assert.equal(screen.themeId,'10002')
  assert.equal(screen.dataVActualSizeVersion,1)
  assert.equal(board.dvType,'dashboard')
  assert.equal(board.themeId,undefined)
})
test('append shifts mobile coordinates separately and replacement keeps existing mobile position', () => {
  const existing=[{id:'100',component:'UserView',x:1,y:1,sizeX:36,sizeY:14,inMobile:true,mx:1,my:21,mSizeX:72,mSizeY:14,mStyle:{top:240},style:{left:0,top:0,width:600,height:300}}]
  const views={'100':{id:'100',tableId:'9',type:'bar'}}
  const patch={componentData:JSON.stringify([{id:'101',component:'UserView',x:1,y:1,sizeX:36,sizeY:14,inMobile:true,mx:1,my:1,mSizeX:36,mSizeY:8,mStyle:{top:0},style:{top:0}}]),canvasViewInfo:{'101':{id:'101',type:'indicator',tableId:'9'}}}
  const result=append()(existing,views,patch)
  assert.equal(result.components[1].y,15)
  assert.equal(result.components[1].my,35)
  assert.equal(existing[0].my,21)
  const replacement=append()(existing,views,{...patch,replaceId:'100'})
  assert.equal(replacement.components[0].my,21)
  assert.equal(replacement.components[0].mSizeX,72)
})

test('comparison and report drawer templates compile with the native Vue SFC compiler', () => {
  const { parse, compileTemplate } = require('@vue/compiler-sfc')
  for (const file of ['AiReportComparison.vue', 'AiReportAssistant.vue', 'AiReportDetailJoin.vue', '../../custom-component/ai-combination/Component.vue']) {
    const filename = path.resolve(__dirname, '../../src/views/ai-report', file)
    const parsed = parse(fs.readFileSync(filename, 'utf8'), { filename })
    assert.equal(parsed.errors.length, 0)
    const template = compileTemplate({ source: parsed.descriptor.template.content, filename, id: 'ai-report-test' })
    assert.equal(template.errors.length, 0)
  }
})

test('desktop relayout preserves identities, relations, mobile positions and original array', () => {
  const exports = {}
  const source = fs.readFileSync(path.resolve(__dirname, '../../src/views/ai-report/relayoutReport.ts'), 'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  const layout=exports.relayoutReport
  const base={x:1,y:5,sizeX:36,sizeY:10,style:{color:'blue'},inMobile:true,mx:1,my:23,mSizeX:72,mSizeY:14}
  const components=[{...base,id:'100',component:'UserView',linkageFilters:[{id:'101'}]},
    {...base,id:'101',component:'VQuery',sizeY:6,propValue:[{checkedFields:['100']}]},
    {...base,id:'102',component:'UserView',sizeY:14},{...base,id:'103',component:'UserView'}]
  const views={'100':{id:'100',type:'bar'},'101':{id:'101',type:'VQuery'},'102':{id:'102',type:'line'},'103':{id:'103',type:'indicator'}}
  const result=layout(components,views,2)
  assert.equal(result[0].y,7);assert.equal(result[1].y,1);assert.equal(result[1].sizeX,72)
  assert.equal(result[2].x,37);assert.equal(result[3].y,21)
  assert.equal(result[0].my,23);assert.equal(result[0].linkageFilters,components[0].linkageFilters)
  assert.equal(result[1].propValue,components[1].propValue);assert.equal(result[0].style.color,'blue')
  assert.equal(components[0].y,5)
  assert.throws(()=>layout([...components,{...base,id:'104',component:'Group'}],views,2),/unsupported/)
  assert.throws(()=>layout([{...components[0],isLock:true}],views,2),/unsupported/)
})

test('native canvas save encodes staged formula exactly once and leaves editor undo data intact', async () => {
  const compilerOptions={module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022,esModuleInterop:true}
  const fields={}
  const raw=fs.readFileSync(path.resolve(__dirname,'../../src/utils/CalculateFields.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(raw,{compilerOptions}).outputText,{
    exports:fields,require:name=>{assert.equal(name,'js-base64');return require(name)}
  })
  const exports={}
  const calls=[]
  const api=fs.readFileSync(path.resolve(__dirname,'../../src/api/visualization/dataVisualization.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(api,{compilerOptions}).outputText,{
    exports,require:name=>{
      if(name==='@/config/axios')return {post:async options=>{calls.push(options);return {data:'ok'}}}
      if(name==='@/utils/CalculateFields')return fields
      if(name==='lodash-es')return {cloneDeep:structuredClone}
      return {}
    }
  })
  const original={canvasViewInfo:{'1001':{yAxis:[{extField:2,originName:'SUM([101])',aiFormulaTicket:'ticket'}]}}}
  await exports.updateCanvas(original)
  const field=calls[0].data.canvasViewInfo['1001'].yAxis[0]
  assert.equal(require('js-base64').Base64.decode(field.originName),'SUM([101])')
  assert.equal(field.aiFormulaTicket,'ticket')
  assert.equal(original.canvasViewInfo['1001'].yAxis[0].originName,'SUM([101])')
})

test('AI workbench handoff is limited to the explicitly loaded dataset and native editor mode', () => {
  const exports={}
  const source=fs.readFileSync(path.resolve(__dirname,'../../src/views/ai-report/workbenchHandoff.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  assert.equal(exports.aiEditorHref('123','sql'),'#/dataset-form?id=123&aiMode=sql')
  assert.equal(exports.aiEditorHref('123','calc'),'#/dataset-form?id=123&aiMode=calc')
  assert.throws(()=>exports.aiEditorHref('123&token=x','sql'))
  assert.throws(()=>exports.aiEditorHref('123','other'))
  assert.equal(exports.aiEditorMode('sql','123','123',false),'sql')
  assert.equal(exports.aiEditorMode('calc','123','123',false),'calc')
  for(const args of [['sql','123','124',false],['sql',['123'],'123',false],['sql','123','123',true],
    ['other','123','123',false],['sql','x','x',false]]) assert.equal(exports.aiEditorMode(...args),'')
  const child={id:'2',type:'sql',tableName:'SQL'}
  const root={id:'1',type:'db',tableName:'Root',children:[child,{id:'3',type:'sql',isShadow:true}]}
  child.children=[root]
  assert.deepEqual(Array.from(exports.sqlEditorNodes([root]),node=>node.id),['2'])
})

test('complex dashboard layout preserves fixed nested canvases and reflows without overlaps', () => {
  const exports={}
  const source=fs.readFileSync(path.resolve(__dirname,'../../src/views/ai-report/relayoutReport.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  const base={x:1,y:1,sizeX:36,sizeY:10,style:{color:'blue'},inMobile:true,my:23}
  const tab={...base,id:'200',component:'DeTabs',propValue:[{componentData:[{id:'201',component:'UserView'}]}]}
  const locked={...base,id:'202',component:'UserView',x:37,isLock:true}
  const chart={...base,id:'203',component:'UserView',linkageFilters:[{id:'201'}]}
  const filter={...base,id:'204',component:'VQuery',sizeY:4,propValue:[{checkedFields:['203']}]}
  const views={'202':{id:'202',type:'bar'},'203':{id:'203',type:'line'},'204':{id:'204',type:'VQuery'}}
  const result=exports.relayoutAroundFixed([tab,locked,chart,filter],views,2)
  assert.equal(result[0],tab);assert.equal(result[1],locked)
  assert.equal(result[3].y,11);assert.equal(result[3].sizeX,72)
  assert.equal(result[2].y,15);assert.equal(result[2].my,23)
  assert.equal(result[2].linkageFilters,chart.linkageFilters)
  assert.equal(result[3].propValue,filter.propValue)
  assert.equal(chart.y,1)
  const overlap=(a,b)=>a.x<b.x+b.sizeX&&b.x<a.x+a.sizeX&&a.y<b.y+b.sizeY&&b.y<a.y+a.sizeY
  for(let i=0;i<result.length;i++)for(let j=i+1;j<result.length;j++)assert.equal(overlap(result[i],result[j]),false)
  assert.throws(()=>exports.relayoutAroundFixed([{...tab,isHang:true},chart],views,2))
  assert.throws(()=>exports.relayoutAroundFixed([tab,locked],views,2))
})

test('AI recovery repeats only a frozen idempotent transport request and stops on scope change', async () => {
  const exports={}
  const source=fs.readFileSync(path.resolve(__dirname,'../../src/views/ai-report/reportRecovery.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  let count=0
  const keys=[]
  const frozen={submissionKey:'same-key',text:'query'}
  const result=await exports.replayReportOperation(async()=>{
    keys.push(frozen.submissionKey)
    if(++count<3)throw {transportCode:'ERR_NETWORK'}
    return 'same-execution'
  },()=>true,async()=>{})
  assert.equal(result,'same-execution')
  assert.deepEqual(keys,['same-key','same-key','same-key'])
  for(const status of [401,403,409,422]){
    count=0
    await assert.rejects(exports.replayReportOperation(async()=>{count++;throw {response:{status}}},()=>true,async()=>{}))
    assert.equal(count,1)
  }
  let current=true
  count=0
  await assert.rejects(exports.replayReportOperation(async()=>{count++;throw {transportCode:'ETIMEDOUT'}},()=>current,async()=>{current=false}))
  assert.equal(count,1)
  assert.equal(exports.uncertainReportResponse({response:{status:503}}),true)
  assert.equal(exports.uncertainReportResponse({response:{status:503},messageKey:'i18n_ai_forbidden'}),false)
})

test('in-place replacement retains original native identity and rejects a changed dataset or dependencies', () => {
  const components=[{id:'100',component:'UserView',x:13,y:5,sizeX:24,sizeY:10,style:{left:200,top:100,width:400,height:200}}]
  const views={'100':{id:'100',tableId:'19',type:'bar'}}
  const patch={replaceId:'100',componentData:JSON.stringify([{id:'100',component:'UserView',x:1,y:1,sizeX:36,sizeY:14,style:{}}]),
    canvasViewInfo:{'100':{id:'100',tableId:'19',type:'line',yAxis:[{id:'200',chartId:'100',aiFormulaTicket:'fixture'}]}}}
  const result=append()(components,views,patch)
  assert.equal(result.components[0].id,'100')
  assert.equal(result.components[0].x,13)
  assert.equal(result.views['100'].type,'line')
  assert.equal(result.views['100'].yAxis[0].chartId,'100')
  assert.equal(views['100'].type,'bar')
  assert.throws(()=>append()(components,views,{...patch,replaceId:undefined}),/invalid chart/)
  assert.throws(()=>append()(components,views,{...patch,canvasViewInfo:{'100':{...patch.canvasViewInfo['100'],tableId:'20'}}}),/dataset changed/)
  assert.throws(()=>append()(components,views,patch,[{'100#field':['other']}]),/dependencies/)
})

test('saved combination patch appends config-only component without inventing native chart inventory', () => {
  const components=[{id:'100',component:'UserView',x:1,y:1,sizeX:36,sizeY:14,style:{},inMobile:true,my:1,mSizeY:14}]
  const views={'100':{id:'100',type:'bar'}}
  const config={operands:[{operand:{datasetId:'19',fieldId:'101',aggregation:'sum'}},{operand:{datasetId:'20',fieldId:'102',aggregation:'sum'}}],grouped:false,comparable:true,formula:'A-B'}
  const component={id:'200',component:'AiCombination',propValue:config,x:1,y:1,sizeX:72,sizeY:14,style:{top:0},inMobile:true,mx:1,my:1,mSizeX:72,mSizeY:14,mStyle:{top:0}}
  const patch={componentData:JSON.stringify([component]),canvasViewInfo:{}}
  const result=append()(components,views,patch)
  assert.equal(result.components[1].id,'200')
  assert.equal(result.components[1].y,15)
  assert.equal(result.components[1].my,15)
  assert.equal(result.components[1].propValue.formula,'A-B')
  assert.deepEqual(Object.keys(result.views),['100'])
  assert.equal(components.length,1)
  assert.throws(()=>append()(components,views,{...patch,replaceId:'100'}))
  assert.throws(()=>append()(components,views,{...patch,canvasViewInfo:{'200':{id:'200'}}}))
  assert.throws(()=>append()(result.components,result.views,patch))
})

test('nested relayout uses group-relative geometry and retains tab pages, references and mobile state', () => {
  const exports={}
  const source=fs.readFileSync(path.resolve(__dirname,'../../src/views/ai-report/relayoutReport.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  const style={width:600,height:440,left:0,top:0,rotate:0}
  const child=(id,left,lock=false)=>({id,component:'UserView',isLock:lock,style:{...style,width:300,height:220},
    groupStyle:{left,top:0,width:0.5,height:0.5},inMobile:true,my:7,linkageFilters:[{id:'999'}]})
  const group={id:'100',component:'Group',x:1,y:1,sizeX:36,sizeY:20,style,propValue:[child('101',0,true),child('102',0)]}
  const tabChart={id:'201',component:'UserView',x:17,y:4,sizeX:20,sizeY:8,style:{...style},my:30}
  const tabs={id:'200',component:'DeTabs',x:37,y:1,sizeX:36,sizeY:20,style,propValue:[{name:'a',componentData:[tabChart]},{name:'b',hidden:true,componentData:[]}]}
  const views={'101':{id:'101',type:'bar'},'102':{id:'102',type:'line'},'201':{id:'201',type:'bar'}}
  const result=exports.relayoutNestedReport([group,tabs],views,2)
  assert.equal(result[0].propValue[0],group.propValue[0])
  assert.equal(result[0].propValue[1].groupStyle.left,0.5)
  assert.equal(result[0].propValue[1].style.left,300)
  assert.equal(result[0].propValue[1].my,7)
  assert.equal(result[0].propValue[1].linkageFilters,group.propValue[1].linkageFilters)
  assert.equal(result[1].propValue[0].componentData[0].x,1)
  assert.equal(result[1].propValue[0].componentData[0].my,30)
  assert.equal(result[1].propValue[1],tabs.propValue[1])
  assert.equal(group.propValue[1].groupStyle.left,0)
  const blocked={...group,propValue:[{...child('101',0,true),groupStyle:{left:0,top:0,width:1,height:1}},child('102',0)]}
  assert.throws(()=>exports.relayoutNestedReport([blocked],views,2),/no available space/)
})

test('dependent chart metric extension preserves existing component and all native view settings', () => {
  const exports={}
  const source=fs.readFileSync(path.resolve(__dirname,'../../src/views/ai-report/extendMetrics.ts'),'utf8')
  vm.runInNewContext(ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports})
  const component={id:'100',component:'UserView',linkageFilters:[{sourceId:'200'}],my:15}
  const view={id:'100',tableId:'19',type:'bar',render:'antv',xAxis:[{id:'101',summary:'none'}],yAxis:[{id:'102',summary:'sum'}],
    linkageActive:true,customFilter:{items:[{fieldId:'101'}]},customStyle:{label:'native'}}
  const views={'100':view}
  const patch={chartId:'100',datasetId:'19',type:'bar',dimensions:[{id:'101',summary:'none'}],
    originalMetrics:[{id:'102',summary:'sum'}],additions:[{id:'103',datasetGroupId:'19',chartId:'100',groupType:'q',aiFormulaTicket:'ticket'}]}
  const result=exports.appendMetricExtension([component],views,patch)
  assert.equal(result['100'].yAxis.length,2)
  assert.equal(result['100'].yAxis[0],view.yAxis[0])
  assert.equal(result['100'].customFilter,view.customFilter)
  assert.equal(result['100'].customStyle,view.customStyle)
  assert.equal(result['100'].xAxis,view.xAxis)
  assert.equal(view.yAxis.length,1)
  assert.equal(component.linkageFilters[0].sourceId,'200')
  assert.throws(()=>exports.appendMetricExtension([component],views,{...patch,originalMetrics:[{id:'102',summary:'avg'}]}))
  assert.throws(()=>exports.appendMetricExtension([{...component,isLock:true}],views,patch))
  assert.throws(()=>exports.appendMetricExtension([component],views,{...patch,additions:[{...patch.additions[0],chartId:'999'}]}))
})

test('cross-scene ticket storage is owner-scoped, expiring and opaque; consume cannot remove a newer ticket', () => {
  const file=path.resolve(__dirname,'../../src/views/ai-report/handoffContext.ts')
  const script=ts.transpileModule(fs.readFileSync(file,'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText
  const stored=new Map()
  let user='7',org='10'
  const localStorage={setItem:(k,v)=>stored.set(k,v),getItem:k=>stored.get(k)||null,removeItem:k=>stored.delete(k)}
  const exports={}
  vm.runInNewContext(script,{exports,localStorage,require:name=>{
    assert.equal(name,'@/hooks/web/useCache')
    return {useCache:()=>({wsCache:{get:key=>key==='user.uid'?user:org}})}
  }})
  const ticket={key:'00000000-0000-4000-8000-000000000001',scene:'report-create',expiresAt:Date.now()+60000}
  exports.storeHandoff(ticket)
  assert.equal(exports.readHandoff('dataset-sql').key,ticket.key)
  assert.equal(exports.readHandoff('report-create'),undefined)
  assert.equal(exports.readHandoff('report-analysis'),undefined)
  assert.equal(exports.readHandoff('dataset-calc-field').key,ticket.key)
  const next={...ticket,key:'00000000-0000-4000-8000-000000000002'}
  exports.storeHandoff(next)
  exports.consumeHandoff(ticket.key)
  assert.equal(exports.readHandoff('dataset-sql').key,next.key)
  exports.consumeHandoff(next.key)
  assert.equal(stored.size,0)
  exports.storeHandoff(ticket)
  user='8'
  assert.equal(exports.readHandoff('dataset-sql'),undefined)
  assert.equal(stored.size,0)
  user='7'
  assert.throws(()=>exports.storeHandoff({...ticket,expiresAt:Date.now()-1}))
})

test('native resize cursor cannot hang on missing or invalid AI component rotation', () => {
  const shape=fs.readFileSync(path.resolve(__dirname,'../../src/components/data-visualization/canvas/Shape.vue'),'utf8')
  const section=(start,end)=>shape.slice(shape.indexOf(start),shape.indexOf(end,shape.indexOf(start)))
  const definitions=section('const pointList =','const cursors =')+
    section('const angleToCursor =','const isGroupArea =')+
    section('const getCursor =','const handleBoardMouseDownOnShape')
  const expected=['nw','n','ne','e','se','s','sw','w'].map(v=>v+'-resize')
  for(const [style,shift] of [[{},0],[undefined,0],[{rotate:null},0],[{rotate:NaN},0],
    [{rotate:Infinity},0],[{rotate:'invalid'},0],[{rotate:0},0],[{rotate:45},1],
    [{rotate:-765},7],[{rotate:'90'},2],[{rotate:720},0]]){
    const result=vm.runInNewContext(definitions+'\nObject.values(getCursor())',
      {curComponent:{value:{style}}},{timeout:100})
    assert.deepEqual(Array.from(result),expected.map((_,i)=>expected[(i+shift)%8]))
  }
})

test('AI report assistant uses a centered responsive dialog and keeps the action surface intact', async () => {
  const { parse, compileStyleAsync } = require('@vue/compiler-sfc')
  const filename = path.resolve(__dirname, '../../src/views/ai-report/AiReportAssistant.vue')
  const source = fs.readFileSync(filename, 'utf8')
  const { descriptor, errors } = parse(source, { filename })
  assert.equal(errors.length, 0)
  const template = descriptor.template.content
  assert.match(template, /<el-dialog\b[\s\S]*?align-center[\s\S]*?append-to-body/)
  assert.doesNotMatch(template, /<el-drawer\b/)
  assert.match(template, /class="assistant-sidebar"/)
  assert.match(template, /class="assistant-conversation"/)
  assert.match(template, /<details class="assistant-details">/)
  assert.match(template, /<details class="assistant-card assistant-details help-card">/)
  assert.match(template, /v-show="!historyVisible"[\s\S]*?class="report-messages"/)
  assert.match(template, /v-if="!historyVisible" class="assistant-composer"/)
  for (const action of ['reset', 'reloadHistory', 'archiveConversation', 'closeHistory', 'removeSelected',
    'relayout', 'recommend', 'chooseHandoff', 'prepareHandoff', 'previewChart\\(index\\)', 'stopPreview',
    'analyze\\(index\\)', 'stopAnalysis', 'apply', 'stop', 'resumeRun', 'retryLastRun', 'send']) {
    assert.match(template, new RegExp('@click="' + action + '"'))
  }
  for (const style of descriptor.styles) {
    const result = await compileStyleAsync({ source: style.content, filename, id: 'data-v-ai-dialog',
      scoped: style.scoped, preprocessLang: style.lang })
    assert.deepEqual(result.errors, [])
  }
})

test('applies finite AI appearance intent to native chart defaults without mutating shared settings', () => {
  const { appearance, defaults, seen } = load()
  const design = {
    theme: 'dark',
    palette: ['#112233', '#445566'],
    positions: [
      { x: 0, y: 0, width: 36, height: 48, donut: true },
      { x: 36, y: 0, width: 36, height: 48 }
    ]
  }
  const result = appearance({
    name: 'restore',
    charts: [
      {type:'pie',title:'share',dimensions:['1'],metrics:[{fieldId:'2',aggregation:'sum'}]},
      {type:'bar-horizontal',title:'ranking',dimensions:['1'],metrics:[{fieldId:'2',aggregation:'sum'}]}
    ],
    design
  })
  assert.deepEqual(seen, [['antv','pie-donut'],['antv','bar-horizontal']])
  assert.equal(JSON.parse(result.canvasStyleData).themeId, '10002')
  assert.equal(result.appearances[0].nativeType, 'pie-donut')
  assert.equal(result.appearances[0].customAttr.basicStyle.innerRadius, 60)
  assert.equal(result.appearances[0].customAttr.misc.pieInnerRadius, 0)
  assert.equal(result.appearances[0].customAttr.basicStyle.colors.join(','), '#112233,#445566')
  assert.equal(result.appearances[0].customStyle.text.color, '#ffffff')
  assert.equal(defaults.customAttr.misc.pieInnerRadius,0)
  assert.equal(defaults.customAttr.basicStyle.innerRadius,10)
  assert.equal(defaults.customAttr.basicStyle.colors.join(','),'#000000')
})

test('reference raster conversion rejects unsupported input and closes decoded bitmaps', async () => {
  const exports = {}
  const imageSource = fs.readFileSync(path.resolve(__dirname, '../../src/views/ai-report/reportImage.ts'), 'utf8')
  let closed = 0
  let draws = 0
  const canvas = { getContext: () => ({ fillRect() {}, drawImage() { draws++ } }),
    toDataURL: () => 'data:image/jpeg;base64,abc' }
  vm.runInNewContext(ts.transpileModule(imageSource, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
  }).outputText, {
    exports,
    createImageBitmap: async () => ({ width: 3840, height: 2160, close() { closed++ } }),
    document: { createElement: () => canvas }
  })
  await assert.rejects(exports.prepareReportImage({type:'image/svg+xml',size:10}), /unsupported/)
  await assert.rejects(exports.prepareReportImage({type:'image/png',size:11 * 1024 * 1024}), /unsupported/)
  assert.equal(await exports.prepareReportImage({type:'image/png',size:1024}), 'data:image/jpeg;base64,abc')
  assert.equal(canvas.width, 1920)
  assert.equal(canvas.height, 1080)
  assert.equal(closed,1)
  assert.equal(draws,1)
})

test('report assistant exposes scoped skills and explicit long-term memory controls', () => {
  const root = path.resolve(__dirname, '../../src')
  const panel = fs.readFileSync(path.join(root, 'views/ai-report/AiKnowledgePanel.vue'), 'utf8')
  const assistant = fs.readFileSync(path.join(root, 'views/ai-report/AiReportAssistant.vue'), 'utf8')
  const api = fs.readFileSync(path.join(root, 'api/aiKnowledge.ts'), 'utf8')
  const conversation = fs.readFileSync(path.join(root, 'api/aiConversation.ts'), 'utf8')
  assert.match(assistant, /const knowledgeEnabled = ref\(false\)/)
  assert.match(assistant, /task\.knowledgeEnabled,\s*task\.knowledgeSkillId/)
  assert.match(conversation, /knowledgeEnabled/)
  assert.match(panel, /captureAuthScope\(\)/)
  assert.match(panel, /id !== props\.datasetId/)
  assert.match(panel, /expectedRevision/)
  assert.match(panel, /ElMessageBox\.confirm/)
  assert.match(panel, /restoreAiSkill/)
  assert.match(panel, /rememberAiReport/)
  assert.doesNotMatch(panel, /localStorage|sessionStorage/)
  assert.match(api, /base \+ '\/remember'/)
  assert.match(api, /base \+ '\/clear'/)
  assert.match(assistant, /memorySession\s*\|\|\s*!suggestion\?\.reportPlan/)
})
