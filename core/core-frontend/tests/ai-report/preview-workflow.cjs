// Node 24, matching the frontend POM. The runner has no browser or runtime module dependencies.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { createReportPreviewWorkflow } = require('../../src/views/ai-report/reportPreviewSteps.ts')

const occupied = {
  category: 'CONFLICT',
  messageKey: 'i18n_ai_concurrency',
  httpStatus: 409,
  code: 50005
}
const timeout = { category: 'UPSTREAM_TIMEOUT', httpStatus: 504, code: 60005 }
const types = [
  'bar-stack',
  'area-stack',
  'bar-stack-horizontal',
  'pie-rose',
  'pie-donut-rose',
  'funnel',
  'waterfall',
  'scatter',
  'circle-packing',
  'pie-donut',
  'indicator'
]

function fixture(size = 3, recovery = {}) {
  const calls = []
  const patches = []
  const errors = []
  const appearances = Array.from({ length: size }, (_, i) => ({
    nativeType: types[i % types.length]
  }))
  const charts = appearances.map(({ nativeType }, index) => ({
    title: 'Chart ' + index,
    type: nativeType === 'pie-donut' ? 'pie' : nativeType,
    dimensions: nativeType === 'indicator' ? [] : ['901'],
    metrics: [
      nativeType === 'indicator'
        ? { comparison: { dateFieldId: '902' }, fieldId: '903' }
        : { calculation: { name: 'profit' }, fieldId: null }
    ]
  }))
  const output = index => ({
    type: appearances[index].nativeType,
    title: charts[index].title,
    columns:
      charts[index].type === 'indicator'
        ? [{ id: '902' }, { id: '903' }]
        : [{ id: '901' }, { id: String(index + 1) }],
    rows: [['group', '100']],
    limitReached: false
  })
  const state = {
    plan: { charts },
    active: true,
    request: { sessionId: 's1', executionId: 'r1', contextVersion: 'v1', draftVersion: 'd1', appearances },
    next: output
  }
  const actions = createReportPreviewWorkflow({
    ...recovery,
    plan: () => state.plan,
    request: () => state.request,
    active: () => state.active,
    disabled: () => false,
    prepare: () => {},
    onError: reason => errors.push(reason),
    query: async (request, index, signal) => {
      assert.equal(request, state.request)
      calls.push(index)
      return state.next(index, signal)
    },
    update: snapshot => patches.push(snapshot)
  })
  return { ...actions, calls, patches, errors, state, output, last: () => patches.at(-1) }
}

test('reload resumes pending charts first and never trusts previous preview rows', async () => {
  const checkpoints = []
  const ui = fixture(3, { checkpoint: order => checkpoints.push(order) })
  await ui.previewAll()
  assert.deepEqual(checkpoints, [[0, 1, 2], [1, 2, 0], [2, 0, 1], []])
  const fresh = fixture()
  await fresh.resumePreviews(checkpoints[2])
  assert.deepEqual(fresh.calls, [2, 0, 1])
  assert.equal(Object.keys(fresh.last().previews).length, 3)
  for (const invalid of [[], [3, 2], [-1], [0, 1, 0], [0.5]]) {
    const denied = fixture()
    await denied.resumePreviews(invalid)
    assert.deepEqual(denied.calls, [])
    assert.deepEqual(denied.errors, ['unverified'])
  }
})

test('lost preview connection clears displayed rows before a bounded read-only restart', async () => {
  let waits = 0
  const ui = fixture(3, {
    reconnect: async error => {
      waits++
      assert.deepEqual(ui.last().previews, {})
      return error.code === 'ERR_NETWORK'
    }
  })
  ui.state.next = index => {
    if (!waits && index === 1) throw { code: 'ERR_NETWORK' }
    return ui.output(index)
  }
  await ui.previewAll()
  assert.deepEqual(ui.calls, [0, 1, 1, 2, 0])
  assert.equal(waits, 1)
  assert.deepEqual(ui.errors, [])
  const offline = fixture(3, { reconnect: async () => true })
  offline.state.next = () => { throw { code: 'ERR_NETWORK' } }
  await offline.previewAll()
  assert.deepEqual(offline.calls, [0, 0])
  assert.deepEqual(offline.errors, ['unverified'])
})

test('cancelling or switching organization during offline wait prevents all resumed reads', async () => {
  for (const cancel of [true, false]) {
    const ui = fixture(3, {
      reconnect: async () => {
        if (cancel) ui.stopPreview()
        else ui.state.active = false
        return true
      }
    })
    ui.state.next = () => { throw { code: 'ERR_NETWORK' } }
    await ui.previewAll()
    assert.deepEqual(ui.calls, [0])
    assert.deepEqual(ui.last().previews, {})
    assert.deepEqual(ui.errors, cancel ? ['cancelled'] : [])
  }
})

