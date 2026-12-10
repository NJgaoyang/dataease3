const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const exportsObject = {}
vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/mobileTablePresentation.ts', 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText, { exports: exportsObject })
const { resolveMobileTable } = exportsObject
const field = (key, label, deType = 2, other = {}) => ({ id: key, dataeaseName: key, name: label, deType, ...other })
const amount = field('amount','营业收入')
const orders = field('orders','订单数',3,{chartShowName:'订单总量'})
const city = field('city','城市',0)
const rank = field('rank','排名',3)
const date = field('date','日期',1)
const chart = (rows, dimensions = [], measures = [amount,orders], options = {}) => ({
  type:'table-normal', xAxis: dimensions, yAxis: measures,
  data:{ fields:[...dimensions,...measures], tableRow: rows },
  customAttr:{ basicStyle:{tablePageMode:'pull'},tableCell:{},tableHeader:{} },
  ...options
})
test('one row becomes metrics, keeps aliases, null and zero, never modifies source',()=>{
  const c=chart([{city:'苏州',amount:0,orders:null}],[city])
  const before=JSON.stringify(c)
  const result=resolveMobileTable(c)
  assert.equal(result.mode,'kpi-grid')
  assert.equal(result.dimensions[0].label,'城市')
  assert.equal(result.measures[1].label,'订单总量')
  assert.equal(result.rows[0].amount,0)
  assert.equal(result.rows[0].orders,null)
  assert.equal(JSON.stringify(c),before)
})
test('multi-row entity cards retain each city and value instead of summing rates or distinct counts',()=>{
  const c=chart([{city:'A',amount:12,orders:4},{city:'B',amount:14,orders:8}],[city])
  assert.equal(resolveMobileTable(c,2).mode,'card-list')
  assert.equal(resolveMobileTable(c,200).mode,'table')
  assert.equal(resolveMobileTable(c,2).rows.length,2)
})
test('explicit rank and one numeric metric become rankings; extra metrics keep ordinary table',()=>{
  const rows=[{city:'A',rank:1,amount:12,orders:3},{city:'B',rank:2,amount:-2,orders:5}]
  assert.equal(resolveMobileTable(chart(rows,[city,rank],[amount])).mode,'ranking-list')
  assert.equal(resolveMobileTable(chart(rows,[city,rank])).mode,'table')
})
test('date details, large tables, pagination, drill, pivot, image, merged and summary tables are preserved',()=>{
  const rows=[{date:'2026-12-08',amount:2,orders:3},{date:'2026-12-09',amount:3,orders:4}]
  assert.equal(resolveMobileTable(chart(rows,[date])).mode,'table')
  const one=chart([{amount:1,orders:2}])
  for(const extra of [{type:'table-pivot'},{drill:true}]){
    assert.equal(resolveMobileTable({...one,...extra}).mode,'table')
  }
  for(const customAttr of [{basicStyle:{tablePageMode:'page'}},{basicStyle:{showSummary:true}},{tableHeader:{headerGroup:true}},{tableCell:{mergeCells:true}}]){
    assert.equal(resolveMobileTable({...one,customAttr}).mode,'table')
  }
  assert.equal(resolveMobileTable(chart(Array(101).fill({city:'A',amount:1,orders:2}),[city])).mode,'table')
  assert.equal(resolveMobileTable(chart([{pic:'url',amount:1,orders:2}],[field('pic','图片',7)])).mode,'table')
  assert.equal(resolveMobileTable(chart([])).mode,'table')
})
test('hidden fields are excluded; unconfigured or missing fields fall back to table',()=>{
  const hidden=field('secret','隐藏字段',3,{hide:true})
  const c=chart([{amount:1,orders:2,secret:999}],[],[amount,orders,hidden])
  assert.equal(resolveMobileTable(c).mode,'kpi-grid')
  assert.equal(resolveMobileTable(c).measures.some(f=>f.key==='secret'),false)
  c.data.fields.push(field('unknown','未知'))
  assert.equal(resolveMobileTable(c).mode,'table')
  assert.equal(resolveMobileTable(chart([{amount:1}])).mode,'table')
})
test('production S2 preview uses actual preview route and skips hidden non-pivot sheet',()=>{
  const file='src/views/chart/components/views/components/ChartComponentS2.vue'
  const source=fs.readFileSync(file,'utf8')
  const {descriptor,errors}=parse(source)
  assert.deepEqual(errors,[])
  assert.deepEqual(compileTemplate({source:descriptor.template.content,filename:file,id:'test'}).errors,[])
  assert.match(source,/isMobileReportPreview\(\) && inMobile.value && \['preview', 'canvas'\].includes\(showPosition.value\)/)
  assert.match(source,/dimensionList: fields.map/)
  assert.match(source,/action\(\{/)
  assert.match(source,/valueFormatter\(number/)
  assert.match(source,/mobileTable.value = null/)
  assert.match(source,/mobile-table-s2-hidden/)
  assert.match(source,/if \(current\(\) && sheet && sheet === myChart\) \{\s*chartRuntime.instance = sheet/)
  assert.match(source,/cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore/)
  assert.match(source,/chartRuntime.instance = undefined/)
})
