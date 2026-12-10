// Run from core/core-frontend: node --test tests/editor-draft-recovery/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')

const setup = () => {
  const storage = new Map([['user.token', 'a'], ['user.uid', '1'], ['user.oid', '10']])
  const compile = path => ts.transpileModule(fs.readFileSync(path, 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS }
  }).outputText
  const auth = { exports: {}, require: () => ({ useCache: () => ({ wsCache: { get: key => storage.get(key) } }) }) }
  vm.runInNewContext(compile('src/utils/authSessionScope.ts'), auth)
  let finish
  const snapshot = { snapshotCacheTimes: 1, checkpointDraft: () => true }
  const context = { exports: {}, require: name => {
    if (name.includes('authSessionScope')) return auth.exports
    if (name.includes('canvasDraftCache')) return {
      flushCanvasDraft: () => new Promise(resolve => { finish = resolve }),
      hasPendingCanvasDraft: () => false
    }
    if (name.includes('snapshot')) return { snapshotStoreWithOut: () => snapshot }
    throw new Error(name)
  }}
  vm.runInNewContext(compile('src/utils/preserveEditorDraft.ts'), context)
  const start = async () => {
    const result = context.exports.preserveEditorDraft()
    for (let i = 0; i < 20 && !finish; i++) await Promise.resolve()
    assert.equal(typeof finish, 'function')
    return { result, finish }
  }
  return { start, storage, auth: auth.exports }
}
test('new login with identical user and organization cannot reload an obsolete editor', async () => {
  const c = setup()
  const pending = await c.start()
  c.auth.invalidateAuthSession()
  c.storage.set('user.token', 'new-login')
  pending.finish()
  assert.equal(await pending.result, false)
})
test('owned token rotation does not discard a successfully persisted draft', async () => {
  const c = setup()
  const pending = await c.start()
  c.auth.updateAuthSessionToken('a', 'rotated', true)
  c.storage.set('user.token', 'rotated')
  pending.finish()
  assert.equal(await pending.result, true)
})
