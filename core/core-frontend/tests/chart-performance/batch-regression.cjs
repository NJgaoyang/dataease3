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
const setup = (size = 4) => {
  const timers = []
  const context = {
    exports: {}, require,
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
    cancel: async id => { cancelled.push(id) },
    nextId: () => (++id).toString(16).padStart(32, '0'),
    batchSize: () => size
  })
  const query = (name, { scope = 1, route = '#/dashboard', chart = { id: name }, session = () => true } = {}) => {
    const controller = new AbortController()
    let valid = true
    const current = () => valid && !controller.signal.aborted && session()
    const promise = batcher.run(chart, { scopeId: scope, signal: controller.signal }, route,
      current, session, async () => {
        singles.push(name)
        return { code: 0, data: { value: name } }
      })
    return { promise, abort: () => controller.abort(), stale: () => { valid = false } }
  }
  const drain = () => { const callback = timers.shift(); assert.ok(callback); callback() }
  const respond = (batch, make = item => ({ code: 0, data: { value: item.chart.id } })) =>
    batch.resolve({ available: true, items: batch.items.map(item => ({ requestId: item.requestId, ...make(item) })) })
  return { batches, cancelled, singles, query, drain, respond }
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
