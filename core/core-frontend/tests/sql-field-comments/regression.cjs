const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const vm = require('node:vm')
const { test } = require('node:test')

const form = resolve(__dirname, '../../src/views/visualized/data/dataset/form')
const preview = readFileSync(resolve(form, 'AddSql.vue'), 'utf8')
const details = readFileSync(resolve(form, 'DatasetNodeDetails.vue'), 'utf8')

test('SQL preview uses display name but still addresses values by original SQL label', () => {
  const block = preview.slice(preview.indexOf('const generateColumns ='), preview.indexOf('const referenceSetting ='))
  assert.match(block, /dataKey: ele\.originName/)
  assert.match(block, /key: ele\.originName/)
  assert.match(block, /title: ele\.name\?\.trim\(\) \|\| ele\.originName/)
})

test('existing dataset synchronization preserves customized, ambiguous and draft names', () => {
  const start = details.indexOf('const commentNameUpdates = computed')
  const end = details.indexOf('const getDatasetFieldType', start)
  const fields = [
    { id: '1', originName: 'id', checked: true, name: 'id' },
    { id: '2', originName: 'city', checked: true, name: '自定义城市' },
    { id: '3', originName: 'amount', checked: true, name: 'amount' },
    { id: '4', originName: 'note', checked: false, name: 'note' },
    { id: '5', originName: 'duplicate', checked: true, name: 'duplicate' }
  ]
  const events = []
  const ctx = {
    computed: getter => ({ get value() { return getter() } }),
    fields: { value: fields },
    sourceNames: { value: new Map([['id', '订单编号'], ['city', '城市'], ['amount', '金额'], ['note', '备注'], ['duplicate', '']]) },
    getDatasetFieldName: field => field.name,
    fieldDrafts: { value: { amount: { name: '手工金额' } } },
    fieldsLoaded: { value: true },
    loading: { value: false },
    applying: { value: false },
    emit: (...args) => events.push(args)
  }
  vm.runInNewContext(details.slice(start, end) + '\nsyncSourceNames()', ctx)
  assert.deepEqual(events, [['fieldName', '1', '订单编号']])
})
