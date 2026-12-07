const assert = require('node:assert/strict')
const { existsSync, readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { test } = require('node:test')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const root = resolve(__dirname, '../../src')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('both permission editors retain the four community BI resources only', () => {
  for (const name of ['UserConfig', 'ResourceConfig']) {
    const text = read('views/menu/system/auth/' + name + '.vue')
    assert.doesNotMatch(text, /data_filling|data_fill\.data_fill/)
    for (const kind of ['panel', 'screen', 'dataset', 'datasource']) {
      assert.match(text, new RegExp('id: ["\x27]' + kind + '["\x27]'))
    }
    assert.match(text, /weightLevel: 7/)
    assert.match(text, /weightLevel: 9/)
  }
})

test('retired data filling pages and entry components are absent', () => {
  for (const path of ['views/component/data-filling', 'views/menu/data/data-filling', 'views/pages/menu/data/data-filling']) {
    assert.equal(existsSync(resolve(root, path)), false)
  }
  for (const path of [
    'pages/panel/App.vue', 'views/chart/ChartView.vue', 'views/mobile/home/index.vue',
    'views/workbranch/ShortcutTable.vue', 'views/pages/visualized/data/datasource/index.vue',
    'views/system/parameter/engine/EngineEdit.vue', 'views/system/parameter/engine/EngineInfoTemplate.vue',
    'views/visualized/data/datasource/form/EditorDetail.vue'
  ]) {
    const text = read(path)
    assert.doesNotMatch(text, /data-filling|DataFilling/)
    const parsed = parse(text, { filename: path })
    assert.deepEqual(parsed.errors, [])
    const result = compileTemplate({ source: parsed.descriptor.template.content, filename: path, id: path })
    assert.deepEqual(result.errors, [])
  }
})
