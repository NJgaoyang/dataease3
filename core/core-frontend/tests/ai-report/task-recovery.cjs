const { test } = require('node:test')
const assert = require('node:assert/strict')
const {
  reportCheckpoints,
  waitForReportNetwork,
  uncertainReportResponse
} = require('../../src/views/ai-report/reportRecovery.ts')

function fixture() {
  const state = { owner: 'A:1', raw: null }
  const store = reportCheckpoints(
    () => state.owner,
    () => ({
      setItem: (key, value) => { state.raw = value },
      getItem: () => state.raw,
      removeItem: () => { state.raw = null }
    })
  )
  const item = {
    submissionKey: 'report-' + 'a'.repeat(32),
    retryKey: 'b'.repeat(32),
    ask: false,
    canvasType: 'dataV',
    expiresAt: Date.now() + 60000,
    restores: 0,
    queue: [1, 0]
  }
  return { item, state, store }
}

test('checkpoint contains only the scoped attempt key, bounded status and chart order', () => {
  const { store, state, item } = fixture()
  assert.equal(store.write({
    ...item,
    question: 'secret',
    session: 'secret',
    image: 'secret',
    rows: [['secret']],
    reportPlan: 'secret'
  }), true)
  assert.ok(!state.raw.includes('secret'))
  assert.deepEqual(store.read(), item)
  store.clear('other-task')
  assert.deepEqual(store.claim(), { ...item, restores: 1 })
  assert.equal(store.claim().restores, 2)
  assert.equal(store.claim().restores, 3)
  assert.equal(store.claim(), undefined)
  assert.equal(state.raw, null)
})

test('scope change, invalid shape and old task keys are rejected and never replayed', () => {
  for (const owner of ['', 'A:2', 'B:1']) {
    const { store, state, item } = fixture()
    store.write(item)
    state.owner = owner
    assert.equal(store.claim(), undefined)
    assert.equal(state.raw, null)
  }
  for (const invalid of [
    { expiresAt: Date.now() - 10 },
    { expiresAt: Date.now() + 2000000 },
    { submissionKey: 'unknown' },
    { queue: [0, 0] },
    { queue: [24] },
    { queue: [] },
    { retryKey: 'secret' },
    { canvasType: 'injected' },
    { restores: -1 },
    { archived: 'yes' },
    { ask: 'true' }
  ]) {
    const { store, state, item } = fixture()
    assert.equal(store.write({ ...item, ...invalid }), false)
    state.raw = JSON.stringify({ owner: state.owner, item: { ...item, ...invalid } })
    assert.equal(store.claim(), undefined)
    assert.equal(state.raw, null)
  }
})

test('blocked storage does not interfere with normal assistant operations', () => {
  const { item } = fixture()
  const store = reportCheckpoints(() => 'A:1', () => { throw Error('blocked') })
  assert.equal(store.write(item), false)
  assert.equal(store.claim(), undefined)
  assert.doesNotThrow(() => store.clear(item.submissionKey))
})

test('network retry exits on reconnect or cancellation and never retries a denial', async () => {
  const target = new EventTarget()
  global.window = Object.assign(target, { setTimeout, clearTimeout })
  try {
    const controller = new AbortController()
    const connected = waitForReportNetwork(controller.signal, 60000)
    target.dispatchEvent(new Event('online'))
    await connected
    const waiting = waitForReportNetwork(controller.signal, 60000)
    controller.abort()
    await waiting
    await waitForReportNetwork(controller.signal, 60000)
    assert.equal(uncertainReportResponse({ transportCode: 'ERR_NETWORK' }), true)
    for (const status of [400, 401, 403, 404, 409]) {
      assert.equal(uncertainReportResponse({ response: { status } }), false)
    }
  } finally {
    delete global.window
  }
})
