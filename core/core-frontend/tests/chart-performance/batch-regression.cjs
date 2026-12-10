const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { CanceledError } = require('axios')
const root = path.resolve(__dirname, '../..')
const source = fs.readFileSync(path.join(root, 'src/utils/chartBatcher.ts'), 'utf8')
const code = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText
const flush = () => new Promise(resolve => setImmediate(resolve))
const deferred = () => {
  let resolve, reject
  const promise = new Promise((a, b) => { resolve = a; reject = b })
  return { promise, resolve, reject }
}
const setup = (size = 4, progressive = false, limit = 8) => {
  let now = 0
  const timers = []
  const context = {
    exports: {}, require, Date: { now: () => now },
    setTimeout: callback => { timers.push(callback); return timers.length }
  }
  vm.runInNewContext(code, context)
  const batches = [], cancelled = [], singles = []
  let id = 0
  const batcher = context.exports.createChartBatcher({
    send(items) {
      const work = deferred()
      batches.push({ items, ...work })
      return work.promise
    },
    progressiveEnabled: () => progressive,
    inFlightLimit: () => limit,
    progressive(items, publish, current, sameSession) {
      const work = deferred()
      batches.push({ items, publish, current, sameSession, ...work })
      return work.promise
    },
    cancel: async id => { cancelled.push(id) },
    nextId: () => (++id).toString(16).padStart(32, '0'),
    batchSize: () => size
  })
  const query = (name, { scope = 1, route = '#/dashboard', chart = { id: name }, session = () => true, controller = new AbortController(), purpose = 'chart', direct, priority = false } = {}) => {
    let valid = true
    const current = () => valid && !controller.signal.aborted && session()
    const promise = batcher.run(chart, { scopeId: scope, signal: controller.signal, purpose }, route,
      current, session, async () => {
        singles.push(name)
        return direct ? direct() : { code: 0, data: { value: name } }
      }, undefined, priority)
    return { promise, abort: () => controller.abort(), stale: () => { valid = false } }
  }
  const drain = () => { const callback = timers.shift(); assert.ok(callback); callback() }
  const respond = (batch, make = item => ({ code: 0, data: { value: item.chart.id } })) =>
    batch.resolve({ available: true, items: batch.items.map(item => ({ requestId: item.requestId, ...make(item) })) })
  return { batches, cancelled, singles, query, drain, respond, advance: ms => { now += ms } }
}

test('coalesces only identical queued queries in one canvas and isolates mutable results', async () => {
  const h = setup()
  const first = h.query('a'), duplicate = h.query('a'), second = h.query('b')
  h.drain()
  assert.equal(h.batches.length, 1)
  assert.equal(h.batches[0].items.length, 2)
  h.respond(h.batches[0])
  const [a, b, c] = await Promise.all([first.promise, duplicate.promise, second.promise])
  a.data.value = 'changed'
  assert.equal(b.data.value, 'a')
  assert.equal(c.data.value, 'b')
})

test('does not merge same chart across canvas scopes, and limits active batches', async () => {
  const h = setup(2)
  const entries = []
  for (const scope of [1, 2, 3]) {
    entries.push(h.query('a', { scope }), h.query('b', { scope }))
  }
  h.drain()
  assert.equal(h.batches.length, 2)
  h.respond(h.batches[1])
  await flush()
  h.drain()
  assert.equal(h.batches.length, 3)
  h.respond(h.batches[2])
  h.respond(h.batches[0])
  await Promise.all(entries.map(e => e.promise))
})

test('individual cancellation does not cancel a shared query until all its subscribers leave', async () => {
  const h = setup()
  const a = h.query('a'), same = h.query('a'), b = h.query('b')
  h.drain()
  const firstRejected = assert.rejects(a.promise, CanceledError)
  const secondRejected = assert.rejects(same.promise, CanceledError)
  a.abort()
  await firstRejected
  assert.equal(h.cancelled.length, 0)
  same.abort()
  await secondRejected
  assert.deepEqual(h.cancelled, [h.batches[0].items[0].requestId])
  h.respond(h.batches[0])
  assert.equal((await b.promise).data.value, 'b')
})

test('stale results cannot render, including session replacement without an abort', async () => {
  const h = setup()
  let currentSession = true
  const a = h.query('a', { session: () => currentSession })
  const b = h.query('b', { session: () => currentSession })
  h.drain()
  const rejects = [assert.rejects(a.promise, CanceledError), assert.rejects(b.promise, CanceledError)]
  currentSession = false
  h.respond(h.batches[0])
  await Promise.all(rejects)
  assert.equal(h.singles.length, 0)
})

