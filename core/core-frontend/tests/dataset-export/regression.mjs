import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'
import { parse } from '@vue/compiler-sfc'
import ts from 'typescript'

const script = parse(readFileSync('src/views/pages/visualized/data/dataset/index.vue', 'utf8'))
  .descriptor.scriptSetup.content
const source = ts.createSourceFile('dataset.tsx', script, ts.ScriptTarget.Latest, true)
const save = source.statements.find(
  node =>
    ts.isVariableStatement(node) &&
    node.declarationList.declarations.some(d => d.name.getText(source) === 'save')
)
const code = ts.transpile(save.getText(source), { target: ts.ScriptTarget.ES2022 })

for (const embedded of [true, false]) {
  test(`dataset export retains the submitted name and releases the download URL (embedded=${embedded})`, async () => {
    const actions = []
    const data = new Blob(['workbook'])
    const form = { value: { name: 'original' } }
    const loading = { value: false }
    const link = { click: () => actions.push(link.download), remove: () => actions.push('remove') }
    const context = {
      nodeInfo: { id: '9007199254740993' },
      exportForm: form,
      exportDatasetLoading: loading,
      showExport: { value: true },
      isDataEaseBi: { value: embedded },
      appStore: { getIsIframe: false },
      wsCache: { get: () => 'sync' },
      exportDatasetData: async request => {
        assert.equal(request.id, '9007199254740993')
        assert.equal(request.filename, 'original')
        assert.equal(request.dataEaseBi, embedded)
        actions.push('post')
        return { data }
      },
      exportData: 'export center',
      openMessageLoading: value => actions.push(value),
      document: {
        createElement: () => link,
        body: { appendChild: element => assert.equal(element, link) }
      },
      URL: {
        createObjectURL: blob => {
          assert.equal(blob, data)
          return 'blob:test'
        },
        revokeObjectURL: url => actions.push(url)
      },
      setTimeout: fn => fn()
    }
    const submit = runInNewContext(code + '\nsave', context)
    submit({ items: [], logic: 'or' })
    form.value.name = 'changed'
    submit({ items: [], logic: 'or' })
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(loading.value, false)
    assert.equal(context.showExport.value, false)
    assert.deepEqual(
      actions,
      embedded ? ['post', 'original.xlsx', 'remove', 'blob:test'] : ['post', 'export center']
    )
  })
}
