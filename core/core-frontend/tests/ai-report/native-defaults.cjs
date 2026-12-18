const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const assert = require('node:assert/strict')
const { test } = require('node:test')

// Derive the server's finite key contract from the real editor, without executing a chart or
// accessing a dataset. Regenerate intentionally after reviewing editor defaults:
// node tests/ai-report/native-defaults.cjs --write
const target = path.resolve(
  __dirname,
  '../../../core-backend/src/main/resources/ai/report-native-defaults.properties'
)
const editor = path.resolve(__dirname, '../../src/views/chart/components/editor/util/chart.ts')
const code = fs.readFileSync(editor, 'utf8')
const marker = 'local:'
const helpers = { useI18n: () => ({ t: key => marker + key }), deepCopy: structuredClone }

function loadEditor() {
  const { stripTypeScriptTypes } = require('node:module')
  if (stripTypeScriptTypes) {
    const script = code.replace(/^import .*$/gm, '').replace(/^export /gm, '')
    return vm.runInNewContext(
      stripTypeScriptTypes(script) + '\n;({ BASE_VIEW_CONFIG, getViewConfig })',
      helpers
    )
  }
  const ts = require('typescript')
  const output = ts.transpileModule(code, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
  })
  const exports = {}
  vm.runInNewContext(output.outputText, { exports, require: () => helpers })
  return exports
}

const { BASE_VIEW_CONFIG, getViewConfig } = loadEditor()
const { customAttr, customStyle, senior } = BASE_VIEW_CONFIG
const allowedToggles = new Set([
  'customAttr.label.show',
  'customAttr.label.showQuota',
  'customAttr.label.showProportion',
  'customAttr.label.showStackQuota',
  'customStyle.legend.show'
])

function contract() {
  const lines = ['# Derived from BASE_VIEW_CONFIG by tests/ai-report/native-defaults.cjs --write']
  function visit(key, value) {
    const rule = spec => lines.push(key + '=' + spec)
    if (Array.isArray(value)) {
      if (key === 'customAttr.basicStyle.colors') return rule('palette')
      rule('array:' + value.length)
      value.forEach((item, index) => visit(key + '[' + index + ']', item))
    } else if (value && typeof value === 'object') {
      rule('object')
      Object.entries(value).forEach(([name, item]) => visit(key + '.' + name, item))
    } else if (typeof value === 'string' && value.startsWith(marker)) {
      rule('label')
    } else if (typeof value === 'string' && value.startsWith('#')) {
      rule('color')
    } else if (allowedToggles.has(key)) {
      rule('toggle')
    } else {
      assert.ok(['number', 'boolean', 'string'].includes(typeof value), key)
      rule(typeof value + ':' + value)
    }
  }
  // Match the actual JSON wire format. In particular, undefined is never an authorized key.
  const wire = JSON.parse(JSON.stringify({ customAttr, customStyle, senior }))
  Object.entries(wire).forEach(([name, item]) => visit(name, item))
  return lines.join('\n') + '\n'
}

if (process.argv.includes('--write')) fs.writeFileSync(target, contract())

test('AI server nested option contract matches the native editor defaults', () => {
  assert.equal(fs.readFileSync(target, 'utf8').replaceAll('\r\n', '\n'), contract())
})

test('every AI-native chart is a registered editor menu option with its actual icon and renderer', () => {
  for (const type of [
    'indicator', 'bar', 'bar-horizontal', 'line', 'area', 'pie', 'pie-donut', 'table-info',
    'table-normal', 'bar-stack', 'bar-stack-horizontal', 'area-stack', 'scatter', 'waterfall',
    'funnel', 'circle-packing', 'pie-rose', 'pie-donut-rose'
  ]) {
    const config = getViewConfig(type)
    assert.equal(config?.value, type)
    assert.equal(config.icon, type)
    assert.equal(config.render, type === 'indicator' ? 'custom' : 'antv')
  }
})
