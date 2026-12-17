const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { stripTypeScriptTypes } = require('node:module')
const { resolve } = require('node:path')

const source = readFileSync(resolve(__dirname, '../../src/views/ai-report/reportCombinationEdit.ts'), 'utf8')
const helpers = import('data:text/javascript;base64,' + Buffer.from(stripTypeScriptTypes(source)).toString('base64'))
const operands = [
  { operand: { datasetId: '10', fieldId: '101', aggregation: 'sum' }, key: '102' },
  { operand: { datasetId: '20', fieldId: '201', aggregation: 'sum' }, key: '202' }
]
const definition = { formula: 'A-B', operands, grouped: true, comparable: true }
const fields = ['101', '102', '201', '202'].map(id => ({ id, name: 'Same', calculated: false }))

test('only reuses authorized physical IDs from the selected dataset', async () => {
  const { nativeMapping } = await helpers
  assert.deepEqual(nativeMapping(definition, '99', fields).fieldIds, ['', ''])
  assert.deepEqual(nativeMapping(definition, '10', fields).fieldIds, ['101', ''])
  assert.equal(nativeMapping(definition, '10', fields).groupField, '')
  assert.deepEqual(nativeMapping(definition, '10', [{ id: '101', calculated: true }]).fieldIds, ['', ''])
  const same = structuredClone(definition)
  same.operands[1].operand.datasetId = '10'
  same.operands[1].key = '102'
  assert.deepEqual(nativeMapping(same, '10', fields), {
    fieldIds: ['101', '201'],
    groupField: '102',
    dateField: ''
  })
})

test('independent periods cannot silently become a single native chart filter', async () => {
  const { commonWindow } = await helpers
  const copy = structuredClone(definition)
  assert.ok(commonWindow(copy))
  const dates = { from: '2025-01-01', until: '2025-02-01', dateField: '113' }
  Object.assign(copy.operands[0].operand, dates)
  assert.equal(commonWindow(copy), false)
  Object.assign(copy.operands[1].operand, { ...dates, dateField: '213' })
  assert.ok(commonWindow(copy))
  copy.operands[1].operand.until = '2025-03-01'
  assert.equal(commonWindow(copy), false)
})

test('updates only a reviewed manual component without replacing IDs, layout or links', async () => {
  const { applyCombinationEdit, combinationSignature } = await helpers
  const original = { component: 'AiCombination', id: '21', name: 'test', propValue: definition, my: 34, linkageFilters: ['17'] }
  const canvas = [structuredClone(original)]
  const signature = combinationSignature(canvas[0])
  const edit = { ...original, id: '999', name: 'changed', propValue: { ...definition, formula: 'A+B' } }
  const patch = { componentData: JSON.stringify([edit]), canvasViewInfo: {} }
  applyCombinationEdit(canvas, '21', signature, patch)
  assert.deepEqual(canvas[0], { ...original, name: 'changed', label: 'changed', propValue: edit.propValue })
  assert.throws(() => applyCombinationEdit(canvas, '21', signature, patch))
  assert.throws(() => applyCombinationEdit([{ ...original, isLock: true }], '21', signature, patch))
  assert.throws(() => applyCombinationEdit([original, original], '21', signature, patch))
  assert.throws(() => applyCombinationEdit([original], '21', signature, { ...patch, canvasViewInfo: { 3: {} } }))
  const injected = { ...edit, propValue: { ...definition, rows: [23] } }
  assert.throws(() => applyCombinationEdit([original], '21', signature, { ...patch, componentData: JSON.stringify([injected]) }))
})
