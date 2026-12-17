const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { stripTypeScriptTypes } = require('node:module')

const source = name =>
  stripTypeScriptTypes(
    fs.readFileSync(path.join(__dirname, '../../src/views/ai-report', name + '.ts'), 'utf8')
  )
const asModule = js => 'data:text/javascript;base64,' + Buffer.from(js).toString('base64')
const load = () =>
  import(
    asModule(
      source('batchReport')
        .replace("'./appendReport'", "'" + asModule(source('appendReport')) + "'")
        .replace("'./extendMetrics'", "'" + asModule(source('extendMetrics')) + "'")
    )
  )

function fixture() {
  const chart = id => ({
    id,
    component: 'UserView',
    innerType: 'bar',
    render: 'antv',
    name: 'Chart ' + id,
    canvasId: 'tab-100',
    style: { width: 300 },
    groupStyle: { top: 0.1 },
    my: 15,
    mStyle: { height: 80 }
  })
  const view = id => ({
    id,
    sceneId: '51',
    tableId: id === '102' ? '20' : '19',
    title: 'Chart ' + id,
    type: 'bar',
    render: 'antv',
    xAxis: [{ id: '1', summary: 'none' }],
    yAxis: [{ id: '2', summary: 'sum' }],
    customStyle: { text: { show: true } }
  })
  const group = {
    id: '100',
    name: 'Group A',
    component: 'Group',
    propValue: [chart('101'), chart('102'), { ...chart('103'), isLock: true }]
  }
  const tabs = {
    id: '99',
    component: 'DeTabs',
    propValue: [
      { name: 'Sales', componentData: [group] },
      { hidden: true, componentData: [chart('104')] }
    ]
  }
  const selector = { id: '90', component: 'VQuery', propValue: [{ checkedFields: ['101'] }] }
  const views = Object.fromEntries(['101', '102', '103', '104'].map(id => [id, view(id)]))
  const canvas = { target: '51', components: [selector, tabs], views, dependencies: [] }
  return { canvas, group, tabs, selector }
}
function edit(target, mode) {
  const { id, dataset } = target
  const node = { id, component: 'UserView', innerType: 'line', render: 'antv', icon: 'line' }
  const view = {
    id,
    sceneId: '51',
    tableId: dataset,
    type: 'line',
    title: 'New ' + id,
    render: 'antv'
  }
  return {
    target,
    mode,
    expectedType: 'line',
    expectedTitle: view.title,
    patch: {
      replaceId: id,
      componentData: JSON.stringify([node]),
      canvasViewInfo: { [id]: view }
    }
  }
}

test('multi-edit retains nested identities, mobile geometry, bindings and unselected nodes', async () => {
  const { batchTargets, prepareBatch } = await load()
  const { canvas, group, tabs, selector } = fixture()
  const before = structuredClone(canvas)
  const targets = batchTargets(canvas)
  assert.deepEqual(targets.map(t => t.id), ['101', '102'])
  assert.match(targets[0].path, /Sales.*Group A/)
  assert.deepEqual(targets[0].modes, ['rename', 'extend'])
  assert.ok(targets[1].modes.includes('replace'))
  const result = prepareBatch(canvas, [edit(targets[0], 'rename'), edit(targets[1], 'replace')])
  const nextTabs = result.components[1].propValue
  const children = nextTabs[0].componentData[0].propValue
  assert.equal(result.components[0], selector)
  assert.equal(nextTabs[1], tabs.propValue[1])
  assert.equal(children[2], group.propValue[2])
  assert.equal(children[1].innerType, 'line')
  assert.equal(children[1].canvasId, 'tab-100')
  for (const key of ['id', 'style', 'my', 'groupStyle', 'mStyle']) {
    assert.equal(children[1][key], group.propValue[1][key])
  }
  assert.equal(result.views['101'].title, 'New 101')
  assert.equal(result.views['101'].type, 'bar')
  assert.equal(result.views['101'].xAxis, canvas.views['101'].xAxis)
  assert.equal(result.views['101'].customStyle, canvas.views['101'].customStyle)
  assert.equal(result.views['102'].tableId, '20')
  assert.deepEqual(canvas, before)
})

