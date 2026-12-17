const { test } = module.require('node:test')
const assert = module.require('node:assert/strict')
const { readFileSync } = module.require('node:fs')
const { runInNewContext } = module.require('node:vm')
const { webcrypto } = module.require('node:crypto')
const { parse } = module.require('@vue/compiler-sfc')
const { isDeepStrictEqual } = module.require('node:util')
const ts = module.require('typescript')
const vue = module.require('vue')

const code = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
function load(file) {
  const exports = {}
  runInNewContext(code(readFileSync('src/' + file + '.ts', 'utf8')), {
    exports,
    AbortController,
    require: name => {
      if (name === 'decimal.js') return module.require(name)
      assert.equal(name, 'vue')
      return vue
    }
  })
  return exports
}
const { createQueryScope } = load('config/axios/queryScope')
const { resolveMobileTable, mobileCardRequest, mobileTableAttributes } = load(
  'utils/mobileTablePresentation'
)
const { useMobileCardPages } = load('hooks/web/useMobileCardPages')
const sfc = parse(
  readFileSync('src/views/chart/components/views/components/ChartComponentS2.vue', 'utf8')
).descriptor
const script = sfc.scriptSetup.content
const fragment = (start, end) =>
  script.slice(script.indexOf(start), script.indexOf(end, script.indexOf(start)))
const bindings = code(
  fragment('const cardModel =', 'const updateMobileTable =') +
    fragment('const bindCardPages =', '// PC 移动布局') +
    fragment('const showPage =', 'const handleCurrentChange =') +
    ';this.bind=bindCardPages;this.showPage=showPage'
)
const city = { id: '1', dataeaseName: 'city', name: '城市', deType: 0 }
const count = { id: '2', dataeaseName: 'count', name: '新增用户数', deType: 2 }
const rows = (start, n) =>
  Array.from({ length: n }, (_, i) => ({ city: '城市' + (start + i), count: start + i }))
const data = tableRow => ({ fields: [city, count], tableRow })
const chart = {
  id: 'table',
  type: 'table-normal',
  xAxis: [city],
  yAxis: [count],
  customAttr: { basicStyle: { tablePageMode: 'page' } }
}
const harness = (pageSize = 20, total = 27) => {
  const scope = createQueryScope()
  const query = scope.createQuery('chart-data')
  const table = vue.shallowRef(null)
  const pages = useMobileCardPages(table)
  const calls = []
  const context = {
    crypto: webcrypto,
    computed: vue.computed,
    view: { value: chart },
    PAGE_CHARTS: ['table-normal', 'table-info'],
    mobileTable: table,
    cardMode: vue.computed(() => table.value?.mode !== 'table'),
    actualChart: chart,
    canvasStyleData: { value: { mobileSetting: { metricCards: true } } },
    state: { pageInfo: { pageSize }, totalItems: total, showPage: true },
    handleTableEmptyStrategy: input => input.data.tableRow,
    normalizeChartData: value => value,
    resolveMobileTable,
    resetCards: pages.reset,
    isEqual: isDeepStrictEqual,
    getData: (payload, request) =>
      new Promise((resolve, reject) => calls.push({ payload, request, resolve, reject }))
  }
  runInNewContext(bindings, context)
  function start(label, resultCount = total) {
    context.state.totalItems = resultCount
    query.invalidate()
    table.value = null
    const request = query.start()
    table.value = resolveMobileTable(
      { ...chart, data: data(rows(1, Math.min(resultCount, pageSize))) },
      resultCount,
      true
    )
    context.bind({ ...chart, chartExtRequest: { filter: [label], pageSize } }, request)
    request.finish()
  }
  start('A')
  return { pages, calls, scope, table, context, start }
}

