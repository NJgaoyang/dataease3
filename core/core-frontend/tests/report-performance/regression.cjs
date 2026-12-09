const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')
const { webcrypto } = require('node:crypto')

const setup = () => {
  const requests = []
  let generation = 1
  let token = 'session'
  let link = false
  let clock = 0
  const context = {
    exports: {},
    crypto: webcrypto,
    performance: { now: () => clock },
    require: name => ({
      '@/utils/authSessionScope': { captureAuthScope: () => {
        const own = generation
        return () => own === generation
      } },
      '@/hooks/web/useCache': { useCache: () => ({ wsCache: { get: () => token } }) },
      '@/utils/utils': { isLink: () => link },
      '@/config/axios': { default: { post: async config => { requests.push(config) } }, __esModule: true }
    }[name])
  }
  vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/reportPerformance.ts', 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, esModuleInterop: true }
  }).outputText, context)
  return { ...context.exports, requests,
    advance: value => { clock += value }, invalidate: () => { generation++ },
    guest: () => { link = true }, logout: () => { token = null }
  }
}
const settle = () => new Promise(resolve => setImmediate(resolve))

test('one report completion sends one authenticated, bounded trace and elapsed time', async () => {
  const m = setup()
  const finish = m.beginReportPerformance('1234567890123456789')
  const trace = m.reportTrace('1234567890123456789')
  assert.match(trace, /^[a-f0-9]{32}$/)
  m.advance(425)
  finish(true)
  finish(false)
  await settle()
  assert.equal(m.requests.length, 1)
  assert.equal(m.requests[0].data.reportId, '1234567890123456789')
  assert.equal(m.requests[0].data.trace, trace)
  assert.equal(m.requests[0].data.elapsedMs, 425)
  assert.equal(m.requests[0].data.success, true)
})

test('reopening a report replaces its trace; stale sessions and share visitors never publish', async () => {
  const m = setup()
  const old = m.beginReportPerformance('1')
  const oldTrace = m.reportTrace('1')
  const current = m.beginReportPerformance('1')
  assert.notEqual(m.reportTrace('1'), oldTrace)
  old(true)
  m.advance(100)
  m.invalidate()
  current(true)
  await settle()
  assert.equal(m.requests.length, 0)
  assert.equal(m.reportTrace('1'), undefined)
  m.guest()
  assert.equal(m.beginReportPerformance('2'), undefined)
  m.logout()
  assert.equal(m.beginReportPerformance('3'), undefined)
})
