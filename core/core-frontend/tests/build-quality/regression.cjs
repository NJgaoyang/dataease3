// Run: node --test tests/build-quality/regression.cjs
const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const ts = require('typescript')
const { scanScript, scanSource, findCycles, summarizeChunks } = require('../../config/build-quality.cjs')
const root = path.resolve(__dirname, '../..')
const read = file => fs.readFileSync(path.join(root, file), 'utf8')
const load = file => {
  const context = { exports: {} }
  vm.runInNewContext(ts.transpileModule(read(file), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  return context.exports
}

test('source inventory detects executable code, duplicates and debug logs, not strings or comments', () => {
  const source = 'const x = { a: 1, a: 2 }; eval("x"); new Function("return 1"); globalThis["eval"]("x"); console.debug(x); // eval("ignored")\nconst msg = "eval(x)"; const other = { get a() { return 1 }, set a(v) {} };'
  assert.deepEqual(scanScript(source, 'example.ts').map(item => item.kind),
    ['duplicate-key', 'dynamic-code', 'dynamic-code', 'dynamic-code', 'debug-log'])
})

test('all locales and application scripts are inventoried; known custom_role duplicates are gone', () => {
  const report = scanSource(root)
  assert.ok(report.files > 100)
  assert.equal(report.findings.filter(item =>
    /^src\/locales\/(zh-CN|en|tw)\.ts$/.test(item.file) &&
    item.kind === 'duplicate-key' && item.detail === 'custom_role').length, 0)
})

test('warning message interpolation is data, not executable code or HTML markup', () => {
  const { renderQuotaTemplate, renderContentTemplate } =
    load('src/views/component/threshold-warning/form/messageTemplate.ts')
  const quota = renderQuotaTemplate({ id: '42" onclick="bad', name: '<img src=x>&' })
  assert.match(quota, /changeText-42&quot; onclick=&quot;bad/)
  assert.match(quota, /&lt;img src=x&gt;&amp;/)
  assert.doesNotMatch(quota, /<img/)
  const content = renderContentTemplate(quota, key => key)
  assert.ok(content.includes(quota))
  assert.match(content, /changeText-0/)
  assert.match(content, /changeText-1/)
  assert.match(content, /changeText-2/)
  assert.match(content, /threshold\.trigger_alarm/)
  assert.doesNotMatch(read('src/views/component/threshold-warning/form/ThresholdWarnForm.vue'), /\beval\s*\(/)
  assert.doesNotMatch(read('src/views/chart/components/js/util.ts'), /\beval\s*\(/)
})

test('policy requests require the initialized authenticated client', async () => {
  const { getPolicyService, registerPolicyService } = load('src/config/axios/policyService.ts')
  await assert.rejects(getPolicyService(), /not initialized/)
  const service = () => Promise.resolve({ data: { revision: '1' } })
  registerPolicyService(service)
  assert.equal(await getPolicyService(), service)
})

test('static cycles are identified without treating dynamic edges as cycles', () => {
  const graph = new Map([['a', ['b']], ['b', ['a']], ['c', ['c']], ['d', ['a']], ['e', []]])
  assert.deepEqual(findCycles(graph), [['a', 'b'], ['c']])
})

test('entrypoint metrics count each shared chunk once and exclude deferred imports', () => {
  const make = (fileName, imports, dynamicImports, isEntry = false) =>
    ({ type: 'chunk', fileName, name: fileName, imports, dynamicImports, isEntry, code: 'x', modules: {} })
  const summary = summarizeChunks({
    pc: make('index.js', ['shared.js', 'shared.js'], ['lazy.js'], true),
    mobile: make('mobile.js', ['shared.js'], [], true),
    common: make('shared.js', [], ['lazy.js']),
    lazy: make('lazy.js', [], [])
  })
  assert.equal(summary.entrypoints.length, 2)
  for (const entry of summary.entrypoints) {
    assert.equal(entry.bytes, 2)
    assert.deepEqual(entry.dynamicImports, ['lazy.js'])
  }
})
