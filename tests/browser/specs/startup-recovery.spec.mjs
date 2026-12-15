import {test,expect} from '@playwright/test'
import fs from 'node:fs'
import {fileURLToPath} from 'node:url'
const frontend=fileURLToPath(new URL('../../../core/core-frontend/',import.meta.url))
const recovery=fs.readFileSync(frontend+'public/startup-recovery.js','utf8')
const fixture=async(page,{mode='ready',mobile=false}={})=>{
  let loads=0,entry=mode
  const html=fs.readFileSync(frontend+(mobile?'mobile.html':'index.html'),'utf8')
    .replace(/src="\/src\/pages\/[^"]+\/main.ts"/,'src="/entry.js"')
  await page.route('http://startup.test/**',async route=>{
    const path=new URL(route.request().url()).pathname
    if(path==='/startup-recovery.js')return route.fulfill({contentType:'application/javascript',body:recovery})
    if(path==='/entry.js'){
      if(entry==='missing')return route.fulfill({status:404,body:'missing'})
      const scripts={
        ready:"document.getElementById('app').textContent='authorized workbench';window.__deStartupRecovery.ready()",
        denied:"window.__deStartupRecovery.fail('permission')",
        hanging:"document.getElementById('app').textContent='unverified data'",
        rejected:"Promise.reject(new Error('fixture startup failure'))",
        preload:"window.dispatchEvent(new Event('vite:preloadError'))"
      }
      return route.fulfill({contentType:'application/javascript',body:scripts[entry]})
    }
    loads++
    return route.fulfill({contentType:'text/html',body:html})
  })
  await page.goto('http://startup.test/'+(mobile?'mobile.html':'')+'#/workbranch/index')
  return {loads:()=>loads,mode:value=>{entry=value}}
}
test('desktop startup survives ten consecutive successful document reloads',async({page})=>{
  const state=await fixture(page)
  for(let i=0;i<10;i++){
    await expect(page.locator('#app')).toHaveText('authorized workbench')
    await expect(page.locator('#de-startup-status')).toBeHidden()
    if(i<9)await page.reload()
  }
  expect(state.loads()).toBe(10)
})
for(const mode of ['missing','rejected','preload','denied']){
  test(mode+' startup failure displays recovery and explicit retry succeeds',async({page})=>{
    const state=await fixture(page,{mode})
    await expect(page.locator('#de-startup-title')).toHaveText('暂时无法打开页面')
    await expect(page.locator('#app')).toBeHidden()
    await expect(page.getByRole('button',{name:'重新加载'})).toBeVisible()
    await page.waitForTimeout(200)
    expect(state.loads()).toBe(1)
    state.mode('ready')
    await page.getByRole('button',{name:'重新加载'}).click()
    await expect(page.locator('#app')).toHaveText('authorized workbench')
    await expect(page.locator('#de-startup-status')).toBeHidden()
    expect(state.loads()).toBe(2)
  })
}
test('network interruption while opening mobile shows recovery without looping or leaking unverified data',async({page})=>{
  const state=await fixture(page,{mode:'hanging',mobile:true})
  await page.evaluate(()=>window.dispatchEvent(new Event('offline')))
  await expect(page.locator('#de-startup-detail')).toContainText('网络暂时不可用')
  await expect(page.locator('#app')).toBeHidden()
  await page.evaluate(()=>window.dispatchEvent(new Event('online')))
  await expect(page.locator('#de-startup-detail')).toContainText('网络已恢复')
  expect(state.loads()).toBe(1)
  state.mode('ready')
  await page.getByRole('button',{name:'重新加载'}).click()
  await expect(page.locator('#app')).toHaveText('authorized workbench')
})
test('ordinary error after ready does not refresh or hide an existing editor; forced denial stays hidden',async({page})=>{
  const state=await fixture(page)
  await page.evaluate(()=>{
    location.hash='/dashboard'
    window.dispatchEvent(new Event('vite:preloadError'))
  })
  await expect(page.locator('#app')).toBeVisible()
  await expect(page.locator('#de-startup-status')).toBeHidden()
  await page.evaluate(()=>window.__deStartupRecovery.fail('permission',true))
  await expect(page.locator('#app')).toBeHidden()
  page.once('dialog',dialog=>dialog.dismiss())
  await page.getByRole('button',{name:'重新加载'}).click()
  expect(state.loads()).toBe(1)
  await expect(page.locator('#app')).toBeHidden()
})
test('stalled startup displays recovery on deadline without automatic reload',async({page})=>{
  await page.clock.install()
  const state=await fixture(page,{mode:'hanging'})
  await page.clock.fastForward(31000)
  await expect(page.locator('#de-startup-detail')).toContainText('初始化时间较长')
  await expect(page.locator('#app')).toBeHidden()
  expect(state.loads()).toBe(1)
})

for(const mobile of [false,true]){
  test((mobile?'mobile':'desktop')+' ordinary loading delays the compact indicator, errors bypass that delay',async({page})=>{
    await fixture(page,{mode:'hanging',mobile})
    const section=page.locator('#de-startup-status section')
    const initial=await section.evaluate(el=>{
      const animation=el.getAnimations().find(a=>a.animationName==='de-startup-reveal')
      const delay=animation.effect.getTiming().delay
      animation.pause();animation.currentTime=0
      const style=getComputedStyle(el)
      return {delay,visibility:style.visibility,border:style.borderTopWidth,background:getComputedStyle(el.parentElement).backgroundColor}
    })
    expect(initial).toEqual({delay:800,visibility:'hidden',border:'0px',background:'rgb(255, 255, 255)'})
    await section.evaluate(el=>{el.getAnimations().find(a=>a.animationName==='de-startup-reveal').currentTime=900})
    await expect(page.locator('#de-startup-title')).toHaveText('正在加载…')
    await expect(page.locator('#de-startup-title')).toBeVisible()
    await expect(page.getByRole('button',{name:'重新加载'})).toBeHidden()
    await page.evaluate(()=>window.__deStartupRecovery.fail('permission'))
    await expect(page.locator('#de-startup-status')).toHaveAttribute('data-state','error')
    await expect(page.locator('#de-startup-title')).toBeVisible()
    await expect(page.locator('#de-startup-title')).toHaveText('暂时无法打开页面')
    await expect(page.getByRole('button',{name:'重新加载'})).toBeVisible()
    await expect(page.locator('#app')).toBeHidden()
  })
}

test('automatic reload reason survives navigation and is consumed only once',async({page})=>{
  await fixture(page)
  const seen=[]
  page.on('console',msg=>{if(msg.text().includes('[DataEase automatic reload]'))seen.push(msg.text())})
  await page.evaluate(()=>sessionStorage.setItem('de-pending-auto-reload',JSON.stringify({reason:'policy-generation',at:Date.now()})))
  await page.reload()
  await expect(page.locator('#app')).toHaveText('authorized workbench')
  const record=await page.evaluate(()=>({last:JSON.parse(sessionStorage.getItem('de-last-auto-reload')),pending:sessionStorage.getItem('de-pending-auto-reload')}))
  expect(record.last.reason).toBe('policy-generation')
  expect(record.pending).toBeNull()
  expect(seen).toHaveLength(1)
  await page.reload()
  await expect(page.locator('#app')).toHaveText('authorized workbench')
  expect(seen).toHaveLength(1)
})
