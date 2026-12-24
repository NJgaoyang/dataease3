const { test, expect } = require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const fs = require('node:fs/promises')
const path = require('node:path')
const os = require('node:os')
const root = path.resolve(__dirname, '../..')
let server, dir, url

test.beforeAll(async () => {
  const { createServer } = await import('vite')
  const { default: vue } = await import('@vitejs/plugin-vue')
  dir = await fs.mkdtemp(path.join(os.tmpdir(), 'de-mobile-report-'))
  await fs.writeFile(
    path.join(dir, 'mobile.html'),
    '<div id="app"></div><script type="module" src="/main.ts"></script>'
  )
  await fs.writeFile(
    path.join(dir, 'main.ts'),
    `
import {createApp,h} from 'vue'
import {RouterView} from 'vue-router_2'
import router from '@/router/mobile'
const app = createApp({render:()=>h(RouterView)})
app.config.globalProperties.$t = key => key
app.use(router).mount('#app')
`
  )
  await fs.writeFile(
    path.join(dir, 'mock.ts'),
    `
export const captureAuthScope = () => () => true
export const retainPolicyRuntime = () => () => {}
export const useUserStoreWithOut = () => ({getUid:'1'})
export const useAppearanceStoreWithOut = () => ({})
export const useCache = () => ({wsCache:{get:()=> 'fixture'}})
export const mobileCatalog = async () => ({data:{revision:'1',items:[{id:'12',name:'日报'}]}})
export const checkMobileDashboard = async () => {
  window.checked++
  if (window.holdAuth) await new Promise(resolve => { window.confirmAuth = resolve })
  if (window.deny) throw Error('denied')
}
`
  )
  await fs.writeFile(
    path.join(dir, 'runtime.ts'),
    `
import {h} from 'vue'
window.loaded++
export const dvMainStoreWithOut = () => ({
  setMobileInPc(){}, setInMobile(){}, setNowPanelTrackInfo(){}, setNowPanelJumpInfoInner(){}
})
export const MobileReportCanvas = {setup(_, {expose}){expose({restore(){}});return () => h('div','报表已打开')}}
export const initCanvasDataMobile = async (id, options, ready) => {
  window.timings.push(options.mobileTiming)
  ready({dvInfo:{type:'dashboard',status:1,mobileLayout:true},canvasDataResult:[],canvasStyleResult:{},canvasViewInfoPreview:{}})
}
export const initCanvasData = initCanvasDataMobile
`
  )
  const mock = path.join(dir, 'mock.ts')
  server = await createServer({
    configFile: false,
    root: dir,
    plugins: [vue()],
    cacheDir: path.join(dir, '.vite'),
    server: { host: '127.0.0.1', port: 0, fs: { allow: [dir, root] } },
    resolve: {
      alias: {
        'vue-router_2': path.join(root, 'node_modules/vue-router_2/dist/vue-router.mjs'),
        vue: path.join(root, 'node_modules/vue/dist/vue.runtime.esm-bundler.js'),
        '@/store/modules/user': mock,
        '@/store/modules/appearance': mock,
        '@/hooks/web/useCache': mock,
        '@/api/mobile/report': mock,
        '@/config/axios/policyRuntime': mock,
        '@/utils/authSessionScope': mock,
        '@/views/mobile/panel/mobileReportRuntime': path.join(dir, 'runtime.ts'),
        '@': path.join(root, 'src')
      }
    },
    optimizeDeps: { noDiscovery: true }
  })
  await server.listen()
  url = server.resolvedUrls.local[0] + 'mobile.html#/index'
})

test.afterAll(async () => {
  await server?.close()
  if (dir) await fs.rm(dir, { recursive: true, force: true })
})

test.beforeEach(async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.addInitScript(() => {
    window.checked = window.loaded = 0
    window.timings = []
    window.requestIdleCallback = fn => {
      window.warm = fn
      return 1
    }
    window.cancelIdleCallback = () => {
      window.warm = null
    }
  })
})

for (const mini of [false, true]) {
  test(
    (mini ? '小程序' : '手机') + '首次加载未完成也立即切页，返回后重复打开会重新校验权限',
    async ({ page }) => {
      if (mini)
        await page.addInitScript(() => {
          window.__wxjs_environment = 'miniprogram'
        })
      let release
      const blocked = new Promise(resolve => {
        release = resolve
      })
      await page.route('**/runtime.ts*', async route => {
        await blocked
        await route.continue()
      })
      await page.goto(url)
      await page.getByRole('button', { name: '日报' }).click()
      try {
        await expect(page.getByRole('status')).toBeVisible()
        await expect(page.locator('.report-card')).toHaveCount(0)
        expect(
          await page.evaluate(() => [window.checked, window.loaded, window.timings.length])
        ).toEqual([1, 0, 0])
      } finally {
        release()
      }
      await expect(page.getByText('报表已打开')).toBeVisible()
      expect(await page.evaluate(() => window.timings[0].stages.queue)).toBeGreaterThanOrEqual(0)
      await page.goBack()
      await page.evaluate(() => {
        window.deny = true
      })
      await page.getByRole('button', { name: '日报' }).click()
      await expect(page.getByRole('alert')).toContainText('无查看权限')
      expect(
        await page.evaluate(() => [window.checked, window.loaded, window.timings.length])
      ).toEqual([2, 1, 1])
    }
  )
}

test('列表空闲时只加载组件，不校验或查询任何报表', async ({ page }) => {
  await page.goto(url)
  await expect(page.getByRole('button', { name: '日报' })).toBeVisible()
  await page.evaluate(() => window.warm())
  await page.waitForFunction(() => window.loaded === 1)
  expect(await page.evaluate(() => [window.checked, window.timings.length])).toEqual([0, 0])
})

test('组件先到时等待权限校验，等待期间撤销权限不会触发画布查询', async ({ page }) => {
  await page.goto(url)
  await page.evaluate(() => {
    window.holdAuth = true
  })
  await page.getByRole('button', { name: '日报' }).click()
  await page.waitForFunction(() => window.loaded === 1 && window.confirmAuth)
  await expect(page.getByRole('status')).toBeVisible()
  expect(await page.evaluate(() => window.timings.length)).toBe(0)
  await page.evaluate(() => {
    window.dispatchEvent(new Event('de-permission-invalidated'))
    window.confirmAuth()
  })
  await expect(page.getByRole('alert')).toContainText('权限或会话已变化')
  expect(await page.evaluate(() => window.timings.length)).toBe(0)
})

test('慢速加载期间返回列表，迟到的授权不会打开旧报表', async ({ page }) => {
  await page.goto(url)
  await page.evaluate(() => {
    window.holdAuth = true
  })
  await page.getByRole('button', { name: '日报' }).click()
  await page.waitForFunction(() => window.loaded === 1 && window.confirmAuth)
  await page.goBack()
  await expect(page.getByRole('button', { name: '日报' })).toBeVisible()
  await page.evaluate(() => window.confirmAuth())
  await expect(page.getByRole('button', { name: '日报' })).toBeVisible()
  expect(await page.evaluate(() => window.timings.length)).toBe(0)
})
