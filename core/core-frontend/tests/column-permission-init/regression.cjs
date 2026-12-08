// Run: node --test tests/column-permission-init/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const { test } = require('node:test')
const ts = require('typescript')
const vue = require('vue')
const { parse, compileScript, compileTemplate } = require('@vue/compiler-sfc')
const { cloneDeep } = require('lodash')
const file = path.resolve(__dirname, '../../src/views/component/row-col-permission/dataset-column-permissions/index.vue')
const descriptor = parse(fs.readFileSync(file, 'utf8')).descriptor
const script = compileScript(descriptor, { id: 'column-permission-test' })
const code = ts.transpileModule(script.content, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText
const flush = async () => {
  for (let i = 0; i < 15; i++) await Promise.resolve()
  await vue.nextTick()
}
const fields = [{ id: '1001', name: 'Amount', deType: 2 }, { id: '1002', name: 'Name', deType: 0 }]
const existing = (columns = [{ id: 1001, selected: true, opt: 'Desensitization' }]) => ({
  id: '501', datasetId: '101', authTargetType: 'role', authTargetId: '20',
  whiteListUser: ['21'], permissions: { enable: false, columns }
})
const mount = () => {
  const requests = [], exports = {}
  const defer = kind => (...args) => new Promise((resolve, reject) => requests.push({ kind, args, resolve, reject }))
  const requireMock = id => {
    if (id === 'vue') return vue
    if (id === 'lodash-es') return { cloneDeep }
    if (id === '@/hooks/web/useI18n') return { useI18n: () => ({ t: key => key }) }
    if (id === 'element-plus-secondary') return { ElMessage: () => {}, ElMessageBox: {} }
    if (id === '@/api/dataset') return {
      listFieldByDatasetGroup: defer('fields'), columnPermissionList: defer('list'),
      whiteListUsersForPermissions: defer('whitelist'), saveColumnPermission: defer('save'),
      deleteColumnPermission: defer('delete')
    }
    if (id === '@/api/auth') return { rowPermissionsSubjectTreeApi: defer('subjects') }
    if (id === '@/utils/propTypes') return { propTypes: { string: { def: value => ({ type: String, default: value }) } } }
    if (id === '@/components/grid-table') return { GridTable: {} }
    if (id.endsWith('.svg')) return { default: {} }
    if (id.endsWith('options.js')) return { fieldEnums: {} }
    throw new Error(id)
  }
  vm.runInNewContext(code, { exports, require: requireMock })
  const component = exports.default
  component.render = () => null
  const renderer = vue.createRenderer({
    createComment: () => ({}), insert() {}, remove() {}, parentNode: () => null, nextSibling: () => null
  })
  const vnode = vue.h(component, { datasetId: '101', activeName: 'column' })
  const container = {}
  renderer.render(vnode, container)
  const state = vnode.component.setupState
  const req = kind => requests.filter(r => r.kind === kind).at(-1)
  const resolve = async (kind, data) => { req(kind).resolve({ data }); await flush() }
  const load = async () => {
    await resolve('fields', fields)
    await resolve('list', { records: [], total: 37 })
  }
  return { state, requests, req, resolve, load, unmount: () => renderer.render(null, container) }
}
test('current column permission component compiles and guards the save action', () => {
  const result = compileTemplate({ source: descriptor.template.content, filename: file,
    id: 'column-permission-test', compilerOptions: { bindingMetadata: script.bindings } })
  assert.equal(result.errors.length, 0)
  assert.match(descriptor.template.content, /:disabled="!permissionsReady"/)
})
test('fields and subject initialization gate saving; failure retains the editable form', async () => {
  const c = mount(), s = c.state
  try {
    s.create(null)
    assert.equal(s.update_column_permission, false)
    await c.load()
    assert.equal(s.paginationConfig.total, 37)
    s.create(null)
    s.columnPermissionForm.authTargetId = '20'
    s.changeUserList()
    await s.save()
    assert.equal(c.req('save'), undefined)
    await c.resolve('subjects', [{ id: '20', name: 'User' }])
    assert.equal(s.permissionsReady, true)
    assert.equal(s.columnPermissionForm.permissions.columns[0].selected, false)
    s.columnPermissionForm.permissions.columns[0].selected = true
    const attempt = s.save()
    assert.equal(s.saving, true)
    c.req('save').reject(new Error('network failure'))
    await attempt
    assert.equal(s.update_column_permission, true)
    assert.equal(s.columnPermissionForm.permissions.columns[0].selected, true)
    const retry = s.save()
    const data = c.req('save').args[0]
    assert.equal(data.enable, true)
    assert.equal(JSON.parse(data.permissions).columns[1].selected, false)
    c.req('save').resolve({})
    await retry
    assert.equal(s.update_column_permission, false)
  } finally { c.unmount() }
})
test('existing column restrictions and whitelist survive editing; stale whitelist is ignored', async () => {
  const c = mount(), s = c.state
  try {
    await c.load()
    s.create(existing())
    const stale = c.req('whitelist')
    s.closeDialog()
    s.create(existing())
    await c.resolve('subjects', [{ id: '20', name: 'Role' }])
    assert.equal(s.permissionsReady, false)
    await c.resolve('whitelist', [{ id: '21', name: 'Allowed' }])
    stale.resolve({ data: [{ id: '99' }] })
    await flush()
    assert.equal(s.whiteListUsers[0].id, '21')
    assert.equal(s.permissionsReady, true)
    const save = s.save()
    const data = c.req('save').args[0]
    assert.equal(data.enable, false)
    assert.equal(JSON.parse(data.permissions).columns[0].selected, true)
    assert.equal(data.whiteListUser, '["21"]')
    c.req('save').resolve({})
    await save
  } finally { c.unmount() }
})
test('missing restricted field or failed field loading blocks incomplete policy writes', async () => {
  const c = mount(), s = c.state
  try {
    c.req('fields').reject(new Error('unavailable'))
    await flush()
    assert.equal(s.fieldLoadFailed, true)
    s.create(null)
    assert.equal(s.update_column_permission, false)
    const retry = s.initFieldLists()
    await c.resolve('fields', fields)
    await retry
    s.create(existing([{ id: '9999', selected: true, opt: 'Prohibit' }]))
    await c.resolve('subjects', [])
    await c.resolve('whitelist', [])
    assert.equal(s.missingRules, true)
    assert.equal(s.permissionsReady, false)
    await s.save()
    assert.equal(c.req('save'), undefined)
  } finally { c.unmount() }
})
