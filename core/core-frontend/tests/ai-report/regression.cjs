const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const vm = require('node:vm')

const source = fs.readFileSync(path.resolve(__dirname, '../../src/views/ai-report/reportDraft.ts'), 'utf8')
const code = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true }
}).outputText

const load = () => {
  const seen = []
  const defaults = { customAttr: { base: true }, customStyle: {}, senior: {} }
  const canvas = { dashboard: { gap: 'yes' }, component: {} }
  const exports = {}
  const imports = {
    '@/views/chart/components/editor/util/chart': { BASE_VIEW_CONFIG: defaults },
    '@/views/chart/components/editor/util/dataVisualization': { DEFAULT_CANVAS_STYLE_DATA_LIGHT: canvas },
    '@/views/chart/components/js/panel': {
      getChartView(render, type) {
        if (type === 'bad') return undefined
        seen.push([render, type])
        return { setupDefaultOptions: view => {
          view.customAttr.chart = type
          return view
        }}
      }
    },
    'lodash-es': { cloneDeep: structuredClone }
  }
  vm.runInNewContext(code, { exports, require: name => imports[name] })
  return { appearance: exports.reportAppearance, defaults, seen }
}

test('only native appearance defaults are sent, not model resource IDs, filters or axes', () => {
  const { appearance, defaults, seen } = load()
  const result = appearance({
    name: 'sales',
    charts: [
      { type: 'indicator', title: 'sum', dimensions: [], metrics: [{ fieldId: '1328420982603517952', aggregation: 'sum' }] },
      { type: 'bar', title: 'regions', dimensions: ['123'], metrics: [{ fieldId: '456', aggregation: 'sum' }] }
    ]
  })
  assert.deepEqual(seen, [['custom','indicator'],['antv','bar']])
  assert.equal(result.appearances.length, 2)
  assert.equal(result.appearances[0].customAttr.chart, 'indicator')
  assert.equal(result.appearances[1].customAttr.chart, 'bar')
  assert.equal(JSON.parse(result.canvasStyleData).dvType, 'dashboard')
  assert.deepEqual(Object.keys(result.appearances[0]), ['customAttr','customStyle','senior'])
  assert.ok(!JSON.stringify(result).includes('1328420982603517952'))
  assert.equal(defaults.customAttr.chart, undefined)
})

test('rejects empty, oversized and unregistered chart plans', () => {
  const { appearance } = load()
  assert.throws(() => appearance({ charts: [] }), /invalid plan/)
  assert.throws(() => appearance({ charts: Array(13).fill({type:'bar'}) }), /invalid plan/)
  assert.throws(() => appearance({ charts: [{type:'bad'}] }), /chart unavailable/)
})