test('底部多次触发只取一次第二页，沿用筛选和页大小，尾页不再请求', async () => {
  const { pages, calls, scope, context, table } = harness()
  assert.equal(context.showPage.value, false)
  const pending = pages.load()
  await pages.load()
  assert.equal(calls.length, 1)
  assert.equal(calls[0].payload.chartExtRequest.goPage, 2)
  assert.equal(calls[0].payload.chartExtRequest.pageSize, 20)
  assert.equal(calls[0].payload.chartExtRequest.filter[0], 'A')
  calls[0].resolve({ data: data(rows(21, 7)) })
  await pending
  assert.deepEqual(
    Array.from(pages.rows.value, r => r.count),
    Array.from({ length: 27 }, (_, i) => i + 1)
  )
  assert.equal(table.value.rows.length, 20)
  assert.equal(pages.more.value, false)
  await pages.load()
  assert.equal(calls.length, 1)
  assert.equal(scope.pendingCount, 0)
  table.value = { mode: 'table', rows: [] }
  assert.equal(context.showPage.value, true)
})
test('失败后保留已有卡片并重试原页，拒绝字段变化的结果', async () => {
  const { pages, calls } = harness(2, 5)
  const first = pages.load()
  calls[0].reject(new Error('offline'))
  await first
  assert.equal(pages.failed.value, true)
  assert.equal(pages.rows.value.length, 2)
  const second = pages.load()
  calls[1].resolve({ data: data(rows(3, 2)), yAxis: [{ ...count, hide: true }] })
  await second
  assert.equal(pages.failed.value, true)
  assert.equal(pages.rows.value.length, 2)
  const retry = pages.load()
  calls[2].resolve({ data: data(rows(3, 2)) })
  await retry
  await vue.nextTick()
  assert.equal(pages.loading.value, false)
  assert.equal(calls.length, 3)
  const last = pages.load()
  calls[3].resolve({ data: data(rows(5, 1)) })
  await last
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(
    calls.map(c => c.payload.chartExtRequest.goPage),
    [2, 2, 2, 3]
  )
  assert.equal(pages.rows.value.length, 5)
  assert.equal(pages.failed.value, false)
})
test('筛选重置后旧页不能写入，也不能解除新请求的加载锁', async () => {
  const { pages, calls, start, scope } = harness(2, 4)
  const old = pages.load()
  start('B')
  assert.equal(calls[0].request.signal.aborted, true)
  const latest = pages.load()
  calls[0].resolve({ data: data(rows(30, 2)) })
  await old
  assert.equal(pages.loading.value, true)
  assert.equal(pages.rows.value.length, 2)
  assert.equal(calls[1].payload.chartExtRequest.filter[0], 'B')
  scope.dispose()
  calls[1].resolve({ data: data(rows(3, 2)) })
  await latest
  assert.equal(pages.rows.value.length, 2)
  assert.equal(scope.pendingCount, 0)
})
test('大页先分批展示本地结果，整页和单页都不多请求', async () => {
  const { pages, calls } = harness(60, 60)
  assert.equal(pages.rows.value.length, 30)
  await pages.load()
  assert.equal(pages.rows.value.length, 60)
  assert.equal(pages.more.value, false)
  assert.equal(calls.length, 0)
})

test('空结果不显示页码、不请求后续页，重新筛选后可恢复卡片', async () => {
  const { pages, table, context, calls, start } = harness(20, 0)
  assert.equal(table.value.mode, 'empty')
  assert.equal(context.showPage.value, false)
  assert.equal(pages.more.value, false)
  await pages.load()
  assert.equal(calls.length, 0)
  start('B', 27)
  assert.equal(table.value.mode, 'card-list')
  const pending = pages.load()
  assert.equal(calls.length, 1)
  start('C', 0)
  calls[0].resolve({ data: data(rows(21, 7)) })
  await pending
  assert.equal(table.value.mode, 'empty')
  assert.equal(pages.rows.value.length, 0)
  assert.equal(pages.more.value, false)
})

