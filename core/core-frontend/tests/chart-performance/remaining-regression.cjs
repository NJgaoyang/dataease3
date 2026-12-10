const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { isDeepStrictEqual } = require('node:util')
const root = path.resolve(__dirname, '../..')
const read = p => fs.readFileSync(path.join(root, p), 'utf8')
const exportsObject = {}
vm.runInNewContext(ts.transpileModule(read('src/utils/s2RowReuse.ts'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText, { exports: exportsObject })
const { canUpdateTableRows } = exportsObject
const chart = () => ({
  id: 'chart',
  type: 'table-normal',
  senior: { threshold: { enable: false } },
  customAttr: { basicStyle: {}, tableCell: {}, tableHeader: {} },
  data: { fields: [{ id: 'f', deType: 2 }], tableRow: [{ f: 1 }] }
})
const allowed = (old, next) => canUpdateTableRows(old, next, isDeepStrictEqual)

test('ordinary table updates rows without changing the authorized field metadata or config', () => {
  const old = chart()
  old.container = 'render-container'
  const next = chart()
  next.data.tableRow = [{ f: 2 }, { f: 3 }]
  assert.equal(allowed(old, next), true)
  assert.equal(old.data.tableRow[0].f, 1)
})

test('unsafe table features, empty data, field or config changes rebuild instead of retaining old closures', () => {
  for (const change of [
    c => { c.type = 'table-pivot' },
    c => { c.drill = true },
    c => { c.customAttr.basicStyle.showSummary = true },
    c => { c.customAttr.basicStyle.autoWrap = true },
    c => { c.customAttr.tableCell.mergeCells = true },
    c => { c.customAttr.tableCell.tableFreeze = true },
    c => { c.customAttr.tableHeader.headerGroup = true },
    c => { c.customAttr.tableHeader.tableHeaderSort = true },
    c => { c.senior.threshold.enable = true },
    c => { c.data.fields[0].deType = 7 },
    c => { c.data.tableRow = [] }
  ]) {
    const previous = chart()
    change(previous)
    const next = structuredClone(previous)
    assert.equal(allowed(previous, next), false)
  }
  const old = chart(), next = chart()
  next.data.fields[0].id = 'other'
  assert.equal(allowed(old, next), false)
  next.data.fields[0].id = 'f'
  next.customAttr.tableHeader.title = 'changed'
  assert.equal(allowed(old, next), false)
})

test('S2 waits for render completion and does not publish stale renders or build hidden card sheets', () => {
  const source = read('src/views/chart/components/views/components/ChartComponentS2.vue')
  assert.match(source, /sheet\.setDataCfg\(\{ \.\.\.sheet\.dataCfg, data: handleTableEmptyStrategy\(actualChart\) \}, true\)/)
  assert.match(source, /await sheet\.render\(\)/)
  assert.match(source, /current\(\) && sheet === myChart/)
  assert.match(source, /if \(sheet === myChart\) sheetRenderPending = false/)
  assert.match(source, /chartRuntime\.instance = undefined/)
  assert.match(source, /resolvers\.forEach\(resolve => resolve\(\)\)/)
})

test('S2 only publishes a new sheet after a current successful render and serializes unmount', () => {
  const source = read('src/views/chart/components/views/components/ChartComponentS2.vue')
  const creation = source.slice(source.indexOf('const renderedChart = actualChart'), source.indexOf('const setupPage ='))
  assert.match(creation, /await sheet\?\.render\(\)[\s\S]*?if \(current\(\) && sheet && sheet === myChart\)[\s\S]*?chartRuntime\.instance = sheet/)
  const unmount = source.slice(source.indexOf('onBeforeUnmount(() => {'), source.indexOf('const autoStyle ='))
  assert.match(unmount, /myChart = null[\s\S]*?chartRuntime\.instance = undefined[\s\S]*?sheetRenderQueue[\s\S]*?sheet\?\.destroy\(\)/)
  assert.match(unmount, /getViewInstanceInfo\(actualChart\.id\)/)
})

test('first native mobile chart paint can skip mark animation without changing edit mode', () => {
  const plot = read('src/views/chart/components/views/components/ChartComponentG2Plot.vue')
  assert.match(plot, /firstInstance &&[\s\S]{0,250}dataReady &&[\s\S]{0,250}isMobileReportPreview\(\)/)
  const g2 = read('src/views/chart/components/js/panel/types/impl/g2.ts')
  assert.match(g2, /optimizeInitialAnimation[\s\S]{0,250}getChartRefreshAdapter/)
})