test('explicit server opt-out alone falls back to single requests; item failure stays isolated', async () => {
  const h = setup()
  const a = h.query('a'), b = h.query('b')
  h.drain()
  h.batches[0].resolve({ available: false, items: [] })
  assert.equal((await a.promise).data.value, 'a')
  assert.equal((await b.promise).data.value, 'b')
  assert.deepEqual(h.singles, ['a', 'b'])
  await flush()
  const denied = h.query('denied'), ok = h.query('ok')
  h.drain()
  h.respond(h.batches[1], item => item.chart.id === 'denied'
    ? { code: 70001, msg: 'forbidden' }
    : { code: 0, data: { value: 'ok' } })
  assert.equal((await denied.promise).code, 70001)
  assert.equal((await ok.promise).data.value, 'ok')
  assert.equal(h.singles.length, 2)
})

test('transport failures and malformed responses never retry SQL automatically', async () => {
  const h = setup()
  const a = h.query('a'), b = h.query('b')
  h.drain()
  const failures = [assert.rejects(a.promise, /network/), assert.rejects(b.promise, /network/)]
  h.batches[0].reject(new Error('network'))
  await Promise.all(failures)
  assert.equal(h.singles.length, 0)
  assert.equal(h.cancelled.length, 2)
  await flush()
  const c = h.query('c'), d = h.query('d')
  h.drain()
  const malformed = [assert.rejects(c.promise, /Incomplete/), assert.rejects(d.promise, /Incomplete/)]
  h.batches[1].resolve({ available: true, items: [] })
  await Promise.all(malformed)
  assert.equal(h.singles.length, 0)
})

test('progressive delivery resolves the fast chart while its sibling is still executing', async () => {
  const h = setup(4, true)
  const slow = h.query('slow'), fast = h.query('fast')
  let slowSettled = false
  slow.promise.then(() => { slowSettled = true })
  h.drain()
  const batch = h.batches[0]
  batch.publish([{ requestId: batch.items[1].requestId, code: 0, data: { value: 'fast' } }])
  assert.equal((await fast.promise).data.value, 'fast')
  assert.equal(slowSettled, false)
  batch.resolve({ available: true, items: [
    { requestId: batch.items[0].requestId, code: 0, data: { value: 'slow' } }
  ] })
  assert.equal((await slow.promise).data.value, 'slow')
})

test('progressive responses reject duplicate and missing IDs without reissuing queries', async () => {
  const h = setup(4, true)
  const a = h.query('a'), b = h.query('b')
  const rejection = assert.rejects(b.promise, /Invalid chart batch item/)
  h.drain()
  const batch = h.batches[0]
  const first = { requestId: batch.items[0].requestId, code: 0, data: { value: 'a' } }
  batch.publish([first])
  assert.equal((await a.promise).data.value, 'a')
  batch.resolve({ available: true, items: [first] })
  await rejection
  assert.equal(h.singles.length, 0)
})

test('partial delivery frees admission for queued charts without waiting for the slow batch', async () => {
  const h = setup(2, true, 4)
  const work = Array.from({ length: 6 }, (_, i) => h.query(String(i)))
  h.drain()
  assert.equal(h.batches.length, 2)
  const first = h.batches[0]
  first.publish([{ requestId: first.items[1].requestId, code: 0, data: { value: '1' } }])
  assert.equal((await work[1].promise).data.value, '1')
  h.drain()
  // One freed slot is used independently; a one-item request follows the direct path.
  await flush()
  assert.deepEqual(h.singles, ['4'])
  first.resolve({ available: true, items: [{ requestId: first.items[0].requestId, code: 0, data: { value: '0' } }] })
  h.respond(h.batches[1])
  await flush()
  h.drain()
  await Promise.all(work.map(w => w.promise))
})


test('full pending queue rejects excess work without bypassing the bounded scheduler', async () => {
  const h = setup(4, true)
  const work = Array.from({ length: 128 }, (_, i) => h.query('chart-' + i))
  await assert.rejects(h.query('overflow').promise, /Chart query queue is full/)
  assert.equal(h.singles.length, 0)
  // Cancel rather than executing 128 synthetic requests.
  const settled = work.map(item => assert.rejects(item.promise, CanceledError))
  work.forEach(item => item.abort())
  await Promise.all(settled)
})

test('obsolete entries without abort notifications release full queue admission', async () => {
  const h = setup(4, true)
  const old = Array.from({ length: 128 }, (_, i) => h.query('old-' + i))
  const settled = old.map(item => assert.rejects(item.promise, CanceledError))
  old.forEach(item => item.stale())
  const fresh = h.query('fresh')
  await Promise.all(settled)
  h.drain()
  assert.equal((await fresh.promise).data.value, 'fresh')
  assert.deepEqual(h.singles, ['fresh'])
  assert.equal(h.batches.length, 0)
})