test('超过一个不同城市才显示总计，不把空值、脱敏值、平均值、百分比或去重数相加', () => {
  const fields = [
    count,
    { ...count, id: '3', dataeaseName: 'rate', formatterCfg: { type: 'percent' } },
    { ...count, id: '4', dataeaseName: 'avg', summary: 'avg' },
    { ...count, id: '5', dataeaseName: 'users', summary: 'count_distinct' },
    { ...count, id: '6', dataeaseName: 'masked' },
    { ...count, id: '7', dataeaseName: 'missing' },
    { ...count, id: '8', dataeaseName: 'hidden', hide: true }
  ]
  const records = ['南京市', '南京市', '上海市'].map((city, i) => ({
    city,
    count: ['0.1', '0.2', 0][i],
    rate: 0.1,
    avg: 12,
    users: 90,
    masked: i ? '***' : 12,
    missing: null,
    hidden: 999
  }))
  const resolve = (list, dimension = city) =>
    resolveMobileTable(
      {
        ...chart,
        xAxis: [dimension],
        yAxis: fields,
        data: { fields: [dimension, ...fields], tableRow: list }
      },
      list.length,
      true
    )
  const table = vue.shallowRef(resolve(records.slice(0, 1)))
  const pages = useMobileCardPages(table)
  assert.equal(pages.summary.value, undefined)
  table.value = resolve(records.slice(0, 2))
  assert.equal(pages.summary.value, undefined)
  table.value = resolve(records)
  assert.equal(pages.summary.value.count, 2)
  assert.equal(pages.summary.value.row.count, '0.3')
  for (const key of ['rate', 'avg', 'users', 'masked', 'missing', 'hidden'])
    assert.equal(pages.summary.value.row[key], undefined)
  table.value = resolve(records, { ...city, hide: true })
  assert.equal(pages.summary.value, undefined)
  table.value = resolve(records, { ...city, name: '部门' })
  assert.equal(pages.summary.value, undefined)
})

test('手机列表单批最多十条，不改写 PC、筛选、较小的分页大小或不支持的图表', () => {
  const source = { ...chart, chartExtRequest: { goPage: 3, filter: ['A'] } }
  for (const mode of ['pull', 'page']) {
    const attr = { basicStyle: { tablePageMode: mode, tablePageSize: 50 } }
    const next = mobileCardRequest(source, attr)
    assert.equal(next.chartExtRequest.pageSize, 10)
    assert.equal(next.chartExtRequest.goPage, 1)
    assert.equal(next.chartExtRequest.mobileCityKey, 'city')
    assert.equal(next.customAttr.basicStyle.tablePageMode, 'page')
    assert.equal(next.customAttr.basicStyle.tablePageSize, 10)
    assert.equal(next.chartExtRequest.filter[0], 'A')
    assert.equal(attr.basicStyle.tablePageMode, mode)
    assert.equal(attr.basicStyle.tablePageSize, 50)
  }
  assert.equal(source.chartExtRequest.goPage, 3)
  assert.equal(source.chartExtRequest.mobileCityKey, undefined)
  assert.equal(
    mobileCardRequest(source, { basicStyle: { tablePageMode: 'page', tablePageSize: 3 } })
      .chartExtRequest.pageSize,
    3
  )
  const pivot = { ...source, type: 'table-pivot' }
  assert.equal(mobileCardRequest(pivot, chart.customAttr), pivot)
})

test('无城市维度也能随首批请求全量更新时间，不能把首页时间当作全量时间', () => {
  const date = { id: '9007199254740993', name: '更新时间', dataeaseName: 'stamp', deType: 1 }
  const grouping = { updatedField: date.id }
  const source = { ...chart, xAxis: [date], chartExtRequest: { filter: ['A'] } }
  const query = mobileCardRequest(source, chart.customAttr, grouping)
  assert.equal(query.chartExtRequest.mobileCityKey, undefined)
  assert.equal(query.customAttr.basicStyle.mobileUpdatedField, date.id)
  assert.equal(source.customAttr.basicStyle.mobileUpdatedField, undefined)
  const tableRow = [
    { stamp: '2026-12-10', count: 11 },
    { stamp: '2026-12-08', count: 22 }
  ]
  const render = (field, total, mobileUpdatedAt) =>
    resolveMobileTable(
      {
        ...query,
        xAxis: [field],
        data: { fields: [field, count], tableRow, mobileUpdatedAt }
      },
      total,
      true,
      grouping
    )
  assert.equal(render(date, 20, '2026-12-16').updatedAt, '2026-12-16')
  assert.equal(render(date, 20).updatedAt, undefined)
  assert.equal(render(date, 2).updatedAt, '2026-12-10')
  for (const patch of [{ hide: true }, { desensitized: true }, { id: 'other' }, { deType: 0 }]) {
    const field = { ...date, ...patch }
    const next = mobileCardRequest({ ...source, xAxis: [field] }, chart.customAttr, grouping)
    assert.equal(next.customAttr.basicStyle.mobileUpdatedField, undefined)
    assert.equal(render(field, 20, '2026-12-16').updatedAt, undefined)
  }
})

