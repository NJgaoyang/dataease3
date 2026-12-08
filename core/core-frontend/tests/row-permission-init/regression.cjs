// Regression against the current row policy editor, without browser or backend I/O.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const { test } = require('node:test')
const ts = require('typescript')
const vue = require('vue')
const { parse, compileScript, compileTemplate } = require('@vue/compiler-sfc')
const { cloneDeep } = require('lodash')
const file = path.resolve(__dirname, '../../src/views/component/row-col-permission/dataset-row-permissions/index.vue')
const descriptor = parse(fs.readFileSync(file, 'utf8')).descriptor
const script = compileScript(descriptor, { id: 'row-permission-test' })
const code = ts.transpileModule(script.content, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText
const flush = async () => {
  for (let i = 0; i < 15; i++) await Promise.resolve()
  await vue.nextTick()
}
const tree = { logic: 'and', items: [{ type: 'item', fieldId: '1001', term: 'eq', value: 'X' }] }
const existing = {
  id: '501', datasetId: '101', authTargetType: 'role', authTargetId: '20',
  whiteListUser: '["21"]', whiteListRole: '[]', whiteListDept: '["22"]',
  enable: true, exportData: true, tree
}
const mount = () => {
  const requests = [], exports = {}, initialized = []
  const defer = kind => (...args) => new Promise((resolve, reject) => requests.push({ kind, args, resolve, reject }))
  const request = kind => config => defer(kind + ':' + config.url)(config.data)
  const requireMock = id => {
    if (id === 'vue') return vue
    if (id === 'lodash-es') return { cloneDeep }
    if (id === '@/hooks/web/useI18n') return { useI18n: () => ({ t: key => key }) }
    if (id === 'element-plus-secondary') return { ElMessage: Object.assign(() => {}, { success() {}, error() {} }), ElMessageBox: {} }
    if (id === '@/config/axios') return { default: { get: request('get'), post: request('post') } }
    if (id === '@/api/variable') return { searchVariableApi: defer('variables') }
    if (id === '@/api/auth') return { rowPermissionsSubjectTreeApi: defer('subjects') }
    if (id === '@/utils/propTypes') return { propTypes: { string: { def: value => ({ type: String, default: value }) } } }
    if (id === '@/components/grid-table') return { GridTable: {} }
    if (id.endsWith('.svg') || id.endsWith('.vue')) return { default: {} }
    if (id.endsWith('options.js')) return { sysParamsIlns: [] }
    throw new Error(id)
  }
  vm.runInNewContext(code, { exports, require: requireMock })
  const component = exports.default
  component.render = () => null
  const renderer = vue.createRenderer({
    createComment: () => ({}), insert() {}, remove() {}, parentNode: () => null, nextSibling: () => null
  })
  const vnode = vue.h(component, { datasetId: '101', activeName: 'row' })
  const container = {}
  renderer.render(vnode, container)
  const state = vnode.component.setupState
  state.rowAuth = { init: value => initialized.push(cloneDeep(value)), submit: () => state.save(tree) }
  const req = part => requests.filter(r => r.kind.includes(part)).at(-1)
  const resolve = async (part, data) => { req(part).resolve({ data }); await flush() }
  const load = async () => {
    await resolve('variables', [])
    await resolve('listByDatasetGroup', [{ id: '1001', name: 'Amount' }])
    await resolve('/pager/', { records: [], total: 37 })
  }
  return { state, requests, req, resolve, load, initialized, unmount: () => renderer.render(null, container) }
}
test('row editor compiles and disables save until initialization', () => {
  const result = compileTemplate({ source: descriptor.template.content, filename: file,
    id: 'row-permission-test', compilerOptions: { bindingMetadata: script.bindings } })
  assert.equal(result.errors.length, 0)
  assert.match(descriptor.template.content, /:disabled="!permissionsReady"/)
})
test('row policy waits for fields, authorization targets and whitelist; failed write retains the draft', async () => {
  const c = mount(), s = c.state
  try {
    s.create(existing)
    assert.equal(s.update_row_permission, false)
    await c.load()
    s.create(existing)
    await flush()
    assert.equal(s.treeReady, true)
    await s.save(tree)
    assert.equal(c.req('/save'), undefined)
    await c.resolve('subjects', [{ id: '20', name: 'Role' }])
    assert.equal(s.permissionsReady, false)
    await c.resolve('whiteListUsers', [{ id: '21' }])
    assert.equal(s.permissionsReady, true)
    const attempt = s.save(tree)
    assert.equal(s.loadingRowPermission, true)
    await s.save(tree)
    assert.equal(c.requests.filter(r => r.kind.endsWith('/save')).length, 1)
    c.req('/save').reject(new Error('unavailable'))
    await attempt
    assert.equal(s.update_row_permission, true)
    assert.equal(s.loadingRowPermission, false)
    assert.equal(s.rowPermissionForm.authTargetId, '20')
    const retry = s.save(tree)
    const data = c.req('/save').args[0]
    assert.equal(data.whiteListUser, '["21"]')
    assert.equal(data.whiteListDept, '["22"]')
    assert.equal(data.exportData, true)
    c.req('/save').resolve({})
    await retry
    assert.equal(s.update_row_permission, false)
  } finally { c.unmount() }
})
test('obsolete whitelist and subject responses cannot restore a previous target', async () => {
  const c = mount(), s = c.state
  try {
    await c.load()
    s.create(existing)
    const staleSubject = c.req('subjects'), staleWhitelist = c.req('whiteListUsers')
    s.clearData()
    s.create({ ...existing, authTargetId: '30', whiteListUser: '["31"]' })
    await c.resolve('subjects', [{ id: '30', name: 'New' }])
    await c.resolve('whiteListUsers', [{ id: '31' }])
    staleSubject.resolve({ data: [{ id: '20' }] })
    staleWhitelist.resolve({ data: [{ id: '21' }] })
    await flush()
    assert.equal(s.targetObjs[0].id, '30')
    assert.equal(s.whiteListUsers[0].id, '31')
    assert.equal(s.permissionsReady, true)
  } finally { c.unmount() }
})
test('stored system variable policies preserve the UI target type and malformed rules cannot be saved', async () => {
  const c = mount(), s = c.state
  try {
    await c.load()
    s.create({ ...existing, authTargetType: 'sysparams', authTargetId: null })
    await flush()
    assert.equal(s.rowPermissionForm.authTargetType, 'sysParams')
    const subjects = c.requests.filter(r => r.kind === 'subjects')
    subjects.forEach(r => r.resolve({ data: [] }))
    await flush()
    assert.equal(s.permissionsReady, true)
    s.clearData()
    s.create({ ...existing, tree: null, expressionTree: '{' })
    await flush()
    assert.equal(s.storedPolicyInvalid, true)
    await s.save(tree)
    assert.equal(c.req('/save'), undefined)
  } finally { c.unmount() }
})
