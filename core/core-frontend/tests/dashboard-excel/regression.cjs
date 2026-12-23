const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')

function load(file, imports) {
  const code = ts.transpileModule(
    fs.readFileSync(path.resolve(__dirname, '../../src', file), 'utf8'),
    {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
    }
  ).outputText
  const api = {}
  new Function('exports', 'require', code)(api, name => imports[name] || {})
  return api
}

function fixture() {
  const submissions = []
  const ids = ['9007199254740993', '9007199254740994', '9007199254740995']
  const city = {
    id: 'city',
    displayType: '0',
    selectValue: '杭州',
    checkedFields: ids,
    checkedFieldsMap: Object.fromEntries(ids.map((id, i) => [id, 'city' + i]))
  }
  const date = {
    ...city,
    id: 'date',
    displayType: '1',
    timeGranularity: 'datetime',
    selectValue: new Date(2026, 11, 22),
    checkedFieldsMap: Object.fromEntries(ids.map((id, i) => [id, 'date' + i]))
  }
  const chart = id => ({ component: 'UserView', id, innerType: 'table-normal', isShow: true })
  const tabs = (id, propValue) => ({ component: 'DeTabs', innerType: 'DeTabs', id, propValue })
  const canvas = {
    dvInfo: { id: '123', name: '日报', type: 'dashboard' },
    canvasStyleData: { dashboard: { resultMode: 'custom', resultCount: 500 } },
    componentData: [
      { component: 'VQuery', id: 'filters', propValue: [city, date] },
      tabs('users', [
        { title: '在租用户统计', componentData: [chart(ids[0])] },
        {
          title: '用户日报统计',
          componentData: [{ component: 'Group', propValue: [chart(ids[1])] }]
        },
        { title: '隐藏', hidden: true, componentData: [chart('4')] }
      ]),
      tabs('orders', [{ title: '收入统计', componentData: [chart(ids[2])] }]),
      { ...chart('5'), dashboardHidden: true },
      { ...chart('6'), isShow: false },
      { ...chart('7'), category: 'hidden' },
      chart(ids[0]),
      chart('8')
    ],
    canvasViewInfo: Object.fromEntries(
      [...ids, '4', '5', '6', '7', '8'].map(id => [
        id,
        {
          id,
          tableId: id,
          title: '汇总表',
          dataFrom: id === '8' ? 'template' : 'dataset',
          chartExtRequest: { filter: ['stale'] },
          data: { tableRow: [['private']] }
        }
      ])
    )
  }
  const filters = load('hooks/web/useFilter.ts', {
    '@/store/modules/data-visualization/dvMain': { dvMainStoreWithOut: () => ({}) },
    pinia: { storeToRefs: () => ({}) },
    '@/custom-component/v-query/fixed-time-value': { readFixedTimeValue: val => val }
  })
  let allowed = true
  const api = load('utils/dashboardExcel.ts', {
    '@/hooks/web/useI18n': { useI18n: () => ({ t: v => v }) },
    '@/hooks/web/useFilter': filters,
    '@/utils/utils': { shareAllows: bit => bit === 2 && allowed },
    '@/views/chart/components/js/util': {
      getChartExcelTitle: name => name,
      submitExcelDownload: request => submissions.push(request)
    }
  })
  return {
    ...api,
    ids,
    canvas,
    city,
    date,
    submissions,
    revoke: () => {
      allowed = false
    }
  }
}

test('dashboard sends one workbook in tab order with current filters for every unmounted chart', () => {
  const { canvas, downloadDashboardExcel, submissions, ids, city, date } = fixture()
  downloadDashboardExcel(canvas)
  assert.equal(submissions.length, 1)
  const request = submissions[0]
  assert.equal(request.viewId, ids[0])
  assert.deepEqual(
    request.sheets.map(s => s.sheetName),
    ['在租用户统计', '用户日报统计', '收入统计']
  )
  assert.deepEqual(
    request.sheets.map(s => s.viewId),
    ids
  )
  for (const [i, sheet] of request.sheets.entries()) {
    const { filter, resultCount } = sheet.chartExtRequest
    assert.equal(resultCount, 500)
    assert.equal(filter[0].fieldId, 'city' + i)
    assert.deepEqual(filter[0].value, ['杭州'])
    assert.equal(filter[1].fieldId, 'date' + i)
    assert.deepEqual(filter[1].value, [+date.selectValue, +date.selectValue])
  }
  assert.doesNotMatch(JSON.stringify(request), /private|stale/)
  city.selectValue = '南京'
  downloadDashboardExcel(canvas)
  assert.deepEqual(submissions[1].sheets[1].chartExtRequest.filter[0].value, ['南京'])
})

test('chart menu stays inside its own tab group and a revoked share cannot submit', () => {
  const { canvas, dashboardCharts, downloadDashboardExcel, submissions, ids, revoke } = fixture()
  const group = dashboardCharts(canvas, ids[1])
  downloadDashboardExcel(canvas, group)
  assert.deepEqual(
    submissions[0].sheets.map(s => s.viewId),
    ids.slice(0, 2)
  )
  assert.deepEqual(dashboardCharts(canvas, 'unknown'), [])
  revoke()
  downloadDashboardExcel(canvas)
  assert.equal(submissions.length, 1)
})

test('日报的多个 Tab 组按布局顺序导出 10 张表，切换当前页签不改变范围', () => {
  const { canvas, dashboardCharts, downloadDashboardExcel, submissions } = fixture()
  const titles = [
    ['收入统计', '订单统计', '电池配比'],
    ['在租用户统计', '电柜健康', '订单日报数据'],
    ['退租用户统计', '电池数据统计', '新增用户统计', '用户日报数据']
  ]
  canvas.canvasViewInfo = {}
  let seq = 0
  canvas.componentData = titles.map((group, i) => ({
    id: 'group' + i,
    component: 'DeTabs',
    editableTabsValue: 'tab0',
    propValue: group.map((title, j) => {
      const id = String(9007199254740993n + BigInt(seq++))
      canvas.canvasViewInfo[id] = { id, tableId: '1001', title: '汇总表', dataFrom: 'dataset' }
      return { name: 'tab' + j, title, componentData: [{ component: 'UserView', id }] }
    })
  }))
  downloadDashboardExcel(canvas)
  canvas.componentData[2].editableTabsValue = 'tab2'
  const current = canvas.componentData[2].propValue[2].componentData[0].id
  downloadDashboardExcel(canvas, dashboardCharts(canvas, current))
  assert.deepEqual(
    submissions[0].sheets.map(sheet => sheet.sheetName),
    titles.flat()
  )
  assert.deepEqual(
    submissions[1].sheets.map(sheet => sheet.sheetName),
    titles[2]
  )
  assert.equal(new Set(submissions[0].sheets.map(sheet => sheet.viewId)).size, 10)
})