test('无分组续页不再请求更新时间，总数变化拒绝拼接不同范围的明细', async () => {
  const { calls, pages, table, context } = harness(2, 4)
  const updatedAt = '2026-12-16'
  const stamp = { id: '9', name: '更新时间', dataeaseName: 'stamp', deType: 1 }
  const grouping = { updatedField: stamp.id }
  context.canvasStyleData.value.mobileSetting.groupTotals = { table: grouping }
  const source = {
    ...chart,
    xAxis: [stamp],
    customAttr: { basicStyle: { tablePageMode: 'page', tablePageSize: 2 } },
    data: {
      fields: [stamp, count],
      tableRow: [
        { stamp: '2026-12-10', count: 1 },
        { stamp: '2026-12-11', count: 2 }
      ],
      mobileUpdatedAt: updatedAt
    }
  }
  context.actualChart = source
  table.value = resolveMobileTable(source, 4, true, grouping)
  const request = createQueryScope().createQuery('chart-data').start()
  context.bind(mobileCardRequest(source, source.customAttr, grouping), request)
  request.finish()
  assert.equal(pages.summary.value, undefined)
  const data = {
    fields: [stamp, count],
    tableRow: [
      { stamp: '2026-12-15', count: 3 },
      { stamp: updatedAt, count: 4 }
    ]
  }
  const pending = pages.load()
  assert.equal(calls[0].payload.customAttr.basicStyle.mobileUpdatedField, undefined)
  calls[0].resolve({ totalItems: 5, data })
  await pending
  assert.equal(pages.failed.value, true)
  assert.equal(pages.rows.value.length, 2)
  const retry = pages.load()
  calls[1].resolve({ totalItems: 4, data })
  await retry
  assert.equal(pages.rows.value.length, 4)
  assert.equal(table.value.updatedAt, updatedAt)
})

test('首批含全量统计，不预取城市明细，拒绝残页且重试和追加不重置详情', async () => {
  const { pages, table, calls, start } = harness(20, 42)
  table.value = {
    ...table.value,
    citySummary: { cityKey: 'city', count: 42, total: 42, row: { count: '903', secret: '999' } }
  }
  const summary = pages.summary.value
  assert.equal(summary.count, 42)
  assert.equal(summary.row.count, '903')
  assert.equal(summary.row.secret, undefined)
  await vue.nextTick()
  pages.scroll({ currentTarget: { scrollHeight: 10, clientHeight: 10, scrollTop: 0 } })
  assert.equal(calls.length, 0)
  const second = pages.load()
  assert.equal(calls[0].payload.chartExtRequest.mobileCityKey, undefined)
  calls[0].resolve({ data: data(rows(21, 19)) })
  await second
  assert.equal(pages.failed.value, true)
  const retry = pages.load()
  calls[1].resolve({ data: data(rows(21, 20)) })
  await retry
  await vue.nextTick()
  assert.equal(calls.length, 2)
  assert.equal(pages.summary.value, summary)
  assert.equal(pages.rows.value.length, 40)
  const last = pages.load()
  assert.equal(calls[2].payload.chartExtRequest.goPage, 3)
  calls[2].resolve({ data: data(rows(41, 2)) })
  await last
  assert.equal(pages.rows.value.length, 42)
  assert.equal(pages.summary.value, summary)
  start('B', 1)
  assert.equal(pages.summary.value, undefined)
  assert.equal(pages.rows.value.length, 1)
})

