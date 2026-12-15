// Run: node --test tests/route-config-parallel/regression.cjs
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { test } = require('node:test')
const source = fs.readFileSync(process.env.PERMISSION_SOURCE || 'src/permission.ts', 'utf8')
const ast = ts.createSourceFile('permission.ts', source, ts.ScriptTarget.Latest, true)
const guard = ast.statements.find(node => ts.isExpressionStatement(node) &&
  ts.isCallExpression(node.expression) && node.expression.expression.getText(ast) === 'router.beforeEach')
const statements = guard.expression.arguments[0].body.statements
const start = statements.findIndex(node => node.getText(ast).includes('const needsFontList'))
const end = statements.findIndex((node, i) => i > start && ts.isIfStatement(node))
assert.ok(start >= 0 && end > start)
// Execute the actual initialization block, including its cache writes.
const code = ts.transpileModule(`(async () => { ${statements.slice(start, end).map(node => node.getText(ast)).join('\n')} })()`, {
  compilerOptions: { target: ts.ScriptTarget.ES2020 }
}).outputText
const helpers = {exports:{},console:{warn:()=>{}}}
vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/startupRecovery.ts','utf8'),{
  compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}
}).outputText,helpers)
const setup = (path = '/dashboard') => {
  const calls = []
  const pending = []
  const writes = []
  const request = name => () => {
    calls.push(name)
    return new Promise((resolve, reject) => pending.push({ name, resolve, reject }))
  }
  const result = vm.runInNewContext(code, {
    to: { path },
    optionalStartupConfig: helpers.exports.optionalStartupConfig,
    appearanceStore: { setAppearance: request('appearance'), setFontList: request('fonts') },
    appStore: { setCommunityCapabilities: request('capabilities') },
    getDefaultSettings: request('defaults'),
    getCachedDefaultSettings: request('defaults'),
    wsCache: { set: (...args) => writes.push(args) }
  })
  return { result, calls, pending, writes }
}
test('all configuration requests start before any response and navigation waits for all', async () => {
  const ctx = setup()
  assert.deepEqual(ctx.calls, ['appearance', 'fonts', 'capabilities', 'defaults'])
  const settings = { 'basic.defaultSort': 'custom-sort', 'basic.defaultOpen': 'custom-open', 'basic.embeddedExportMode': 'async' }
  let complete = false
  ctx.result.then(() => { complete = true })
  ctx.pending[3].resolve(settings)
  ctx.pending[1].resolve()
  ctx.pending[2].resolve()
  await Promise.resolve()
  assert.equal(complete, false)
  assert.deepEqual(ctx.writes, [])
  ctx.pending[0].resolve()
  await ctx.result
  assert.deepEqual(ctx.writes, [
    ['TreeSort-backend', 'custom-sort'], ['open-backend', 'custom-open'], ['embeddedExportMode-backend', 'async']
  ])
})
test('missing settings retain existing fallback values', async () => {
  const ctx = setup()
  ctx.pending.forEach(item => item.resolve(item.name === 'defaults' ? {} : undefined))
  await ctx.result
  assert.deepEqual(ctx.writes, [
    ['TreeSort-backend', '1'], ['open-backend', '0'], ['embeddedExportMode-backend', 'sync']
  ])
})
for (const failing of ['appearance', 'fonts', 'defaults']) {
  test(failing+' optional configuration failure uses safe presentation defaults', async () => {
    const ctx = setup()
    ctx.pending.forEach(item => item.name === failing ? item.reject(new Error('unavailable')) : item.resolve({}))
    await ctx.result
    assert.deepEqual(ctx.writes, [['TreeSort-backend','1'],['open-backend','0'],['embeddedExportMode-backend','sync']])
  })
}
for (const failing of ['appearance', 'fonts', 'capabilities', 'defaults']) {
  test(failing+' authentication rejection does not apply partial defaults', async () => {
    const ctx=setup()
    const error={httpStatus:401,category:'UNAUTHENTICATED'}
    const rejected=assert.rejects(ctx.result,e=>e===error)
    ctx.pending.forEach(item=>item.name===failing?item.reject(error):item.resolve({}))
    await rejected
    assert.deepEqual(ctx.writes,[])
  })
}
test('capability failure is never treated as an optional presentation setting',async()=>{
  const ctx=setup()
  const rejected=assert.rejects(ctx.result,/capability unavailable/)
  ctx.pending.forEach(item=>item.name==='capabilities'?item.reject(new Error('capability unavailable')):item.resolve({}))
  await rejected
  assert.deepEqual(ctx.writes,[])
})
test('workbench and login do not load the custom font list', async () => {
  for (const path of ['/workbranch/index', '/login', '/401']) {
    const ctx = setup(path)
    assert.deepEqual(ctx.calls, ['appearance', 'capabilities', 'defaults'])
    ctx.pending.forEach(item => item.resolve(item.name === 'defaults' ? {} : undefined))
    await ctx.result
  }
})
