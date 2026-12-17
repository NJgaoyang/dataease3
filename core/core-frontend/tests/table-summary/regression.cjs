const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { webcrypto } = require('node:crypto')
const { runInNewContext } = require('node:vm')
const ts = require('typescript')
const read = file => readFileSync(path.resolve(__dirname, '../../src', file), 'utf8')
function load(src, context = {}) {
  const exports = {}
  const js = ts.transpileModule(src, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
  runInNewContext(js, { exports, require, ...context })
  return exports
}
const presentation = load(read('utils/mobileTablePresentation.ts'))
const { getSummaryRow, getPagedSummary } = load(read('utils/tableSummary.ts'), {
  require: name => (name === './mobileTablePresentation' ? presentation : require(name))
})
const fields = ['city', 'n', 'avg', 'min', 'max', 'custom', 'disabled', 'secret'].map(
  (dataeaseName, id) => ({ dataeaseName, id, deType: id ? 2 : 0, hide: dataeaseName === 'secret' })
)
const config = ['avg', 'min', 'max', 'custom']
  .map(field => ({ field, summary: field }))
  .concat({ field: 'disabled', show: false })
const rows = Array.from({ length: 27 }, (_, i) => ({
  city: 'city' + i,
  n: i + 1,
  avg: i,
  min: i,
  max: i,
  disabled: 2,
  secret: 9
}))
const pageOf = (data, page, size) => ({
  type: 'table-normal',
  xAxis: fields.slice(0, 1),
  yAxis: fields.slice(1),
  totalItems: data.length,
  data: {
    fields,
    customSumResult: { custom: 87 },
    tableRow: data.slice((page - 1) * size, page * size)
  }
})
const visible = chart => chart.data.tableRow
const current = () => true
for (const type of ['table-normal', 'table-info']) {
  test(type + ' 首页和末页保留各自明细，跨页合计、均值、极值和自定义指标相同', async () => {
    for (const page of [1, 2]) {
      const calls = []
      const source = { ...pageOf(rows, page, 20), type }
      if (type === 'table-info') source.xAxis = fields
      const before = structuredClone(source)
      const total = await getPagedSummary(
        source,
        page,
        20,
        config,
        async (p, n) => {
          calls.push([p, n])
          return pageOf(rows, p, n)
        },
        current,
        visible
      )
      assert.deepEqual(
        { ...total },
        { SUMMARY: true, n: 378, avg: 13, min: 0, max: 26, custom: 87 }
      )
      assert.deepEqual(calls, [[3 - page, 20]])
      assert.deepEqual(source, before)
    }
  })
}
test('批量读取不改变画面页码，各批统一应用空值策略', async () => {
  const records = Array.from({ length: 2003 }, (_, i) => ({ n: i % 2 ? 1 : null, avg: i }))
  const calls = []
  const total = await getPagedSummary(
    pageOf(records, 3, 20),
    3,
    20,
    config,
    async (p, n) => {
      calls.push([p, n])
      return pageOf(records, p, n)
    },
    current,
    chart => visible(chart).filter(r => r.n !== null)
  )
  assert.deepEqual(calls, [
    [1, 1000],
    [2, 1000],
    [3, 1000]
  ])
  assert.equal(total.n, 1001)
  assert.equal(total.avg, 1001)
})
test('保留小数精度和样本统计口径，排除重复合计和隐藏列', () => {
  const axis = ['n', 'v', 's', 'min', 'avg'].map(dataeaseName => ({ dataeaseName }))
  const values = [
    { n: 0.1, v: 1, s: 1, min: null, avg: null },
    { n: 0.2, v: 3, s: 3, min: 9, avg: 4 },
    { SUMMARY: true, n: 12 }
  ]
  const result = getSummaryRow(values, axis, [
    ...config,
    { field: 'v', summary: 'var_pop' },
    { field: 's', summary: 'stddev_pop' }
  ])
  assert.deepEqual({ ...result }, { SUMMARY: true, n: 0.3, v: 2, s: Math.sqrt(2), min: 9, avg: 4 })
})
test('只有自定义合计时直接使用服务端结果', async () => {
  const source = pageOf(rows, 2, 20)
  source.yAxis = [fields[5]]
  const total = await getPagedSummary(source, 2, 20, config, assert.fail, current, visible)
  assert.deepEqual({ ...total }, { SUMMARY: true, custom: 87 })
})
test('跨页权限拒绝、字段变化、总数变化、丢行和待计数都拒绝返回部分合计', async () => {
  for (const change of [
    b => {
      b.code = 403
    },
    b => {
      b.data.fields = fields.slice(1)
    },
    b => {
      b.data.fields = fields.map(f => ({ ...f, id: f.id + 1 }))
    },
    b => {
      b.data.fields = fields.map(f => ({ ...f, deType: 0 }))
    },
    b => {
      b.totalItems--
    },
    b => {
      b.data.tableRow.pop()
    },
    b => {
      b.paginationCountPending = true
    }
  ]) {
    const batch = pageOf(rows, 2, 20)
    change(batch)
    await assert.rejects(
      getPagedSummary(pageOf(rows, 1, 20), 1, 20, config, async () => batch, current, visible),
      /inconsistent/
    )
  }
})
test('筛选被替换后丢弃迟到结果并停止取数', async () => {
  let active = true
  const records = Array(3000).fill(rows[0])
  const total = await getPagedSummary(
    pageOf(records, 1, 20),
    1,
    20,
    config,
    async (p, n) => {
      active = false
      return pageOf(records, p, n)
    },
    () => active,
    assert.fail
  )
  assert.equal(total, undefined)
})
const component = read('views/chart/components/views/components/ChartComponentS2.vue')
const querySource = component.slice(
  component.indexOf('const fetchSummaryPage ='),
  component.indexOf('// 图表对象不用响应式')
)
function renderer({ mobile = false, denied = false, metricCards = false, server = false } = {}) {
  const calls = []
  const state = { pageInfo: { currentPage: 2, pageSize: 20 }, currentPageSize: 0 }
  const chartData = {}
  let finished = 0
  const request = {
    isCurrent: current,
    finish() {
      finished++
    },
    fork() {
      return request
    }
  }
  const { calcData } = load(querySource + '\nexport {calcData}', {
    state,
    chartData,
    crypto: webcrypto,
    getPagedSummary,
    pendingQueryCallback: undefined,
    invalidateQuery: () => {
      state.summaryFailed = false
    },
    dataQuery: { start: () => request },
    rendererChartRequest: structuredClone,
    PAGE_CHARTS: ['table-info', 'table-normal'],
    isError: {},
    mobileTable: {},
    showPosition: { value: 'preview' },
    inMobile: { value: mobile },
    canvasStyleData: { value: { mobileSetting: { metricCards } } },
    isMobileReportPreview: () => mobile,
    mobileCardRequest: load(read('utils/mobileTablePresentation.ts')).mobileCardRequest,
    mobileInPc: { value: false },
    chartRenderFrame: async () => true,
    normalizeChartData: data => ({ ...data }),
    chartRuntime: {
      setDetails(response) {
        state.dialogData = response.data
      }
    },
    handleTableEmptyStrategy: visible,
    emit() {},
    renderChart: async () => {},
    getData: async query => {
      calls.push(query)
      const { goPage, pageSize = 20, filters } = query.chartExtRequest
      if (denied && goPage === 1) return { code: 403 }
      const result = pageOf(rows.slice(0, filters.limit), goPage, pageSize)
      if (server) {
        result.data.summaryTag = 'revision-' + filters.limit
        if (result.data.summaryTag === query.customAttr.pageSummaryTag) {
          result.data.summaryUnchanged = true
        } else {
          result.data.fullSummary = { SUMMARY: true, n: (filters.limit * (filters.limit + 1)) / 2 }
        }
      }
      return result
    }
  })
  const run = async (limit, showSummary = true, pageTurn = false) => {
    let ok
    await calcData(
      {
        tableId: 1,
        type: 'table-normal',
        xAxis: [{ ...fields[0], name: '城市' }],
        yAxis: fields.slice(1),
        chartExtRequest: { goPage: 2, filters: { limit } },
        customAttr: {
          basicStyle: {
            tablePageMode: 'page',
            tablePageSize: 20,
            showSummary,
            seriesSummary: config
          }
        }
      },
      success => {
        ok = success
      },
      false,
      pageTurn
    )
    assert.equal(ok, true)
    assert.equal(finished, calls.length)
    return chartData.value
  }
  return { run, state, calls }
}
test('渲染请求使用相同筛选，重算总计并保留第二页的明细', async () => {
  const { run, state, calls } = renderer()
  const all = await run(27)
  assert.equal(all.fullSummary.n, 378)
  assert.equal(all.tableRow.length, 7)
  const filtered = await run(21)
  assert.equal(filtered.fullSummary.n, 231)
  assert.equal(filtered.tableRow.length, 1)
  assert.equal(state.pageInfo.currentPage, 2)
  assert.deepEqual(
    calls.map(q => [q.chartExtRequest.goPage, q.chartExtRequest.filters.limit]),
    [
      [2, 27],
      [1, 27],
      [2, 21],
      [1, 21]
    ]
  )
})
test('查看明细使用同一份全量汇总，缓存的明细不追加合计行', async () => {
  const { run, state } = renderer()
  await run(27)
  assert.equal(state.dialogData.fullSummary.n, 378)
  assert.deepEqual(state.dialogData.tableRow, rows.slice(20))
})
test('补页失败保留明细并提示重试，不显示当前页小计', async () => {
  const { run, state } = renderer({ denied: true })
  const data = await run(27)
  assert.deepEqual({ ...data.fullSummary }, { SUMMARY: true })
  assert.equal(data.tableRow.length, 7)
  assert.equal(state.summaryFailed, true)
})
test('移动端普通分页表与 PC 一样显示全量合计，未开启时不额外取数', async () => {
  const mobile = renderer({ mobile: true })
  assert.equal((await mobile.run(27)).fullSummary.n, 378)
  assert.equal(mobile.calls[1].customAttr.basicStyle.showSummary, false)
  for (const mobile of [true, false]) {
    const { run, calls } = renderer({ mobile })
    const data = await run(27, false)
    assert.equal(data.fullSummary, undefined)
    assert.equal(calls.length, 1)
  }
})

test('启用指标卡只发一个首批请求，保留筛选，关闭指标卡时保持原分页', async () => {
  const mobile = renderer({ mobile: true, metricCards: true })
  const page = await mobile.run(27)
  assert.equal(page.tableRow.length, 10)
  assert.equal(mobile.calls.length, 1)
  const request = mobile.calls[0].chartExtRequest
  assert.equal(request.goPage, 1)
  assert.equal(request.mobileCityKey, 'city')
  assert.equal(request.filters.limit, 27)
  const standard = renderer({ mobile: true })
  await standard.run(27)
  assert.equal(standard.calls[0].chartExtRequest.goPage, 2)
  assert.equal(standard.calls[0].chartExtRequest.mobileCityKey, undefined)
})

test('预计算比例默认不求和，保留显式平均、自定义、隐藏和零值', async () => {
  const rate = { ...fields[1], name: '转化率', dataeaseName: 'rate' }
  const data = [{ rate: 0.5 }, { rate: 9 / 98 }]
  for (const field of [
    rate,
    { dataeaseName: 'rate', formatterCfg: { type: 'percent' } },
    { dataeaseName: 'rate', formatterCfg: { suffix: '％' } },
    { dataeaseName: 'rate', chartShowName: '销售占比' },
    { dataeaseName: 'rate', compareCalc: { type: 'percent' } },
    { dataeaseName: 'rate', name: 'success_rate' }
  ]) {
    assert.equal(getSummaryRow(data, [field]).rate, '—')
    assert.equal(
      getSummaryRow(data, [field], [{ field: 'rate', summary: 'custom' }], { rate: 0 }).rate,
      0
    )
  }
  const sum = [{ field: 'rate', summary: 'sum', show: true }]
  assert.equal(getSummaryRow(data, [rate], sum).rate, '—')
  assert.equal(
    getSummaryRow(data, [{ dataeaseName: 'rate' }], [{ field: 'rate', summary: 'ratio' }]).rate,
    '—'
  )
  assert.equal(
    getSummaryRow(data, [rate], [{ field: 'rate', summary: 'custom' }], { rate: 0.12 }).rate,
    0.12
  )
  assert.equal(
    getSummaryRow(data, [rate], [{ field: 'rate', show: false }], { rate: 0.1 }).rate,
    undefined
  )
  assert.equal(
    getSummaryRow([{ rate: 0.1 }, { rate: 0.5 }], [rate], [{ field: 'rate', summary: 'avg' }]).rate,
    0.3
  )
  const chart = {
    type: 'table-normal',
    yAxis: [rate],
    totalItems: 2,
    data: { fields: [rate], tableRow: data.slice(0, 1), customSumResult: { rate: 0.1 } }
  }
  const options = [{ field: 'rate', summary: 'ratio', numeratorId: '11', denominatorId: '12' }]
  const total = await getPagedSummary(chart, 1, 1, options, assert.fail, current, visible)
  assert.equal(total.rate, 0.1)
  assert.equal(getSummaryRow(data, [rate], options, { rate: 0 }).rate, 0)
  assert.equal(getSummaryRow(data, [rate], options, {}).rate, '—')
})

test('PC 的比例设置覆盖旧手机副本，保留手机样式，取消配置后清除旧分子分母', () => {
  const ratio = {
    field: 'conversion',
    summary: 'ratio',
    numeratorId: '9007199254740993',
    denominatorId: '2'
  }
  const pc = { basicStyle: { seriesSummary: [ratio] } }
  const mobile = {
    basicStyle: {
      tablePageSize: 8,
      seriesSummary: [
        { field: 'conversion', summary: 'sum' },
        { field: 'n', summary: 'max' }
      ]
    }
  }
  const next = presentation.mobileTableAttributes(pc, mobile)
  assert.equal(next.basicStyle.tablePageSize, 8)
  assert.deepEqual({ ...next.basicStyle.seriesSummary[1] }, ratio)
  assert.equal(next.basicStyle.seriesSummary[0].summary, 'max')
  assert.equal(mobile.basicStyle.seriesSummary[0].summary, 'sum')
  const reset = presentation.mobileTableAttributes({ basicStyle: { seriesSummary: [] } }, next)
  assert.equal(reset.basicStyle.seriesSummary.length, 1)
  assert.equal(reset.basicStyle.seriesSummary[0].field, 'n')
})

test('服务端合计首屏和翻页均无补页，只有当前查询确认后才复用', async () => {
  const { run, calls } = renderer({ server: true })
  assert.equal((await run(27)).fullSummary.n, 378)
  assert.equal((await run(27, true, true)).fullSummary.n, 378)
  assert.equal(calls[1].customAttr.pageSummaryTag, 'revision-27')
  assert.equal((await run(21, true, true)).fullSummary.n, 231)
  assert.equal((await run(27)).fullSummary.n, 378)
  assert.equal(calls[3].customAttr.pageSummaryTag, undefined)
  assert.equal(calls.length, 4)
})

test('空值策略、按原指标重算和手动求和独立生效', () => {
  const axis = [
    { dataeaseName: 'power', name: '设备功率' },
    { dataeaseName: 'people', summary: 'count_distinct' },
    { dataeaseName: 'eff', agg: true },
    { dataeaseName: 'cost' }
  ]
  const list = [
    { power: 2, people: 100, eff: 8.63, cost: 10 },
    { power: 3, people: 200, eff: 8.35, cost: null }
  ]
  const settings = [
    { field: 'power', summary: 'sum', manual: true },
    { field: 'cost', summary: 'avgZero' }
  ]
  const totals = getSummaryRow(list, axis, settings, { people: 270, eff: 9.95 })
  assert.deepEqual({ ...totals }, { SUMMARY: true, power: 5, people: 270, eff: 9.95, cost: 5 })
  assert.equal(getSummaryRow(list, axis, settings).people, '—')
  assert.equal(getSummaryRow(list, axis, settings).eff, '—')
})

test('期末合计只接受服务端按时间维度重算的总计，缺少结果时不能跨期求和', () => {
  const rows = [{ balance: 999 }, { balance: 7 }, { balance: 3 }]
  const axis = [{ dataeaseName: 'balance' }]
  const config = [{ field: 'balance', summary: 'closing', periodId: '1' }]
  assert.equal(getSummaryRow(rows, axis, config, { balance: 10 }).balance, 10)
  assert.equal(getSummaryRow(rows, axis, config).balance, '—')
})