test('跨页统计缺失或城市标识、总条数不一致时只显示明细，不使用本页小计', async () => {
  const { pages, table, calls } = harness(10, 22)
  const valid = { cityKey: 'city', total: 22, count: 22, row: { count: '253' } }
  for (const citySummary of [
    undefined,
    { ...valid, cityKey: 'wrong' },
    { ...valid, total: 9 },
    { ...valid, count: 1 }
  ]) {
    table.value = { ...table.value, citySummary }
    await vue.nextTick()
    assert.equal(pages.summary.value, undefined)
    assert.equal(pages.rows.value.length, 10)
    assert.equal(calls.length, 0)
  }
})

test('非城市列表按需取下一页，城市分页总数发生变化时不发布旧总计', async () => {
  const { pages, table, calls, start } = harness(2, 4)
  table.value = { ...table.value, cityKey: undefined }
  await vue.nextTick()
  assert.equal(calls.length, 0)
  assert.equal(pages.more.value, true)
  assert.equal(pages.summary.value, undefined)
  const pending = pages.load()
  assert.equal(calls.length, 1)
  start('updated')
  calls[0].resolve({ data: data(rows(3, 2)) })
  await pending
  await vue.nextTick()
  assert.equal(calls.length, 1)
  const latest = pages.load()
  assert.equal(calls[1].payload.chartExtRequest.filter[0], 'updated')
  calls[1].resolve({ data: data(rows(3, 2)), totalItems: 5 })
  await latest
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(pages.failed.value, true)
  assert.equal(pages.summary.value, undefined)
  assert.equal(pages.rows.value.length, 2)
})

test('总计行每列汇总设置独立，跨页结果不重复相加，隐藏列和关闭合计列不泄漏', () => {
  const seriesSummary = ['sum', 'avg', 'min', 'max', 'custom', 'sum', 'custom'].map(
    (summary, i) => ({
      field: 'm' + i,
      summary,
      show: i !== 5
    })
  )
  const metrics = seriesSummary.map(({ field }, i) => ({
    ...count,
    id: field,
    dataeaseName: field,
    hide: i === 6
  }))
  const records = [
    { city: '南京市', m0: 3, m1: 10, m2: -10, m3: 4, m4: 3, m5: 8, m6: 100 },
    { city: '上海市', m0: 7, m1: 20, m2: 0, m3: 8, m4: 10, m5: 9, m6: 100 }
  ]
  const model = resolveMobileTable(
    {
      ...chart,
      yAxis: metrics,
      customAttr: { basicStyle: { showSummary: true, seriesSummary } },
      data: { fields: [city, ...metrics], tableRow: records, customSumResult: { m4: 11, m6: 200 } }
    },
    2,
    true
  )
  const pages = useMobileCardPages(vue.shallowRef(model))
  assert.equal(pages.summary.value.count, 2)
  const row = pages.summary.value.row
  assert.deepEqual({ ...row }, { m0: '10', m1: '15', m2: '-10', m3: '8', m4: 11 })
  assert.equal(pages.rows.value[0].m5, 8)
})

test('手机普通表格只在整表无数据时收起，零值、空页、计数失败和 PC 预览保留原展示', () => {
  const context = {
    actualChart: { ...chart, data: data([]) },
    state: { totalItems: 0 },
    mobileTable: vue.shallowRef(null),
    canvasStyleData: { value: { mobileSetting: { metricCards: false } } },
    isMobileDesigner: () => false,
    isMobileReportPreview: () => true,
    inMobile: { value: true },
    showPosition: { value: 'preview' },
    PAGE_CHARTS: ['table-normal', 'table-info'],
    handleTableEmptyStrategy: input => input.data.tableRow,
    resolveMobileTable
  }
  runInNewContext(
    code(fragment('const cardModel =', 'const bindCardPages =') + ';this.update=updateMobileTable'),
    context
  )
  const mode = () => {
    context.update()
    return context.mobileTable.value?.mode
  }
  for (const type of ['table-normal', 'table-info']) {
    context.actualChart.type = type
    assert.equal(mode(), 'empty')
    for (const flag of ['countPending', 'countFailed', 'summaryFailed']) {
      context.state[flag] = true
      assert.equal(mode(), 'table')
      context.state[flag] = false
    }
    context.state.totalItems = 10
    assert.equal(mode(), 'table')
    context.state.totalItems = 0
    context.actualChart.data = data([{ city: 'A', count: 0 }])
    assert.equal(mode(), 'table')
    context.actualChart.data = data([])
  }
  context.actualChart.type = 'table-pivot'
  assert.equal(mode(), 'table')
  context.actualChart.type = 'table-normal'
  context.inMobile.value = false
  assert.equal(mode(), undefined)
})

