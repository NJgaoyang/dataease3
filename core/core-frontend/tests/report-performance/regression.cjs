const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')
const { webcrypto } = require('node:crypto')

const setup = (browser = false) => {
  const requests = []
  let generation = 1
  let token = 'session'
  let link = false
  let clock = 0
  const timers = new Map()
  let timerId = 0
  const frames = []
  const context = {
    setTimeout: (fn, delay) => { const id = ++timerId; timers.set(id, { fn, at: clock + delay }); return id },
    clearTimeout: id => timers.delete(id),
    ...(browser ? { window: {}, requestAnimationFrame: fn => frames.push(fn) } : {}),
    exports: {},
    crypto: webcrypto,
    performance: { now: () => clock },
    require: name => ({
      '@/utils/authSessionScope': { captureAuthScope: () => {
        const own = generation
        return () => own === generation
      } },
      '@/hooks/web/useCache': { useCache: () => ({ wsCache: { get: () => token } }) },
      '@/utils/utils': { isLink: () => link },
      '@/config/axios': { default: { post: async config => { requests.push(config) } }, __esModule: true }
    }[name])
  }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/reportPerformance.ts', 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, esModuleInterop: true }
  }).outputText, context)
  return { ...context.exports, requests,
    advance: value => { clock += value }, invalidate: () => { generation++ },
    frame: () => frames.splice(0).forEach(fn => fn()),
    flushTimers: async () => {
      for (const [id, task] of [...timers]) {
        if (task.at <= clock && timers.delete(id)) await task.fn()
      }
    },
    guest: () => { link = true }, logout: () => { token = null }
  }
}
const settle = () => new Promise(resolve => setImmediate(resolve))

test('one report completion sends one authenticated, bounded trace and elapsed time', async () => {
  const m = setup()
  const finish = m.beginReportPerformance('1234567890123456789')
  const trace = m.reportTrace('1234567890123456789')
  assert.match(trace, /^[a-f0-9]{32}$/)
  m.advance(425)
  finish(true, { canvasResponse: 300, canvasInstall: 125 })
  finish(false)
  await settle()
  assert.equal(m.requests.length, 0)
  m.advance(500)
  await m.flushTimers()
  await settle()
  assert.equal(m.requests.length, 1)
  assert.equal(m.requests[0].url, '/community/performance/client')
  const [record] = m.requests[0].data
  assert.equal(record.kind, 'REPORT')
  assert.equal(record.reportId, '1234567890123456789')
  assert.equal(record.trace, trace)
  assert.equal(record.elapsedMs, 425)
  assert.equal(record.success, true)
  assert.equal(record.stages.canvasResponse, 300)
})

test('reopening a report replaces its trace; stale sessions and share visitors never publish', async () => {
  const m = setup()
  const old = m.beginReportPerformance('1')
  const oldTrace = m.reportTrace('1')
  const current = m.beginReportPerformance('1')
  assert.notEqual(m.reportTrace('1'), oldTrace)
  old(true)
  m.advance(100)
  m.invalidate()
  current(true)
  await settle()
  assert.equal(m.requests.length, 0)
  assert.equal(m.reportTrace('1'), undefined)
  m.guest()
  assert.equal(m.beginReportPerformance('2'), undefined)
  m.logout()
  assert.equal(m.beginReportPerformance('3'), undefined)
})

test('chart stages and first screen use real completion times, not collection delay', async () => {
  const m = setup(true)
  const completeReport = m.beginReportPerformance('100')
  m.advance(10)
  const id = m.beginChartPerformance('100', '200', 5, true)
  m.advance(5)
  m.chartRequestStarted(id)
  m.advance(20)
  m.chartRequestDispatched(id)
  m.advance(80)
  const backendId = 'ab'.repeat(16)
  m.chartResponseReceived(id, backendId, true, 55)
  m.advance(8)
  m.chartResponseDecoded(id)
  m.advance(30)
  m.finishChartPerformance(id, () => true)
  completeReport(true)
  m.advance(16)
  m.frame()
  m.advance(16)
  m.frame()
  m.advance(350)
  await m.flushTimers()
  m.advance(500)
  await m.flushTimers()
  await settle()
  const events = m.requests.flatMap(r => r.url.endsWith('/client') ? r.data : [])
  const chart = events.find(e => e.kind === 'CHART_CLIENT')
  const first = events.find(e => e.kind === 'FIRST_PAINT')
  assert.equal(chart.queryId, backendId)
  assert.equal(chart.elapsedMs, 148)
  for (const [key, value] of Object.entries({ viewport: 5, prepare: 5, queue: 20, response: 80, server: 55, responseOther: 25, decode: 8, render: 30, paint: 32 }))
    assert.equal(chart.stages[key], value, key)
  assert.equal(first.elapsedMs, 185)
  assert.equal(first.stages.charts, 1)
  assert.equal(first.success, true)
})

