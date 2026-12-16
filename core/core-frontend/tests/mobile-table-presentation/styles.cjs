const { test } = module.require('node:test')
const assert = module.require('node:assert/strict')
const { readFileSync } = module.require('node:fs')
const { runInNewContext } = module.require('node:vm')
const { fixtureScript } = module.require('../mobile-config-message/harness.cjs')
const ts = module.require('typescript')
const api = {}
const source = readFileSync('src/utils/mobileTablePresentation.ts', 'utf8')
runInNewContext(
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText,
  { exports: api }
)
const { primaryMetricOptions, metricCardLayout, resolveMobileTable } = api
const field = (id, name, options = {}) => ({
  id,
  name,
  dataeaseName: 'key' + id,
  deType: 2,
  ...options
})
const city = field('c', '城市', { deType: 0 })
const count = field('9007199254740992', '用户数')
const focus = field('9007199254740993', '渠道', { chartShowName: '渠道人数' })
const hidden = field('h', '隐藏', { hide: true })
const chart = {
  id: 'chart',
  title: '用户',
  type: 'table-normal',
  xAxis: [city],
  yAxis: [count, focus, hidden],
  data: {
    fields: [city, count, focus, hidden],
    tableRow: [{ keyc: '南京市', ['key' + count.id]: 568, ['key' + focus.id]: 0, keyh: 99 }]
  }
}
const settings = {
  metricCards: true,
  metricCardStyle: 'focus',
  primaryMetrics: { chart: focus.id, second: count.id }
}

test('B 按表和字段 ID 选择，可见字段改名或调序不影响选择，零值保留且不重复展示', () => {
  const { measures } = resolveMobileTable(chart, 1, true)
  const layout = metricCardLayout(measures, settings, 'chart')
  assert.equal(layout.primary.label, '渠道人数')
  assert.equal(layout.measures.length, 1)
  assert.equal(layout.measures[0].id, count.id)
  const renamed = [{ ...measures[1], label: '改名' }, measures[0]]
  assert.equal(metricCardLayout(renamed, settings, 'chart').primary.label, '改名')
  assert.equal(metricCardLayout(renamed, settings, 'second').primary.id, count.id)
  assert.equal(metricCardLayout(measures, settings, 'unconfigured').primary.id, count.id)
  assert.equal(measures.length, 2)
})
test('已隐藏、已删除或无权限的指标不能成为核心，单指标无重复明细，A/C 和旧报表不提取核心', () => {
  const { measures } = resolveMobileTable(
    { ...chart, yAxis: [count, { ...focus, hide: true }, hidden] },
    1,
    true
  )
  const layout = metricCardLayout(measures, settings, 'chart')
  assert.equal(layout.primary.id, count.id)
  assert.equal(layout.measures.length, 0)
  assert.equal(metricCardLayout([], settings, 'chart').primary, undefined)
  for (const style of ['color', 'simple']) {
    const result = metricCardLayout(measures, { ...settings, metricCardStyle: style }, 'chart')
    assert.equal(result.style, style)
    assert.equal(result.measures, measures)
    assert.equal(result.primary, undefined)
  }
  assert.equal(metricCardLayout(measures, { metricCards: true }, 'chart').style, 'color')
  assert.equal(metricCardLayout(measures, undefined, 'chart').style, 'plain')
})
test('设计器只提供可用的汇总指标和数值明细，不列出隐藏列、维度、排名与不支持的表', () => {
  const rank = field('r', '排名')
  const info = {
    ...chart,
    type: 'table-info',
    xAxis: [city, count, focus, rank, hidden],
    yAxis: []
  }
  const withSummary = view => ({ ...view, customAttr: { basicStyle: { showSummary: true } } })
  for (const view of [chart, info, withSummary(chart), withSummary(info)]) {
    assert.deepEqual(
      Array.from(primaryMetricOptions(view), x => x.label),
      ['用户数', '渠道人数']
    )
  }
  for (const extra of [
    { type: 'table-pivot' },
    { drill: true },
    { customAttr: { tableHeader: { headerGroup: true } } },
    { xAxis: [field('i', '图片', { deType: 7 })] }
  ]) {
    assert.equal(primaryMetricOptions({ ...chart, ...extra }).length, 0)
  }
})
test('PC 预览即时同步，Tab 子表独立选择，切换样式保留选择并可恢复自动', () => {
  const posted = []
  const context = {
    primaryMetricOptions,
    parseJson: v => (typeof v === 'string' ? JSON.parse(v) : v),
    URL,
    document: { baseURI: 'https://editor.example/app/' }
  }
  runInNewContext(
    fixtureScript() + ';Object.assign(fixture,{metricTables,changeCardStyle,changePrimaryMetric})',
    context
  )
  const f = context.fixture
  f.newWindow.value = { contentWindow: { postMessage: msg => posted.push(msg) } }
  f.state.canvasStyleData.value.mobileSetting = { metricCards: true }
  f.state.componentData.value.push(
    {
      id: 'tabs',
      component: 'DeTabs',
      inMobile: true,
      propValue: [{ componentData: [{ id: 'second' }] }]
    },
    { id: 'pc', inMobile: false }
  )
  f.state.canvasViewInfo.value = {
    chart,
    second: {
      ...chart,
      id: 'second',
      customStyle: JSON.stringify({ text: { mobileTitle: '用户日报统计' } })
    },
    pc: chart
  }
  f.handler({
    source: f.newWindow.value.contentWindow,
    origin: f.origin.value,
    data: { type: 'panelInit' }
  })
  assert.deepEqual(
    Array.from(f.metricTables.value, x => x.id),
    ['chart', 'second']
  )
  assert.equal(f.metricTables.value[1].title, '用户日报统计')
  f.changeCardStyle('focus')
  f.changePrimaryMetric('chart', focus.id)
  f.changePrimaryMetric('second', count.id)
  f.changeCardStyle('simple')
  f.changeCardStyle('focus')
  assert.equal(posted.at(-1).type, 'setCanvasStyle')
  const saved = posted.at(-1).value.mobileSetting
  assert.equal(saved.metricCardStyle, 'focus')
  assert.equal(saved.primaryMetrics.chart, focus.id)
  assert.equal(saved.primaryMetrics.second, count.id)
  f.state.canvasStyleData.value.mobileSetting = JSON.parse(JSON.stringify(saved))
  assert.equal(f.metricTables.value[0].selected, focus.id)
  f.changePrimaryMetric('chart', '')
  assert.equal(f.metricTables.value[0].selected, '')
  assert.equal(f.metricTables.value[1].selected, count.id)
  assert.equal(saved.primaryMetrics.chart, focus.id)
  assert.equal(f.events.filter(x => x === 'style').length, 6)
})

