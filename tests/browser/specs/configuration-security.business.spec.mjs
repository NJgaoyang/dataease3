import { test, expect } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { enterOrganization } from '../fixtures/configuration-security/organization.mjs'
const root = fileURLToPath(new URL('../../../', import.meta.url))
const settings = Object.fromEntries(
  fs
    .readFileSync(path.join(root, '.codex/playwright_mcp/.env.local'), 'utf8')
    .split('\n')
    .filter((line) => /^TEST_(USERNAME|PASSWORD)=/.test(line))
    .map((line) => {
      const index = line.indexOf('=')
      return [line.slice(0, index), JSON.parse(line.slice(index + 1))]
    })
)

async function login(page) {
  await page.goto('/#/login')
  await expect(page.locator('input[type="password"]')).toBeVisible({
    timeout: 30000
  })
  await page
    .locator('input')
    .filter({ visible: true })
    .first()
    .fill(settings.TEST_USERNAME)
  await page.locator('input[type="password"]').fill(settings.TEST_PASSWORD)
  const loginResponse = page.waitForResponse((response) =>
    response.url().includes('/login/localLogin')
  )
  await page.getByRole('button', { name: /登\s*录|Login/i }).click()
  const login = await (await loginResponse).json()
  expect(login.code, 'test account must authenticate').toBe(0)
  await page.waitForFunction(() => !location.hash.includes('login'))
}

async function revealAndCopy(page, title, expected, passwordSelector) {
  const drawer = page.getByRole('dialog').first()
  await drawer.locator('[class*="-input__password"]').first().click()
  const dialog = page.getByRole('dialog', { name: title, exact: true })
  await expect(dialog).toBeVisible()
  await dialog
    .getByLabel('当前用户密码', { exact: true })
    .fill(settings.TEST_PASSWORD)
  await dialog.getByRole('button', { name: '验证并查看' }).click()
  const region = dialog.getByRole('region', { name: '已保存的敏感信息' })
  await expect(region).toBeVisible()
  expect((await region.textContent()) === expected).toBe(true)
  await page.evaluate((expected) => {
    const original = document.execCommand
    window.__copyBusiness = {
      ok: false,
      restore: () => {
        document.execCommand = original
      }
    }
    document.execCommand = (command) => {
      if (command !== 'copy') return original.call(document, command)
      window.__copyBusiness.ok =
        document.activeElement instanceof HTMLTextAreaElement &&
        document.activeElement.value === expected
      return true
    }
  }, expected)
  try {
    await dialog.getByRole('button', { name: '复制', exact: true }).click()
    expect(await page.evaluate(() => window.__copyBusiness.ok)).toBe(true)
    await expect(region.locator('textarea')).toHaveCount(0)
  } finally {
    await page.evaluate(() => {
      window.__copyBusiness.restore()
      delete window.__copyBusiness
    })
  }
  await dialog.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(dialog).not.toBeVisible()
  await expect(
    drawer.getByRole('textbox', { name: passwordSelector, exact: true })
  ).toHaveValue('******')
}

const fixturePath = '/private/tmp/de-configuration-mysql-fixture.json'

test('engine actual API save, masked edits, reveal, copy and connection reuse', async ({
  page
}) => {
  const fixture = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))
  const name = `codex-security-engine-${Date.now()}`
  const manifestPath = '/private/tmp/de-security-engine-test.json'
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'))
  expect(manifest.originalCount).toBe(0)
  fs.writeFileSync(manifestPath, JSON.stringify({ ...manifest, name }), {
    mode: 0o600
  })
  await login(page)
  const id = await page.evaluate(
    async ({ name, fixture }) => {
      const { default: request } = await import('/src/config/axios/index.ts')
      const configuration = {
        ...fixture,
        urlType: 'hostName',
        useSSH: false,
        extraParams:
          'connectTimeout=3000&socketTimeout=3000&allowPublicKeyRetrieval=true',
        initialPoolSize: 1,
        minPoolSize: 1,
        maxPoolSize: 2,
        queryTimeout: 30
      }
      const data = {
        name,
        type: 'mysql',
        configuration: btoa(JSON.stringify(configuration)),
        enableDataFill: false
      }
      await request.post({ url: '/engine/validate', data })
      await request.post({ url: '/engine/save', data })
      const engine = (await request.get({ url: '/engine/getEngine' })).data
      if (JSON.parse(engine.configuration).password !== '******')
        throw new Error('Engine response was not masked')
      return engine.id
    },
    { name, fixture }
  )
  expect(id).toBeTruthy()
  await enterOrganization(page)
  try {
    await page.evaluate(async () => {
      await document
        .querySelector('#app')
        .__vue_app__.config.globalProperties.$router.push(
          '/sys-setting/parameter'
        )
    })
  } catch (error) {
    if (!String(error).includes('Execution context was destroyed')) throw error
    await page.waitForLoadState('domcontentloaded')
  }
  await page.getByRole('tab', { name: '引擎设置', exact: true }).click()
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  await revealAndCopy(page, '查看引擎连接信息', fixture.password, '密码')
  const drawer = page.getByRole('dialog').first()
  const save = page.waitForResponse((response) =>
    response.url().endsWith('/engine/save')
  )
  await drawer.getByRole('button', { name: '保存', exact: true }).click()
  expect((await (await save).json()).code).toBe(0)
  await expect(drawer).not.toBeVisible()
  const result = await page.evaluate(async (id) => {
    const { default: request } = await import('/src/config/axios/index.ts')
    const engine = (await request.get({ url: '/engine/getEngine' })).data
    const cfg = JSON.parse(engine.configuration)
    let targetRejected = false
    try {
      await request.post({
        url: '/engine/save',
        data: {
          ...engine,
          configuration: btoa(
            JSON.stringify({
              ...cfg,
              host: cfg.host === '127.0.0.2' ? '127.0.0.3' : '127.0.0.2'
            })
          )
        }
      })
    } catch {
      targetRejected = true
    }
    cfg.queryTimeout = 45
    await request.post({
      url: '/engine/save',
      data: {
        ...engine,
        description: 'synthetic regression',
        configuration: btoa(JSON.stringify(cfg))
      }
    })
    const check = await request.post({ url: `/engine/validate/${id}` })
    const updated = (await request.get({ url: '/engine/getEngine' })).data
    return {
      targetRejected,
      connected: check.code === 0,
      masked: JSON.parse(updated.configuration).password === '******',
      edited: JSON.parse(updated.configuration).queryTimeout === 45
    }
  }, id)
  expect(result).toEqual({
    targetRejected: true,
    connected: true,
    masked: true,
    edited: true
  })
})