test('query all renders authorized native types in order and never overlaps reads', async () => {
  const ui = fixture(24)
  let active = 0
  ui.state.next = async index => {
    assert.equal(++active, 1)
    await Promise.resolve()
    active--
    return ui.output(index)
  }
  await ui.previewAll()
  assert.deepEqual(ui.calls, Array.from({ length: 24 }, (_, i) => i))
  assert.equal(ui.patches[0].steps[0].status, 'running')
  assert.equal(ui.patches[0].steps[1].status, 'queued')
  assert.equal(ui.last().running, false)
  assert.equal(Object.keys(ui.last().previews).length, 24)
  assert.ok(ui.last().steps.every(step => step.status === 'succeeded' && step.attempts === 1))
  assert.deepEqual(ui.errors, [])
})

test('retry only failed reads without replaying successful siblings or model steps', async () => {
  const ui = fixture()
  ui.state.next = index => {
    if (index === 0) throw occupied
    if (index === 2) throw timeout
    return ui.output(index)
  }
  await ui.previewAll()
  assert.deepEqual(ui.last().steps.map(step => step.status), ['failed', 'succeeded', 'failed'])
  assert.deepEqual(Object.keys(ui.last().previews), ['1'])
  const kept = ui.last().previews[1]
  ui.state.next = ui.output
  await ui.retryFailed()
  await ui.retryFailed()
  assert.deepEqual(ui.calls, [0, 1, 2, 0, 2])
  assert.equal(ui.last().previews[1], kept)
  assert.deepEqual(ui.last().steps.map(step => step.attempts), [2, 1, 2])
  assert.deepEqual(ui.errors, [])
})

test('single-chart refresh removes the previous result before querying', async () => {
  const ui = fixture()
  await ui.previewAll()
  ui.state.next = () => {
    assert.deepEqual(Object.keys(ui.last().previews), ['0', '2'])
    throw timeout
  }
  await ui.previewChart(1)
  assert.deepEqual(ui.calls, [0, 1, 2, 1])
  assert.deepEqual(Object.keys(ui.last().previews), ['0', '2'])
  ui.state.next = ui.output
  await ui.previewChart(1)
  assert.equal(ui.last().steps[1].status, 'succeeded')
})

test('permission denial, ambiguous conflicts and unknown errors invalidate the entire queue', async () => {
  for (const error of [
    { category: 'FORBIDDEN', code: 70001, httpStatus: 403 },
    { ...occupied, messageKey: 'i18n_ai_conflict' },
    { ...occupied, httpStatus: 401 },
    { ...timeout, code: 70001 },
    { httpStatus: 504 },
    new Error('unknown')
  ]) {
    const ui = fixture()
    ui.state.next = index => {
      if (index === 1) throw error
      return ui.output(index)
    }
    await ui.previewAll()
    assert.deepEqual(ui.calls, [0, 1])
    assert.deepEqual(ui.last().previews, {})
    assert.deepEqual(ui.last().steps, [])
    assert.deepEqual(ui.errors, ['unverified'])
  }
})

test('late results after cancellation cannot replace the next preview', async () => {
  const ui = fixture()
  let resolve
  let signal
  ui.state.next = (_, current) => {
    signal = current
    return new Promise(done => {
      resolve = done
    })
  }
  const previous = ui.previewAll()
  await ui.previewChart(2)
  ui.stopPreview()
  assert.equal(signal.aborted, true)
  assert.deepEqual(ui.errors, ['cancelled'])
  ui.state.next = ui.output
  await ui.previewChart(1)
  resolve(ui.output(0))
  await previous
  assert.deepEqual(Object.keys(ui.last().previews), ['1'])
  assert.deepEqual(ui.calls, [0, 1])
})

test('identity change, plan replacement or stale retry cannot deliver old data', async () => {
  for (const cause of ['owner', 'plan']) {
    const ui = fixture()
    ui.state.next = index => {
      if (index === 1) {
        if (cause === 'owner') ui.state.active = false
        else ui.state.plan = { ...ui.state.plan }
      }
      return ui.output(index)
    }
    await ui.previewAll()
    assert.deepEqual(ui.last().previews, {})
    assert.deepEqual(ui.calls, [0, 1])
  }
  const ui = fixture()
  ui.state.next = () => {
    throw timeout
  }
  await ui.previewChart(1)
  ui.state.request.draftVersion = 'd2'
  await ui.retryFailed()
  assert.deepEqual(ui.calls, [1])
  assert.deepEqual(ui.last().steps, [])
})

test('native preparation failure or a mismatched API projection stops delivery', async () => {
  const invalid = fixture()
  invalid.state.request.appearances.pop()
  await invalid.previewAll()
  assert.deepEqual(invalid.calls, [])
  assert.deepEqual(invalid.errors, ['unverified'])
  for (const patch of [
    { title: 'wrong' },
    { type: 'wrong' },
    { columns: [{ id: '999' }, { id: '2' }] },
    { rows: [['missing']] },
    { rows: Array(51).fill(['group', '10']) }
  ]) {
    const ui = fixture()
    ui.state.next = index => (index === 1 ? { ...ui.output(index), ...patch } : ui.output(index))
    await ui.previewAll()
    assert.deepEqual(ui.calls, [0, 1])
    assert.deepEqual(ui.last().previews, {})
    assert.deepEqual(ui.errors, ['unverified'])
  }
})
