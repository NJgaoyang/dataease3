const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const ts = require('typescript')
const vm = require('node:vm')
const root = resolve(__dirname, '../../src')
const read = name => readFileSync(resolve(root, name), 'utf8')
const exportsObject = {}
vm.runInNewContext(ts.transpileModule(read('views/authorization/external-login.ts'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText, { exports: exportsObject })
const { externalLoginDestination, externalLoginData } = exportsObject

test('only safe local redirects and supported mobile routes are retained', () => {
  for (const value of ['https://evil.invalid', '//evil.invalid', '/%2fevil', '/authorization', '/login', '/\\evil', '/preview#x']) {
    assert.equal(externalLoginDestination(value, false), '/workbranch/index')
  }
  assert.equal(externalLoginDestination('/preview?dvId=123', false), '/preview?dvId=123')
  assert.equal(externalLoginDestination('/preview?dvId=123', true), '/preview?dvId=123')
  assert.equal(externalLoginDestination('/workbranch/index', true), '/index')
  assert.equal(externalLoginDestination('/preview?dvId=123', true, true), '/index')
  assert.equal(externalLoginDestination('/panel/mobile?dvId=123', true, true), '/panel/mobile?dvId=123')
})
test('only successful nonexpired token response is accepted', () => {
  assert.equal(externalLoginData({code:0,data:{token:'jwt',exp:2000}},true,1000).token,'jwt')
  for (const result of [{code:1,data:{token:'jwt',exp:2000}},{code:0,data:{token:'jwt',exp:999}},{code:0,data:{token:'',exp:2000}},null]) {
    assert.throws(()=>externalLoginData(result,true,1000))
  }
  assert.throws(()=>externalLoginData({code:0,data:{token:'jwt',exp:2000}},false,1000))
})
test('desktop and mobile authorization routes bypass old-session initialization and use one-time exchange', () => {
  for(const router of ['index','mobile']) assert.match(read('router/'+router+'.ts'), /path: '\/authorization'/)
  for(const guard of ['permission.ts','permissionMobile.ts']) assert.match(read(guard), /if \(to\.path === '\/authorization'\)/)
  const page = read('views/authorization/index.vue')
  assert.match(page, /credentials: 'omit'/)
  assert.match(page, /body: JSON.stringify\(\{ ticket \}\)/)
  assert.ok(page.indexOf('history.replaceState') < page.indexOf('await fetch'))
  assert.ok(page.indexOf('user.clear()') < page.indexOf('user.setToken(data.token)'))
  assert.match(page, /previousToken !== wsCache.get\('user.token'\)/)
  assert.match(page, /window.location.reload\(\)/)
  const {descriptor,errors}=parse(page,{filename:'authorization.vue'})
  assert.deepEqual(errors,[])
  assert.deepEqual(compileTemplate({source:descriptor.template.content,filename:'authorization.vue',id:'authorization'}).errors,[])
})