test('stale or cancelled chart measurements cannot be published', async () => {
  const m = setup(true)
  m.beginReportPerformance('100')
  const first = m.beginChartPerformance('100', '200', 0, true)
  m.cancelChartPerformance(first)
  m.finishChartPerformance(first, () => true)
  const second = m.beginChartPerformance('100', '200', 0, true)
  m.finishChartPerformance(second, () => true)
  m.invalidate()
  m.frame()
  m.frame()
  m.advance(2000)
  await m.flushTimers()
  assert.equal(m.requests.length, 0)
})

test('native prepared query skips duplicate full clone but encoded axes are detached', () => {
  const context = { exports: {} }
  const code = ts.transpileModule(fs.readFileSync('src/utils/chartRequestSnapshot.ts', 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS }
  }).outputText
  vm.runInNewContext(code, context)
  const { markChartRequestSnapshot, rendererChartRequest, copyChartQueryAxes } = context.exports
  const config = { xAxis: [{ originName: 'raw', sort: 'asc' }], customAttr: { a: 1 } }
  assert.notEqual(rendererChartRequest(config), config)
  const snapshot = markChartRequestSnapshot(structuredClone(config))
  assert.equal(rendererChartRequest(snapshot), snapshot)
  const payload = { ...snapshot }
  copyChartQueryAxes(payload, ['xAxis'])
  payload.xAxis[0].originName = 'encoded'
  payload.xAxis[0].sort = 'desc'
  assert.equal(snapshot.xAxis[0].originName, 'raw')
  assert.equal(snapshot.xAxis[0].sort, 'asc')
})

test('performance monitoring page compiles as a Vue single-file component', () => {
  const { parse, compileScript, compileTemplate } = require('@vue/compiler-sfc')
  const filename = 'src/views/pages/performance/index.vue'
  const { descriptor, errors } = parse(fs.readFileSync(filename, 'utf8'), { filename })
  assert.deepEqual(errors, [])
  const script = compileScript(descriptor, { id: filename })
  const template = compileTemplate({
    source: descriptor.template.content, filename, id: filename,
    compilerOptions: { bindingMetadata: script.bindings, expressionPlugins: ['typescript'] }
  })
  assert.deepEqual(template.errors, [])
})

test('detail list preserves timing hierarchy and separates paint from total', () => {
  const source = fs.readFileSync('src/views/pages/performance/index.vue', 'utf8')
  const code = source.slice(source.indexOf('const stageLabels:'), source.indexOf('const formatTime ='))
  const context = { computed: fn => ({ get value() { return fn() } }), selected: { value: { kind: 'CHART_CLIENT', elapsedMs: 1581, timingJson: JSON.stringify({ response: 1469, server: 776, responseOther: 693, render: 72, paint: 19 }) } } }
  vm.runInNewContext(ts.transpileModule(code + '\nthis.list = detailRows', { compilerOptions: { target: ts.ScriptTarget.ES2020 } }).outputText, context)
  const rows = context.list.value
  assert.equal(rows.find(r => r.key === 'response').nested, false)
  assert.equal(rows.find(r => r.key === 'server').nested, true)
  assert.equal(rows.find(r => r.key === 'responseOther').nested, true)
  assert.match(rows.find(r => r.key === 'paint').note, /不计入总耗时/)
  assert.equal(rows.find(r => r.key === 'queue').value, undefined)
  context.selected.value = { kind: 'SQL', executeMs: 65, rows: 24 }
  assert.equal(context.list.value.find(r => r.key === 'rows').unit, '行')
})

test('deferred pagination is explicit and count errors preserve the visible page', () => {
  const source=fs.readFileSync('src/views/chart/components/views/components/ChartComponentS2.vue','utf8')
  assert.match(source,/paginationCountPending === true/)
  assert.match(source,/paginationCountPending !== false/)
  assert.match(source,/request\.fork\('chart-page-count'\)/)
  assert.match(source,/if \(!request\.isCurrent\(\)\) return/)
  assert.match(source,/if \(request\.isCurrent\(\)\) state\.countFailed = true/)
  assert.match(source,/正在统计总记录数/)
  assert.match(source,/v-if="!state\.countPending/)
  const {parse,compileScript,compileTemplate}=require('@vue/compiler-sfc')
  const filename='src/views/chart/components/views/components/ChartComponentS2.vue'
  const {descriptor,errors}=parse(source,{filename})
  assert.deepEqual(errors,[])
  const script=compileScript(descriptor,{id:filename})
  const template=compileTemplate({source:descriptor.template.content,filename,id:filename,compilerOptions:{bindingMetadata:script.bindings,expressionPlugins:['typescript']}})
  assert.deepEqual(template.errors,[])
})

test('mobile timing includes the click and parallel module and authorization waits only once', async () => {
  const m = setup()
  m.advance(180)
  const finish = m.beginReportPerformance('123', 10)
  m.advance(60)
  finish(true, { queue: 20, prepare: 150, auth: 90, canvasResponse: 60 })
  m.advance(500)
  await m.flushTimers()
  await settle()
  const [record] = m.requests[0].data
  assert.equal(record.elapsedMs, 230)
  assert.equal(record.stages.prepare, 150)
  assert.equal(record.stages.auth, 90)
})
