const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const root = resolve(__dirname, '../../src')
const read = file => readFileSync(resolve(root, file), 'utf8')

test('both legacy business types and newly created roles have the same grant columns', () => {
  const source = read('views/menu/system/auth/options.ts')
  const start = source.indexOf('export const isRoleCheckboxHidden')
  const end = source.indexOf('export const getStringWidth', start)
  const exports = {}
  vm.runInNewContext(ts.transpileModule(source.slice(start, end), {
    compilerOptions: { module: ts.ModuleKind.CommonJS }
  }).outputText, { exports })
  for (const typeCode of [0, 7]) {
    for (const auth of ['resource', 'menu']) {
      for (const level of [1, 2, 4, 5, 6, 7, 9]) {
        assert.equal(exports.isRoleCheckboxHidden({type:1,attrs:{typeCode}}, level, auth), false)
      }
    }
  }
})
test('subject and resource editors offer the same menu and resource permission levels', () => {
  const user = read('views/menu/system/auth/UserConfig.vue')
  const resource = read('views/menu/system/auth/ResourceConfig.vue')
  for (const code of [user, resource]) {
    assert.doesNotMatch(code, /maxLevel|hideRootRole\(|selectedRoleTypeCode/)
    assert.match(code, /datasource, dataset, panel, screen, menu/)
    assert.match(code, /weightLevel: 7/)
    assert.match(code, /weightLevel: 9/)
    assert.doesNotMatch(code, /isSystem \? getSubjectType\(\) : 1/)
  }
})
test('new role dialog offers only the custom role, not a privileged role type selector', () => {
  const source = read('views/menu/system/member/RoleForm.vue')
  assert.match(source, /typeCode: 0/)
  assert.match(source, /role\.custom_role/)
  assert.doesNotMatch(source, /<el-radio-group v-model="form\.typeCode"/)
})
test('changed Vue templates compile', () => {
  for (const file of [
    'views/menu/system/auth/DynamicResourceColumn.vue',
    'views/menu/system/auth/UserConfig.vue',
    'views/menu/system/auth/ResourceConfig.vue',
    'views/menu/system/member/RoleForm.vue',
    'views/menu/system/member/RoleManage.vue',
    'views/menu/system/org/AddMemberDialog.vue',
    'views/menu/system/sysuser/UserForm.vue',
    'views/system/parameter/basic/BasicEdit.vue'
  ]) {
    const {descriptor,errors}=parse(read(file),{filename:file})
    assert.deepEqual(errors,[],file)
    const result=compileTemplate({source:descriptor.template.content,filename:file,id:file})
    assert.deepEqual(result.errors,[],file)
  }
})

test('administrator resource grants are represented as implicit instead of editable', () => {
  const source = read('views/menu/system/auth/options.ts')
  const start = source.indexOf('export const isRoleCheckboxHidden')
  const end = source.indexOf('export const getStringWidth', start)
  const exports = {}
  vm.runInNewContext(ts.transpileModule(source.slice(start, end), {
    compilerOptions: { module: ts.ModuleKind.CommonJS }
  }).outputText, { exports })
  assert.equal(exports.isRoleCheckboxHidden({type:1,attrs:{typeCode:9}},7,'resource'),true)
  assert.equal(exports.isRoleCheckboxHidden({type:1,attrs:{typeCode:10}},9,'resource'),true)
  assert.match(read('views/menu/system/auth/UserConfig.vue'), /implicitAdministrator\.value/)
  assert.match(read('views/menu/system/auth/DynamicResourceColumn.vue'), /:model-value="true" disabled/)
})