test('a bad second target leaves the first untouched, including stale selection and lock changes', async () => {
  const { batchTargets, prepareBatch } = await load()
  for (const invalidate of [
    ({ group }) => (group.isLock = true),
    ({ tabs }) => (tabs.propValue[0].hidden = true),
    ({ group }) => group.propValue.push(group.propValue[1]),
    ({ canvas }) => canvas.dependencies.push({ '102#1': ['101'] }),
    ({ canvas }) => (canvas.views['102'].title = 'Edited'),
    ({ canvas }) => (canvas.target = '52'),
    (_, edit) => (edit.patch.canvasViewInfo['102'].sceneId = '52'),
    (_, edit) => (edit.patch.canvasViewInfo['102'].tableId = '19'),
    (_, edit) => (edit.patch.replaceId = '101'),
    (_, edit) => (edit.patch.canvasViewInfo['102'].type = 'invented')
  ]) {
    const state = fixture()
    const targets = batchTargets(state.canvas)
    const edits = [edit(targets[0], 'rename'), edit(targets[1], 'replace')]
    invalidate(state, edits[1])
    const before = structuredClone(state.canvas)
    assert.throws(() => prepareBatch(state.canvas, edits))
    assert.deepEqual(state.canvas, before)
  }
})

test('linked charts support additive metrics only when axes match and retain dependencies', async () => {
  const { batchTargets, prepareBatch } = await load()
  const { canvas } = fixture()
  const [target] = batchTargets(canvas)
  const item = edit(target, 'extend')
  item.patch = {
    chartId: '101',
    datasetId: '19',
    type: 'bar',
    dimensions: [{ id: '1', summary: 'none' }],
    originalMetrics: [{ id: '2', summary: 'sum' }],
    additions: [{ id: '3', datasetGroupId: '19', groupType: 'q', summary: 'sum' }]
  }
  const next = prepareBatch(canvas, [item])
  assert.equal(next.components, canvas.components)
  assert.equal(next.views['101'].yAxis.length, 2)
  assert.equal(canvas.views['101'].yAxis.length, 1)
  assert.throws(() => prepareBatch(canvas, [edit(target, 'replace')]))
  assert.throws(() => prepareBatch(canvas, [item, item]))
  item.patch.dimensions[0].id = '9'
  assert.throws(() => prepareBatch(canvas, [item]))
})

const vm = require('node:vm')
async function createRun(fault) {
  const state = { owner: true, sessions: [], closed: [], prepared: [], keys: [], previews: 0 }
  const sourceCode = source('runBatchReport')
    .replace(/import\s*\{[^}]*\}\s*from\s*'[^']+'/g, '')
    .replace('export function batchRun', 'function batchRun')
  const script = sourceCode + '\n;batchRun'
  const deps = {
    crypto,
    AbortController,
    batchLimit: 8,
    checkAiReportEditorChart: async (canvas, id) => {
      assert.equal(canvas, '51')
      assert.ok(['101', '102'].includes(id))
    },
    openConversation: async opening => {
      const session = {
        ...opening,
        contextVersion: 'c',
        draftVersion: 'd',
        sessionId: opening.sql.slice('chart:'.length)
      }
      state.sessions.push(session)
      return session
    },
    closeConversation: async id => state.closed.push(id),
    startConversationExecution: async (id, _, text, key) => {
      state.keys.push(key)
      if (fault === 'retry' && state.keys.length === 1) throw { transportCode: 'ERR_NETWORK' }
      return { executionId: id + '-run' }
    },
    followConversation: async ({ update, session, executionId }) => {
      const chart = {
        type: 'line',
        title: 'New ' + session.sessionId,
        metrics: [{ fieldId: '2' }],
        dimensions: ['1']
      }
      update({
        ...session,
        executionId,
        cursor: 0,
        events: [],
        status: 'COMPLETED',
        result: { ...session, type: 'REPORT_SUGGESTION', reportPlan: { charts: [chart] } }
      })
      return true
    },
    readAiReportLabels: async () => ({}),
    reportAppearance: () => ({ appearances: [{ nativeType: 'line' }] }),
    previewAiReport: async ({ sessionId }) => {
      state.previews++
      return {
        title: 'New ' + sessionId,
        type: 'line',
        rows: [['abc', '123']],
        limitReached: false,
        columns: [{ id: '1' }, { id: fault === 'mismatch' ? '999' : '2' }]
      }
    },
    prepareAiReportEditorPatch: async (proposal, _, id) => {
      assert.equal(proposal.sessionId, id)
      state.prepared.push(id)
      if (fault === 'denied') state.owner = false
      return edit({ id, dataset: id === '101' ? '19' : '20' }, 'replace').patch
    },
    ...(await import(asModule(source('reportRecovery')))),
    ...(await import(asModule(source('reportPreviewSteps'))))
  }
  const run = vm.runInNewContext(script, deps)('51', () => state.owner, () => true)
  return { state, run }
}