test('dispatched work is reused only within the same live request generation', async () => {
  const h = setup()
  const generation = new AbortController()
  const first = h.query('a', { controller: generation })
  const other = h.query('b')
  h.drain()
  const same = h.query('a', { controller: generation })
  const refreshed = h.query('a')
  const freshSibling = h.query('c')
  h.drain()
  assert.equal(h.batches.length, 2)
  assert.equal(h.batches[0].items.length, 2)
  assert.equal(h.batches[1].items.length, 2)
  h.respond(h.batches[0], item => ({ code: 0, data: { value: 'first-' + item.chart.id } }))
  h.respond(h.batches[1], item => ({ code: 0, data: { value: 'fresh-' + item.chart.id } }))
  const [a, duplicate, next] = await Promise.all([
    first.promise, same.promise, refreshed.promise
  ])
  await other.promise
  assert.equal(a.data.value, 'first-a')
  a.data.value = 'changed'
  assert.equal(duplicate.data.value, 'first-a')
  assert.equal(next.data.value, 'fresh-a')
  await freshSibling.promise
})

test('explicit opt-out limits fallback fan-out per admitted entry and skips obsolete subscribers', async () => {
  const h = setup()
  const gate = deferred()
  const first = h.query('a', { direct: () => gate.promise })
  const second = h.query('a')
  const obsolete = h.query('a')
  const sibling = h.query('b')
  h.drain()
  h.batches[0].resolve({ available: false, items: [] })
  await flush()
  assert.deepEqual(h.singles, ['a', 'b'])
  const rejected = assert.rejects(obsolete.promise, CanceledError)
  obsolete.abort()
  await rejected
  gate.resolve({ code: 0, data: { value: 'a' } })
  await Promise.all([first.promise, second.promise, sibling.promise])
  assert.deepEqual(h.singles, ['a', 'b', 'a'])
})

test('duplicate subscribers cannot grow one queued entry without bound', async () => {
  const h = setup()
  const subscribers = Array.from({ length: 32 }, () => h.query('a'))
  await assert.rejects(h.query('a').promise, /Chart query queue is full/)
  h.drain()
  assert.equal(h.batches[0].items.length, 1)
  h.respond(h.batches[0])
  await Promise.all(subscribers.map(item => item.promise))
})

test('cancelled subscribers release duplicate admission while a slow entry stays live', async () => {
  const h = setup()
  const owner = h.query('a')
  for (let i = 0; i < 100; i++) {
    const cancelled = h.query('a')
    const rejected = assert.rejects(cancelled.promise, CanceledError)
    cancelled.abort()
    await rejected
  }
  const active = Array.from({ length: 31 }, () => h.query('a'))
  await assert.rejects(h.query('a').promise, /Chart query queue is full/)
  h.drain()
  assert.equal(h.batches[0].items.length, 1)
  h.respond(h.batches[0])
  await Promise.all([owner, ...active].map(item => item.promise))
})

test('diagnostic query ids do not defeat coalescing; actual server id is preserved in both results', async () => {
  const h = setup()
  const trace = 'aa'.repeat(16), id = 'bb'.repeat(16)
  const first = h.query('a', { chart: { id: 'a', monitorTraceId: trace, monitorQueryId: id } })
  const duplicate = h.query('a', { chart: { id: 'a', monitorTraceId: trace, monitorQueryId: 'cc'.repeat(16) } })
  h.drain()
  assert.equal(h.batches.length, 1)
  assert.equal(h.batches[0].items.length, 1)
  h.respond(h.batches[0], item => ({ code: 0, data: { monitorQueryId: item.chart.monitorQueryId } }))
  const [one, two] = await Promise.all([first.promise, duplicate.promise])
  assert.equal(one.data.monitorQueryId, id)
  assert.equal(two.data.monitorQueryId, id)
})

test('visible first paint can pass a younger queued scope, but not aged work', async () => {
  for (const aged of [false,true]) {
    const h=setup(2)
    const normal=[h.query('n1',{scope:1}),h.query('n2',{scope:1})]
    if(aged)h.advance(300)
    const visible=[h.query('v1',{scope:2,priority:true}),h.query('v2',{scope:2,priority:true})]
    h.drain()
    assert.equal(h.batches[0].items[0].chart.id,aged?'n1':'v1')
    for(const b of h.batches)h.respond(b)
    await Promise.all([...normal,...visible].map(q=>q.promise))
  }
})
