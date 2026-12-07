const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const vm = require('node:vm')
const exportsObject = {}
const source = fs.readFileSync(path.resolve(__dirname, '../../src/views/chart/components/editor/util/field-display-name.ts'), 'utf8')
vm.runInNewContext(ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText, { exports: exportsObject })
const sync = exportsObject.syncChartFieldDisplayNames

test('all configured axes follow current dataset names and preserve distinct aliases', () => {
  const view = {
    xAxis: [{ id: '1326187224949198848', name: 'city', dataeaseName: 'stable' }],
    yAxis: [{ id: '2', name: 'total_orders', chartShowName: 'total_orders', summary: 'sum' }],
    drillFields: [{ id: '2', name: 'total_orders', chartShowName: '自定义订单' }],
    extTooltip: [{ id: '3', name: 'unavailable' }]
  }
  const fields = [{ id: '1326187224949198848', name: '城市' }, { id: 2, name: '总订单数' }]
  assert.equal(sync(view, fields), true)
  assert.equal(view.xAxis[0].name, '城市')
  assert.equal(view.xAxis[0].dataeaseName, 'stable')
  assert.equal(view.yAxis[0].name, '总订单数')
  assert.equal(view.yAxis[0].chartShowName, null)
  assert.equal(view.yAxis[0].summary, 'sum')
  assert.equal(view.drillFields[0].chartShowName, '自定义订单')
  assert.equal(view.extTooltip[0].name, 'unavailable')
  assert.equal(sync(view, fields), false)
})

test('refresh matches exact snowflake identity, not field name or lossy numeric conversion', () => {
  const view = { xAxis: [{ id: '1326187224949198849', name: 'city' }] }
  assert.equal(sync(view, [{ id: '1326187224949198848', name: '城市' }]), false)
  assert.equal(view.xAxis[0].name, 'city')
})
