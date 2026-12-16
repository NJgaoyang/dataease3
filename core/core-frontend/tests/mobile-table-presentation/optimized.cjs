const { test } = module.require('node:test')
const assert = module.require('node:assert/strict')
const fs = module.require('node:fs')
const vm = module.require('node:vm')
const ts = module.require('typescript')

const load = file => {
  const exports = {}
  const source = fs.readFileSync('src/utils/' + file + '.ts', 'utf8')
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  })
  vm.runInNewContext(outputText, { exports })
  return exports
}
const { mobileFilterLayout } = load('mobileReportLayout')
const { resolveMobileTable } = load('mobileTablePresentation')

test('移动筛选只移除独占行，重叠区间不重复计算，不改动已保存坐标', () => {
  const query = (id, y, sizeY) => ({
    id,
    y,
    sizeY,
    component: 'VQuery',
    propValue: [{ visible: true }]
  })
  const items = [
    query('a', 1, 5),
    query('b', 3, 4),
    { id: 'sibling', component: 'UserView', y: 4, sizeY: 2 },
    { id: 'blank', component: 'VQuery', y: 8, sizeY: 2, propValue: [{ visible: false }] },
    { id: 'tab', component: 'DeTabs', y: 10, sizeY: 6 },
    { id: 'chart', component: 'UserView', y: 16, sizeY: 8 }
  ]
  const before = JSON.stringify(items)
  const { filters, charts, offsets } = mobileFilterLayout(items)
  assert.deepEqual(filters, items.slice(0, 2))
  assert.deepEqual(charts, items.slice(2))
  assert.equal(offsets.get(4), 3)
  assert.equal(offsets.get(10), 4)
  assert.equal(offsets.get(16), 4)
  assert.equal(JSON.stringify(items), before)
  assert.equal(mobileFilterLayout(items.slice(2)).filters.length, 0)
})
const field = (name, deType = 2) => ({ id: name, name, dataeaseName: name, deType })
const dimensions = [field('城市', 0), field('月份', 1), field('城市编号')]
const metrics = Array.from({ length: 9 }, (_, i) => field('指标' + i))
const hidden = { ...field('隐藏'), hide: true }
const fields = [...dimensions, ...metrics, hidden]
const rows = Array.from({ length: 20 }, (_, i) =>
  Object.fromEntries(
    fields.map((f, j) => [f.name, j === 0 ? '城市' + i : j === 1 ? '2026-12' : j === 3 ? null : i])
  )
)
const chart = {
  type: 'table-normal',
  xAxis: dimensions,
  yAxis: [...metrics, hidden],
  data: { fields, tableRow: rows },
  customAttr: { basicStyle: { tablePageMode: 'page' } }
}
test('PC 开启优化后整页按行展示全部可见指标，数值型维度仍是维度', () => {
  const before = JSON.stringify(chart)
  const model = resolveMobileTable(chart, 27, true)
  assert.equal(model.mode, 'card-list')
  assert.equal(model.rows.length, 20)
  assert.deepEqual(
    Array.from(model.dimensions, f => f.key),
    dimensions.map(f => f.name)
  )
  assert.deepEqual(
    Array.from(model.measures, f => f.key),
    metrics.map(f => f.name)
  )
  assert.equal(model.rows[0]['指标0'], null)
  assert.equal(model.rows[0]['指标1'], 0)
  assert.equal(resolveMobileTable(chart, 27, false).mode, 'table')
  assert.equal(resolveMobileTable(chart, 27).mode, 'table')
  assert.equal(JSON.stringify(chart), before)
})
test('明细表支持单行和长列表，隐藏、未知、下钻、图片和透视表不强制转换', () => {
  const info = { ...chart, type: 'table-info', xAxis: fields, yAxis: [] }
  const last = { ...info, data: { fields, tableRow: rows.slice(0, 1) } }
  assert.equal(resolveMobileTable(last, 21, true).mode, 'kpi-grid')
  assert.equal(
    resolveMobileTable({ ...info, data: { fields, tableRow: Array(101).fill(rows[0]) } }, 101, true)
      .rows.length,
    101
  )
  const merged = { ...info, customAttr: { tableCell: { mergeCells: true } } }
  assert.equal(resolveMobileTable(merged, 27, true).mode, 'card-list')
  assert.equal(resolveMobileTable(merged, 20).mode, 'table')
  for (const extra of [
    { type: 'table-pivot' },
    { drill: true },
    { xAxis: metrics },
    { xAxis: fields.map(f => ({ ...f, hide: true })) },
    { xAxis: fields.map(f => ({ ...f, deType: 7 })) },
    { customAttr: { tableHeader: { headerGroup: true } } },
    { data: { fields, tableRow: [] } }
  ])
    assert.equal(resolveMobileTable({ ...info, ...extra }, 27, true).mode, 'table')
})

test('显式开启指标卡时空结果保留卡片容器，零值与真正没有记录分开处理', () => {
  for (const view of [chart, { ...chart, type: 'table-info', xAxis: fields, yAxis: [] }]) {
    for (const data of [{ fields, tableRow: [] }, { fields: [], tableRow: null }, null]) {
      const empty = { ...view, data }
      for (const total of [0, undefined]) {
        const model = resolveMobileTable(empty, total, true)
        assert.equal(model.mode, 'empty')
        assert.equal(model.rows.length + model.dimensions.length + model.measures.length, 0)
      }
      assert.equal(resolveMobileTable(empty, 0, false).mode, 'table')
      assert.equal(resolveMobileTable(empty, 0).mode, 'table')
      assert.equal(resolveMobileTable(empty, 27, true).mode, 'table')
    }
    const zero = resolveMobileTable({ ...view, data: { fields, tableRow: [rows[0]] } }, 1, true)
    assert.equal(zero.mode, 'kpi-grid')
    assert.equal(zero.rows[0]['指标1'], 0)
  }
})
test('空结果不能把透视、下钻、隐藏指标或没有指标的表格转换成卡片', () => {
  for (const extra of [
    { type: 'table-pivot' },
    { drill: true },
    { customAttr: { tableHeader: { headerGroup: true } } },
    { yAxis: [hidden] },
    { yAxis: [] },
    { xAxis: [field('图片', 7)] }
  ]) {
    assert.equal(
      resolveMobileTable({ ...chart, ...extra, data: { fields: [], tableRow: [] } }, 0, true).mode,
      'table'
    )
  }
})

test('带总计和序号的 Tab 表格仅在开启优化后转卡片，不重复计算 S2 追加的总计', () => {
  const customAttr = { basicStyle: { showSummary: true }, tableHeader: { showIndex: true } }
  const source = [...rows, { SUMMARY: true, 城市: '总计', 指标1: 190 }]
  for (const view of [chart, { ...chart, type: 'table-info', xAxis: fields, yAxis: [] }]) {
    const summary = { ...view, customAttr, data: { fields, tableRow: source } }
    for (const enabled of [false, undefined])
      assert.equal(resolveMobileTable(summary, 20, enabled).mode, 'table')
    const model = resolveMobileTable(summary, 20, true)
    assert.equal(model.mode, 'card-list')
    assert.deepEqual(model.rows, rows)
    assert.equal(source.length, 21)
    assert.equal(
      resolveMobileTable({ ...summary, data: { fields, tableRow: [] } }, 0, true).mode,
      'empty'
    )
    assert.equal(
      resolveMobileTable({ ...summary, data: { fields, tableRow: rows.slice(0, 1) } }, 1, true)
        .mode,
      'kpi-grid'
    )
  }
})
