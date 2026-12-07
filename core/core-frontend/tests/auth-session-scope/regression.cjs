// Run from core/core-frontend: node --test tests/auth-session-scope/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')

test('owned refresh preserves scope; new login and organization switch invalidate it', () => {
  const storage = new Map([['user.uid', '1'], ['user.oid', '10'], ['user.token', 'old']])
  const context = {
    exports: {},
    require: () => ({ useCache: () => ({ wsCache: { get: key => storage.get(key) } }) })
  }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/authSessionScope.ts', 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText, context)
  const {
    captureAuthScope,
    updateAuthSessionToken,
    updateAuthSessionIdentity,
    invalidateAuthSession
  } = context.exports
  const original = captureAuthScope()
  updateAuthSessionToken('old', 'new', true)
  storage.set('user.token', 'new')
  assert.equal(original(), true)
  updateAuthSessionToken('new', 'login-again', false)
  storage.set('user.token', 'login-again')
  assert.equal(original(), false)
  const current = captureAuthScope()
  storage.set('user.oid', '20')
  assert.equal(current(), false)
  const switched = captureAuthScope()
  updateAuthSessionIdentity('20', '30')
  storage.set('user.oid', '30')
  updateAuthSessionIdentity('30', '20')
  storage.set('user.oid', '20')
  assert.equal(switched(), false)
  const returned = captureAuthScope()
  invalidateAuthSession()
  assert.equal(returned(), false)
  assert.equal(switched(), false)
})
