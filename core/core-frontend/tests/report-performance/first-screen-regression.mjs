import assert from 'node:assert/strict'
import fs from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import { test } from 'node:test'
import { webcrypto } from 'node:crypto'
import * as axios from 'axios'

const tablePair = () => ({
  dvInfo: { id: '10', type: 'dashboard' },
  canvasViewInfo: { 21: { type: 'table-normal' }, 22: { type: 'bar' } }
})

test('direct first requests require a current, visible desktop preview with exactly two native charts and a table', () => {
  const { m, timers, access } = preview()
  const begin = (canvas, visible = true) => {
    m.beginReportPerformance(10)
    return m.beginChartPerformance(10, 21, 0, visible, canvas)
  }
  const pair = tablePair()
  for (const canvas of [
    undefined,
    { ...pair, dvInfo: { id: '10', type: 'dataV' } },
    { ...pair, dvInfo: { id: '11', type: 'dashboard' } },
    { ...pair, canvasViewInfo: { 21: pair.canvasViewInfo[21] } },
    { ...pair, canvasViewInfo: { ...pair.canvasViewInfo, 23: { type: 'pie' } } },
    { ...pair, canvasViewInfo: { ...pair.canvasViewInfo, 21: { type: 'line' } } },
    { ...pair, canvasViewInfo: { ...pair.canvasViewInfo, 22: { type: 'bar', isPlugin: true } } }
  ]) {
    assert.equal(m.preferDirectFirst(begin(canvas), 10, 21), false)
  }
  assert.equal(m.preferDirectFirst(begin(pair, false), 10, 21), false)
  const old = begin({ ...pair, canvasViewInfo: { ...pair.canvasViewInfo, 23: { type: 'VQuery' } } })
  assert.equal(m.preferDirectFirst(old, 10, 21), true)
  assert.equal(m.preferDirectFirst(old, 10, 22), false)
  const finish = m.beginReportPerformance(10)
  assert.equal(m.preferDirectFirst(old, 10, 21), false)
  finish(true)
  timers.get(350)()
  const late = m.beginChartPerformance(10, 21, 0, true, pair)
  assert.equal(m.preferDirectFirst(late, 10, 21), false)
  const current = begin(pair)
  access.current = false
  assert.equal(m.preferDirectFirst(current, 10, 21), false)
})

// Exercise the real chart API, scheduler and query generation with a local transport.
const preview = () => {
  const timers = new Map()
  const calls = []
  const capabilities = { chartQueryBatch: true, chartQueryProgressive: true }
  const access = { mobile: false, proxy: false, current: true }
  const reply = (path, data) => {
    calls.push([path, data.id, data.paginationCountMode])
    return { code: 0, data: { id: data.id } }
  }
  const modules = {
    axios,
    '@/utils/authSessionScope': { captureAuthScope: () => () => access.current },
    '@/config/axios/policyRuntime': { policyRuntimeBlocked: () => false },
    '@/hooks/web/useCache': {
      useCache: () => ({
        wsCache: { get: k => (k === 'user.proxyInfo' ? access : k === 'user.token') }
      })
    },
    '@/store/modules/app': { useAppStoreWithOut: () => ({ communityCapabilities: capabilities }) },
    '@/store/modules/embedded': { useEmbedded: () => ({}) },
    '@/utils/utils': { isLink: () => false, isMobile: () => access.mobile },
    '@/utils/chartPerformance': { chartClock: () => 0, recordChartTiming: () => undefined },
    '@/utils/CalculateFields': {
      originNameHandleWithArr: () => undefined,
      originNameHandleBackWithArr: () => undefined
    },
    '@/config/axios': { default: { post: async ({ data }) => reply('direct', data) } },
    '@/utils/chartStreamTransport': { createChartStreamTransport: () => undefined },
    '@/utils/chartBatcher': {
      createChartBatcher: () => ({ run: async data => reply('batch', data) })
    }
  }
  const load = file => {
    const context = {
      exports: {},
      require: name => modules[name],
      AbortController,
      crypto: webcrypto,
      performance,
      setTimeout: (callback, delay) => timers.set(delay, callback),
      clearTimeout,
      window: { location: { hash: '#preview' } }
    }
    vm.runInNewContext(
      ts.transpileModule(fs.readFileSync('src/' + file + '.ts', 'utf8'), {
        compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS }
      }).outputText,
      context
    )
    return context.exports
  }
  const m = load('utils/reportPerformance')
  modules['@/utils/reportPerformance'] = m
  modules['@/utils/chartRequestSnapshot'] = load('utils/chartRequestSnapshot')
  modules['@/utils/chartRequestScheduler'] = load('utils/chartRequestScheduler')
  const { getData } = load('api/chart')
  const scope = load('config/axios/queryScope').createQueryScope()
  const query = scope.createQuery('chart')
  m.beginReportPerformance(10)
  const canvas = tablePair()
  const chart = id => ({
    ...canvas.canvasViewInfo[id],
    id,
    sceneId: 10,
    tableId: 30,
    monitorQueryId: m.beginChartPerformance(10, id, 0, true, canvas)
  })
  const page = { ...chart(21), paginationCountMode: 'defer' }
  const run = (data, request) => getData(data, request, true, true)
  return { m, timers, calls, capabilities, access, scope, query, page, chart, run }
}

test('both initial charts and the matching count fork use single requests without changing the snapshot', async () => {
  const { calls, scope, query, page, chart, run } = preview()
  const req = query.start()
  await Promise.all([run(page, req), run(chart(22), scope.createQuery('chart').start())])
  assert.equal(page.paginationCountMode, 'defer')
  const count = { ...page, paginationCountMode: 'only', monitorQueryId: 'other' }
  await run(count, req.fork('chart-page-count'))
  await run(count, query.start().fork('chart-page-count'))
  assert.deepEqual(calls, [
    ['direct', 21, 'defer-first'],
    ['direct', 22, undefined],
    ['direct', 21, 'only'],
    ['batch', 21, 'only']
  ])
})

test('mobile, proxy, stream, classic batch and canceled requests retain their existing paths', async () => {
  const { calls, access, capabilities, query, page, run } = preview()
  access.mobile = true
  await run(page, query.start())
  access.mobile = false
  access.proxy = true
  await run(page, query.start())
  access.proxy = false
  capabilities.chartQueryStream = true
  await run(page, query.start())
  capabilities.chartQueryStream = false
  capabilities.chartQueryProgressive = false
  await run(page, query.start())
  capabilities.chartQueryProgressive = true
  const canceled = run(page, query.start())
  query.invalidate()
  await assert.rejects(canceled, { name: 'CanceledError' })
  assert.deepEqual(calls, [
    ['batch', 21, 'defer'],
    ['direct', 21, 'defer'],
    ['batch', 21, 'defer'],
    ['batch', 21, 'defer']
  ])
})
