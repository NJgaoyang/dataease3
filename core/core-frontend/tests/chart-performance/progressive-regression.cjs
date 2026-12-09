const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { CanceledError } = require('axios')
const source = fs.readFileSync(path.resolve(__dirname, '../../src/utils/chartProgressiveTransport.ts'), 'utf8')
const moduleExports = {}
vm.runInNewContext(ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText, { exports: moduleExports, require })
const make = moduleExports.createChartProgressiveTransport
const id = '00000000-0000-4000-8000-000000000001'
const page = (done, items = [], batchId = done ? null : id) => ({ available: true, done, items, batchId })
test('uses one start and polls by handle, delivering each page before the next poll', async () => {
  const seen = [], events = []
  const result = await make({
    start: async () => { events.push('start'); return page(false) },
    poll: async handle => {
      assert.equal(handle, id)
      events.push('poll')
      return events.length === 2 ? page(false, [{ requestId: 'fast', code: 0, data: {} }]) : page(true, [{ requestId: 'slow', code: 0, data: {} }])
    },
    close: async () => assert.fail('completed batch must not be closed again')
  })([], items => { seen.push(...items); if (items.length) events.push('publish') }, () => true, () => true)
  assert.deepEqual(events, ['start', 'poll', 'publish', 'poll'])
  assert.equal(seen[0].requestId, 'fast')
  assert.equal(result.items[0].requestId, 'slow')
})
test('route cancellation closes owned batch without polling again', async () => {
  let current = true
  const closed = []
  await assert.rejects(make({
    start: async () => page(false),
    poll: async () => { current = false; return page(false) },
    close: async handle => { closed.push(handle) }
  })([], () => {}, () => current, () => true), CanceledError)
  assert.deepEqual(closed, [id])
})
test('malformed changed handle rejects without retry and closes only the original', async () => {
  const closed = []
  await assert.rejects(make({
    start: async () => page(false),
    poll: async () => page(false, [], '00000000-0000-4000-8000-000000000002'),
    close: async handle => { closed.push(handle) }
  })([], () => {}, () => true, () => true), /Invalid chart batch handle/)
  assert.deepEqual(closed, [id])
})

test('completed start response requires no poll or close', async () => {
  const fast = { requestId: 'fast', code: 0, data: {} }
  const result = await make({
    start: async () => page(true, [fast]),
    poll: async () => assert.fail('must not poll'),
    close: async () => assert.fail('must not close')
  })([], () => assert.fail('terminal result returned directly'), () => true, () => true)
  assert.equal(result.items[0], fast)
})

test('start response publishes fast chart before polling slow chart', async () => {
  const events = []
  const result = await make({
    start: async () => page(false, [{ requestId: 'fast', code: 0, data: {} }]),
    poll: async () => { events.push('poll'); return page(true, [{ requestId: 'slow', code: 0, data: {} }]) },
    close: async () => assert.fail('must not close')
  })([], items => { events.push(items[0].requestId) }, () => true, () => true)
  assert.deepEqual(events, ['fast', 'poll'])
  assert.equal(result.items[0].requestId, 'slow')
})
