const assert = require('node:assert/strict')
const { existsSync, readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { test } = require('node:test')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const root = resolve(__dirname, '../../src')
const read = file => readFileSync(resolve(root, file), 'utf8')

test('header help is removed for every user and its settings cannot restore it', () => {
  const header = read('layout/components/Header.vue')
  assert.doesNotMatch(header, /TopDoc|getShowDoc/)
  assert.match(header, /<ToolboxCfg/)
  assert.match(header, /<AccountOperator/)
  assert.match(header, /data-export-center/)
  assert.equal(existsSync(resolve(root, 'layout/components/TopDoc.vue')), false)
  assert.doesNotMatch(read('store/modules/appearance.ts'), /showDoc|getHelp\(|setHelp\(/)
  assert.doesNotMatch(read('views/pages/menu/setting/appearance/index.vue'), /showDoc|topForm\.help/)
  for (const name of ['top-enterprise-trial', 'top-help-doc', 'top-product-bbs', 'top-technology']) {
    assert.equal(existsSync(resolve(root, 'assets/svg/' + name + '.svg')), false)
  }
  assert.equal(existsSync(resolve(root, 'layout/components/TopDocCard.vue')), true)
})

test('affected Vue templates compile', () => {
  for (const file of ['layout/components/Header.vue', 'layout/components/SystemCfg.vue', 'views/pages/menu/setting/appearance/index.vue']) {
    const { descriptor, errors } = parse(read(file), { filename: file })
    assert.deepEqual(errors, [], file)
    const result = compileTemplate({ source: descriptor.template.content, filename: file, id: file })
    assert.deepEqual(result.errors, [], file)
  }
})