test('one editor, isolated chart sessions, frozen retry key and no staging during review', async () => {
  const { run, state } = await createRun('retry')
  const { batchTargets, prepareBatch } = await load()
  const { canvas } = fixture()
  const [a, b] = batchTargets(canvas)
  const first = await run.planOne({ target: a, mode: 'rename' }, 'request')
  const second = await run.planOne({ target: b, mode: 'replace' }, 'request')
  assert.equal(state.previews, 1)
  assert.equal(state.keys.length, 3)
  assert.equal(state.keys[0], state.keys[1])
  assert.notEqual(state.keys[1], state.keys[2])
  assert.equal(state.sessions[0].editorId, state.sessions[1].editorId)
  assert.notEqual(state.sessions[0].openKey, state.sessions[1].openKey)
  assert.deepEqual(state.prepared, [])
  const next = prepareBatch(canvas, await run.prepare([first, second]))
  assert.deepEqual(state.prepared, ['101', '102'])
  assert.equal(next.views['101'].type, 'bar')
  assert.equal(next.views['102'].type, 'line')
  run.close()
  assert.deepEqual(state.closed, ['101', '102'])
  await assert.rejects(run.prepare([first]))
})

test('reject wrong field evidence and lose all staged edits on a scope change', async () => {
  const { batchTargets } = await load()
  const [target, second] = batchTargets(fixture().canvas)
  const bad = await createRun('mismatch')
  await assert.rejects(bad.run.planOne({ target: second, mode: 'replace' }, 'request'))
  assert.deepEqual(bad.state.prepared, [])
  bad.run.close()
  const { run, state } = await createRun('denied')
  const a = await run.planOne({ target, mode: 'rename' }, 'request')
  const b = await run.planOne({ target: second, mode: 'replace' }, 'request')
  await assert.rejects(run.prepare([a, b]))
  assert.deepEqual(state.prepared, ['101'])
  run.close()
  assert.deepEqual(state.closed, [])
})

test('editor accepts 24 charts and one selector, but never an extra chart', async () => {
  const { appendReportPatch } = await import(asModule(source('appendReport')))
  const chart = id => ({
    component: 'UserView', id: String(id), x: 1, y: id, sizeX: 24, sizeY: 1, style: {}
  })
  const charts = Array.from({ length: 24 }, (_, i) => chart(i + 1))
  const selector = {
    ...chart(25),
    component: 'VQuery',
    propValue: [{
      checkedFields: ['1'], checkedFieldsMap: { 1: '21' }, field: { id: '21' }, dataset: { id: '20' }
    }]
  }
  const patch = items => ({
    componentData: JSON.stringify(items),
    canvasViewInfo: Object.fromEntries(items.map(c => [
      c.id, { id: c.id, type: c.component === 'VQuery' ? 'VQuery' : 'bar', tableId: '20' }
    ]))
  })
  const result = appendReportPatch([], {}, patch([...charts, selector]))
  assert.equal(result.components.length, 25)
  assert.throws(() => appendReportPatch([], {}, patch([...charts, chart(25)])))
  assert.throws(() => appendReportPatch([], {}, patch([...charts, selector, chart(26)])))
})
