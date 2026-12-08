// Run: node --test tests/chart-performance/regression.cjs
const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { CanceledError } = require('axios')
const root = path.resolve(__dirname, '../..')
const read = file => fs.readFileSync(path.join(root, file), 'utf8')
const load = (file, globals = {}) => {
  const context = { exports: {}, require, ...globals }
  vm.runInNewContext(ts.transpileModule(read(file), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  return context.exports
}
const flush = () => new Promise(resolve => setImmediate(resolve))

for (const capacity of [4, 6]) {
  test('preview scheduler limits concurrency to ' + capacity + ' without waiting for slow charts', async () => {
    const { createChartRequestScheduler } = load('src/utils/chartRequestScheduler.ts')
    const scheduler = createChartRequestScheduler(() => capacity)
    const started = []
    const releases = []
    const requests = Array.from({ length: capacity + 2 }, (_, i) => {
      const controller = new AbortController()
      return scheduler.run(controller.signal, () => new Promise(resolve => {
        started.push(i)
        releases[i] = resolve
      }))
    })
    await flush()
    assert.equal(started.length, capacity)
    releases[1]('fast')
    assert.equal(await requests[1], 'fast')
    await flush()
    assert.equal(started.length, capacity + 1)
    // The first slow query is still pending; a different chart has already completed.
    releases[capacity]('next')
    assert.equal(await requests[capacity], 'next')
    await flush()
    releases.forEach(resolve => resolve('done'))
    await Promise.all(requests)
  })
}

test('a cancelled queued query never dispatches, and failures do not block later work', async () => {
  const { createChartRequestScheduler } = load('src/utils/chartRequestScheduler.ts')
  const scheduler = createChartRequestScheduler(() => 1)
  let release
  const first = scheduler.run(new AbortController().signal, () => new Promise((_, reject) => {
    release = reject
  }))
  const second = new AbortController()
  const cancelled = scheduler.run(second.signal, () => assert.fail('cancelled query dispatched'))
  const third = scheduler.run(new AbortController().signal, async () => 'ok')
  const cancellation = assert.rejects(cancelled, CanceledError)
  const failure = assert.rejects(first, /failure/)
  second.abort()
  await cancellation
  await flush()
  release(new Error('failure'))
  await failure
  assert.equal(await third, 'ok')
})

test('short queries never show a spinner while the request lock stays authoritative', () => {
  let observer, cleanup, nextId = 0
  const timers = new Map()
  const busy = { value: false }
  const { useDelayedChartLoading } = load('src/hooks/web/useDelayedChartLoading.ts', {
    require: name => {
      assert.equal(name, 'vue')
      return {
        ref: value => ({ value }),
        watch: (_, callback) => { observer = callback },
        onBeforeUnmount: callback => { cleanup = callback }
      }
    },
    setTimeout: callback => { timers.set(++nextId, callback); return nextId },
    clearTimeout: id => timers.delete(id)
  })
  const visible = useDelayedChartLoading(busy)
  const setBusy = value => { busy.value = value; observer(value) }
  setBusy(true)
  assert.equal(busy.value, true)
  assert.equal(visible.value, false)
  setBusy(false)
  assert.equal(timers.size, 0)
  assert.equal(visible.value, false)
  setBusy(true)
  timers.forEach(callback => callback())
  assert.equal(visible.value, true)
  setBusy(false)
  assert.equal(visible.value, false)
  setBusy(true)
  cleanup()
  assert.equal(timers.size, 0)
})

test('first mount flushes query debounce and only display state is delayed', () => {
  const view = read('src/views/chart/components/views/index.vue')
  assert.match(view, /queryData\(!showPosition\.value\.includes\('viewDialog'\)\)[\s\S]{0,150}queryData\.flush\(\)/)
  assert.match(view, /useDelayedChartLoading\(loading\)/)
  assert.match(view, /loadingVisible\.value/)
  assert.match(view, /useChartViewportLoad\(chartAreaRef, viewportLoadEnabled, loading,/)
  assert.match(view, /version !== chartQueryVersion/)
  const api = read('src/api/chart.ts')
  assert.match(api, /captureAuthScope\(\)/)
  assert.match(api, /sameSession\(\) &&/)
  assert.match(api, /route === window\.location\.hash &&/)
  assert.match(api, /url: '\/chartData\/getData'/)
  assert.match(api, /delete query\.data/)
  assert.doesNotMatch(api, /const query = data\b/)
})

test('render reuse is fail-closed on config changes, and S2 checks the live runtime', () => {
  const g2 = read('src/views/chart/components/js/panel/types/impl/g2.ts')
  assert.match(g2, /!isEqual\(previousConfig, nextConfig\)/)
  const plot = read('src/views/chart/components/views/components/ChartComponentG2Plot.vue')
  assert.match(plot, /\(autoRefresh \|\| dataReady\)/)
  const s2 = read('src/views/chart/components/views/components/ChartComponentS2.vue')
  assert.match(s2, /chartRuntime\.instance === myChart/)
  assert.match(s2, /isEqual\(lastRenderedChart, actualChart\)/)
  assert.match(s2, /isEqual\(lastRenderedPageInfo, state\.pageInfo\)/)
  assert.match(s2, /const rankMaximum = computed/)
})

test('serial render queue never overlaps sheet mutation and recovers after failure', async () => {
  const { createSerialRenderQueue } = load('src/utils/serialRenderQueue.ts')
  const queue = createSerialRenderQueue()
  const events = []
  let release
  const first = queue.run(async () => {
    events.push('first-start')
    await new Promise(resolve => { release = resolve })
    events.push('first-end')
    throw new Error('render failure')
  })
  const failure = assert.rejects(first, /render failure/)
  const second = queue.run(async () => { events.push('second'); return 2 })
  await flush()
  assert.deepEqual(events, ['first-start'])
  release()
  await failure
  assert.equal(await second, 2)
  assert.deepEqual(events, ['first-start', 'first-end', 'second'])
})

test('S2 uses the same serialization boundary for draw, resize and card cleanup', () => {
  const s2 = read('src/views/chart/components/views/components/ChartComponentS2.vue')
  assert.match(s2, /const sheetRenderQueue = createSerialRenderQueue\(\)/)
  assert.match(s2, /return sheetRenderQueue\.run\(async/)
  assert.match(s2, /S2 resize failed/)
  assert.match(s2, /S2 cleanup failed/)
})