test('城市总计单页和跨页使用指定分子分母的总计，拒绝累加旧跨页返回的比率', () => {
  const rate = { ...count, id: '3', name: '成交率', dataeaseName: 'rate', summary: 'sum' }
  const other = { ...count, id: '4', name: '比例', dataeaseName: 'precomputed' }
  const records = [
    { city: 'A', count: 1, rate: 0.5, precomputed: 0.2 },
    { city: 'B', count: 9, rate: 9 / 98, precomputed: 0.3 }
  ]
  for (const paged of [true, false]) {
    const model = resolveMobileTable(
      {
        ...chart,
        yAxis: [count, rate, other],
        customAttr: {
          basicStyle: {
            showSummary: true,
            seriesSummary: [
              { field: 'rate', summary: 'ratio', numeratorId: '11', denominatorId: '12' }
            ]
          }
        },
        data: {
          fields: [city, count, rate, other],
          tableRow: paged ? records.slice(0, 1) : records,
          customSumResult: { rate: 0.1 },
          mobileCitySummary: {
            cityKey: 'city',
            total: 2,
            count: 2,
            row: { rate: '0.59', precomputed: '0.5', count: '10' }
          }
        }
      },
      2,
      true
    )
    const pages = useMobileCardPages(vue.shallowRef(model))
    if (paged) pages.reset({ pageSize: 1, total: 2, current: () => true, fetch: assert.fail })
    assert.deepEqual({ ...pages.summary.value.row }, { count: '10', rate: 0.1 })
    assert.equal(pages.rows.value[0].rate, 0.5)
  }
})

test('柜效原公式和 PC 自定义总计覆盖旧手机求和，明细保留原精度，分组阈值可单独指定', () => {
  const branch = { ...city, id: '200', name: '门店', dataeaseName: 'store' }
  const eff = { ...count, id: '3', name: '柜效', dataeaseName: 'eff', summary: '' }
  const list = [
    { store: '甲', eff: 8.63 },
    { store: '乙', eff: 178.62 }
  ]
  const old = {
    basicStyle: { showSummary: false, seriesSummary: [{ field: 'eff', summary: 'sum' }] }
  }
  for (const agg of [false, true]) {
    const field = { ...eff, agg }
    const pc = {
      basicStyle: {
        showSummary: true,
        seriesSummary: agg
          ? []
          : [
              {
                field: 'eff',
                show: true,
                summary: 'custom',
                originName: 'round(sum([1])/sum([2]),2)'
              }
            ]
      }
    }
    const source = {
      ...chart,
      xAxis: [branch],
      yAxis: [field],
      customAttr: mobileTableAttributes(pc, old),
      data: { fields: [branch, field], tableRow: list, customSumResult: { eff: 9.95 } }
    }
    const group = { fieldId: '200', threshold: 1 }
    assert.equal(
      mobileCardRequest(source, source.customAttr, group).chartExtRequest.mobileCityKey,
      'store'
    )
    const table = vue.shallowRef(resolveMobileTable(source, 2, true, group))
    const pages = useMobileCardPages(table)
    assert.equal(pages.summary.value.row.eff, 9.95)
    assert.equal(pages.rows.value[0].eff, 8.63)
    assert.equal(table.value.dimensionLabel, '门店')
    table.value = resolveMobileTable(source, 2, true, { ...group, threshold: 2 })
    assert.equal(pages.summary.value, undefined)
    table.value = resolveMobileTable(
      { ...source, data: { ...source.data, customSumResult: {} } },
      2,
      true,
      group
    )
    assert.equal(pages.summary.value.row.eff, undefined)
  }
})
