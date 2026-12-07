const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { parse, compileScript, compileTemplate, compileStyleAsync } = require('@vue/compiler-sfc')
const root = resolve(__dirname, '../../src')
const read = file => readFileSync(resolve(root, file), 'utf8')
const login = read('views/login/index.vue')
test('login retains credential encryption, validation, password and MFA gates', () => {
  assert.match(login, /formRef.value.validate/)
  assert.match(login, /await ensureDekey\(\)/)
  assert.match(login, /name: rsaEncryp\(name\), pwd: rsaEncryp\(pwd\)/)
  assert.match(login, /loginApi\(param\)/)
  assert.match(login, /xpackInvalidPwd.value.init\(res.data\)/)
  assert.match(login, /xpackLoginHandler.value\?\.toMfa\(mfa\)/)
  assert.match(login, /<Handler ref="xpackLoginHandler"/)
  assert.match(login, /<InvalidPwd ref="xpackInvalidPwd" @call-back="invalidPwdCb"/)
  assert.match(login, /router.push\(\{ path: queryRedirectPath \}\)/)
})
test('branding and responsive layout respect appearance settings', () => {
  assert.match(login, /appearanceStore.getName/)
  assert.match(login, /appearanceStore.getBg/)
  assert.match(login, /appearanceStore.getLogin/)
  assert.match(login, /v-dompurify-html="footContent"/)
  assert.match(login, /<LoginBrand v-else/)
  assert.match(login, /max-width: 1024px/)
  assert.match(read('views/menu/setting/appearance/LoginPreview.vue'), /<LoginBrand v-else/)
  assert.match(read('views/login/LoginBrand.vue'), /prefers-reduced-motion/)
  for (const lang of ['zh-CN','tw','en']) {
    const s=read('locales/'+lang+'.ts')
    for (const key of ['brand_title','brand_subtitle','brand_revenue','brand_activity','brand_sources','brand_dashboard','brand_analysis','admin_contact']) {
      assert.match(s,new RegExp(key+':'))
    }
  }
})
test('Vue scripts, templates and Less styles compile', async () => {
  for (const file of ['views/login/index.vue','views/login/LoginBrand.vue','views/menu/setting/appearance/LoginPreview.vue']) {
    const {descriptor,errors}=parse(read(file),{filename:file})
    assert.deepEqual(errors,[],file)
    const script=compileScript(descriptor,{id:'login-test'})
    const template=compileTemplate({source:descriptor.template.content,filename:file,id:'login-test',compilerOptions:{bindingMetadata:script.bindings}})
    assert.deepEqual(template.errors,[],file)
    for(const style of descriptor.styles) {
      const result=await compileStyleAsync({source:style.content,filename:resolve(root,file),id:'login-test',scoped:style.scoped,preprocessLang:style.lang})
      assert.deepEqual(result.errors,[],file)
    }
  }
})
