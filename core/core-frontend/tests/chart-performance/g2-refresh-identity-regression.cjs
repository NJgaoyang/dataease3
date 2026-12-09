const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')
const context = { exports: {}, require: name => {
  if (name === 'lodash-es') return { cloneDeep: structuredClone, isEmpty: value => !value }
  throw new Error(name)
}}
vm.runInNewContext(ts.transpileModule(
  fs.readFileSync('src/views/chart/components/js/panel/types/impl/g2-data-refresh.ts', 'utf8'),
  { compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS } }
).outputText, context)
const { createRefreshData } = context.exports
const rows = values => values.map(value => ({ field: 'same', category: 'same', value }))
const ids = state => Array.from(state.items, item => item.id)

test('equal values retain stable identities before changed and inserted rows are matched', () => {
  const initial = createRefreshData(rows([1, 2, 1, 3]))
  const next = createRefreshData(rows([1, 3, 9, 1, 2]), initial.state)
  assert.deepEqual(ids(next.state), [0, 3, 4, 2, 1])
  const changed = createRefreshData(rows([7, 1, 3]), initial.state)
  assert.deepEqual(ids(changed.state), [1, 0, 3])
  assert.deepEqual(ids(initial.state), [0, 1, 2, 3])
  next.data[0].value = 99
  assert.equal(next.state.items[0].row.value, 1)
})

test('large repeated dimensions preserve all identities after reordering', () => {
  const values = Array.from({ length: 8000 }, (_, index) => index)
  const initial = createRefreshData(rows(values))
  const reversed = createRefreshData(rows([...values].reverse()), initial.state)
  assert.deepEqual(ids(reversed.state), [...values].reverse())
  assert.equal(reversed.state.nextId, values.length)
})
