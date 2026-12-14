import {test,expect} from '@playwright/test'
import fs from 'node:fs'
import {createRequire} from 'node:module'
import {fileURLToPath} from 'node:url'
const frontend=fileURLToPath(new URL('../../../core/core-frontend/',import.meta.url))
const require=createRequire(frontend+'package.json')
const ts=require('typescript')
const compile=name=>ts.transpileModule(fs.readFileSync(frontend+'src/utils/'+name+'.ts','utf8'),{
 compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}
}).outputText
const auth=compile('authSessionScope'),editor=compile('openReportEditor')
const body=JSON.stringify(auth),helper=JSON.stringify(editor)
const html='<!doctype html><body><button id="a">编辑A</button><button id="b">编辑B</button><button id="screen">编辑大屏</button><button id="self">当前页编辑</button><script>'+
  'const storage=new Map([["user.uid","11"],["user.oid","21"],["user.token","fixture"]]);'+
  'const cache={useCache:()=>({wsCache:{get:key=>storage.get(key)}})};'+
  'const evaluate=(code,require)=>{const exports={};new Function("exports","require",code)(exports,require);return exports};'+
  'const auth=evaluate('+body+',()=>cache);'+
  'const editor=evaluate('+helper+',name=>name.endsWith("useCache")?cache:auth);'+
  'window.switchOrg=()=>storage.set("user.oid","22");'+
  'window.unsaved="initial";'+
  'document.querySelector("#a").onclick=()=>editor.openReportEditor("#/dashboard?resourceId=9007199254740993","dashboard","9007199254740993","_blank");'+
  'document.querySelector("#b").onclick=()=>editor.openReportEditor("#/dashboard?resourceId=9007199254740992","dashboard","9007199254740992","_blank");'+
  'document.querySelector("#screen").onclick=()=>editor.openReportEditor("#/dvCanvas?dvId=9007199254740993","dataV","9007199254740993","_blank");'+
  'document.querySelector("#self").onclick=()=>editor.openReportEditor("#/dashboard?resourceId=9","dashboard","9","_self");</script></body>'
const setup=async(page,context)=>{
 await context.route('http://editor.test/**',route=>route.fulfill({contentType:'text/html',body:html}))
 await page.goto('http://editor.test/#/workbranch/index')
}
const popup=async(page,selector)=>{
 const [child]=await Promise.all([page.waitForEvent('popup'),page.locator(selector).click()])
 await child.waitForLoadState()
 return child
}
test('same report reuses actual Chromium tab and retains unsaved state and document',async({page,context})=>{
 await setup(page,context)
 const a=await popup(page,'#a')
 await a.evaluate(()=>window.unsaved='edited but not saved')
 const start=await a.evaluate(()=>performance.timeOrigin)
 await page.locator('#a').click()
 await page.locator('#a').click()
 expect(context.pages()).toHaveLength(2)
 expect(await a.evaluate(()=>window.unsaved)).toBe('edited but not saved')
 expect(await a.evaluate(()=>performance.timeOrigin)).toBe(start)
 const b=await popup(page,'#b')
 const screen=await popup(page,'#screen')
 expect(context.pages()).toHaveLength(4)
 expect(b.url()).toContain('9007199254740992')
 expect(screen.url()).toContain('#/dvCanvas')
 await a.close()
 const reopened=await popup(page,'#a')
 expect(reopened.url()).toContain('9007199254740993')
 expect(context.pages()).toHaveLength(4)
})
test('different route or organization never takes over existing editor; current page setting works',async({page,context})=>{
 await setup(page,context)
 const a=await popup(page,'#a')
 await a.evaluate(()=>location.hash='/dashboard?resourceId=5')
 const next=await popup(page,'#a')
 expect(a.url()).toContain('resourceId=5')
 await page.evaluate(()=>window.switchOrg())
 const third=await popup(page,'#a')
 expect(third).not.toBe(next)
 await page.locator('#self').click()
 await expect(page).toHaveURL(/resourceId=9$/)
 expect(context.pages()).toHaveLength(4)
})