test('实际卡片模板能切换三种样式，核心数值沿用格式，隐藏字段和重复核心不进入明细', async () => {
  const { parse, compileScript } = module.require('@vue/compiler-sfc')
  const vue = module.require('vue')
  const { renderToString } = module.require('@vue/server-renderer')
  const filename = 'src/views/chart/components/views/components/MobileMetricRows.vue'
  const { descriptor } = parse(readFileSync(filename, 'utf8'), { filename })
  const compiled = compileScript(descriptor, { id: 'mobile-metric-rows', inlineTemplate: true })
  const exports = {}
  runInNewContext(
    ts.transpileModule(compiled.content, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
    }).outputText,
    {
      exports,
      require: name => {
        if (name === 'vue') return vue
        if (name === '@/hooks/web/useI18n') return { useI18n: () => ({ t: key => key }) }
        assert.equal(name, '@/utils/mobileTablePresentation')
        return api
      }
    }
  )
  const table = resolveMobileTable(chart, 1, true)
  const render = metricCardStyle =>
    renderToString(
      vue.h(exports.default, {
        table,
        rows: table.rows,
        chartId: chart.id,
        settings: { ...settings, metricCardStyle },
        formatValue: (row, field) => (field.measure ? row[field.key] + '人' : row[field.key])
      })
    )
  for (const style of ['color', 'focus', 'simple']) {
    const html = await render(style)
    assert.match(html, /城市：南京市/)
    assert.equal(html.includes('primary-metric'), style === 'focus')
    assert.equal(html.includes('skyline'), style === 'focus')
    assert.equal(html.match(/渠道人数/g).length, 1)
    assert.match(html, /0人/)
    assert.match(html, /568人/)
    assert.doesNotMatch(html, /隐藏|99人/)
  }
})
