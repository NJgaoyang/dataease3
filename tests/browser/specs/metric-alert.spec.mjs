import { test, expect } from '@playwright/test'

async function expectCenteredRule(page) {
  const panel = page.locator('.ed-dialog.metric-rule-dialog')
  await expect(panel).toBeVisible()
  await expect
    .poll(() =>
      panel.evaluate(el => {
        const box = el.getBoundingClientRect()
        return Math.max(
          Math.abs(box.left + box.right - innerWidth),
          Math.abs(box.top + box.bottom - innerHeight)
        )
      })
    )
    .toBeLessThan(2)
  await expect(panel.getByRole('button', { name: '保存' })).toBeInViewport({ ratio: 1 })
}

test('chart shortcut, dry run, save and pause', async ({ page }) => {
  await page.goto('/?chartId=1000000000000000002')
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('新增用户')
  await expect(dialog).toContainText('在租用户统计')
  await expectCenteredRule(page)
  await dialog.getByRole('combobox', { name: '图表' }).click()
  await expect(page.getByRole('option', { name: '用户日报统计' })).toBeVisible()
  await page.keyboard.press('Escape')
  await dialog.locator('input[maxlength="80"]').fill('新增用户异常')
  await dialog.getByText('试算（不推送）').click()
  await expect(dialog.getByText('汇总 692')).toBeInViewport()
  await expectCenteredRule(page)
  expect(await page.evaluate(() => window.posts)).toEqual(['preview'])
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByText('新增用户异常')).toBeVisible()
  const buttons = page.locator('.rule-actions button')
  await expect(buttons).toHaveCount(3)
  const tops = await buttons.evaluateAll(items =>
    items.map(item => item.getBoundingClientRect().top)
  )
  expect(new Set(tops).size).toBe(1)
  await page.getByText('编辑', { exact: true }).click()
  await expectCenteredRule(page)
  await expect(dialog.locator('input[maxlength="80"]')).toHaveValue('新增用户异常')
  await dialog.getByRole('button', { name: '取消' }).click()
  await expect(dialog).toBeHidden()
  await page.getByText('暂停', { exact: true }).click()
  await expect(page.getByText('已暂停')).toBeVisible()
  expect(await page.evaluate(() => window.posts)).toEqual(['preview', 'rules', 'rules/9/enable'])
})

test('channel creation does not automatically push or display secrets', async ({ page }) => {
  await page.goto('/')
  await page.getByText('通知渠道').click()
  await page.getByText('添加机器人').click()
  const dialog = page.getByRole('dialog')
  await dialog.locator('input[maxlength="80"]').fill('日报群')
  await dialog.locator('input[type=password]').first().fill('fixture-only')
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByText('日报群')).toBeVisible()
  expect(await page.evaluate(() => window.posts)).toEqual(['channels'])
  await expect(page.locator('body')).not.toContainText('fixture-only')
})

test('new rule stays centered with a scrollable body on short screens', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/')
  await page.getByRole('button', { name: '新建告警' }).click()
  await expectCenteredRule(page)
  await page.setViewportSize({ width: 1024, height: 560 })
  await expectCenteredRule(page)
  const panel = page.locator('.metric-rule-dialog')
  const body = panel.locator('.ed-dialog__body')
  expect(await body.evaluate(el => el.scrollHeight > el.clientHeight)).toBe(true)
  await body.evaluate(el => {
    el.scrollTop = el.scrollHeight
  })
  await expect(panel.locator('.ed-dialog__header')).toBeInViewport({ ratio: 1 })
  await expectCenteredRule(page)
  await panel.getByText('添加机器人').click()
  await expect(page.getByRole('dialog')).toHaveCount(2)
  await page.getByRole('dialog', { name: '添加机器人' }).getByText('取消').click()
  await expectCenteredRule(page)
  await panel.getByText('取消').click()
  await expect(panel).toBeHidden()
  expect(await page.evaluate(() => window.posts)).toEqual([])
})

test('linked rules block channel removal until reassigned, even while paused', async ({ page }) => {
  await page.goto('/?chartId=1000000000000000002')
  const dialog = page.getByRole('dialog')
  await dialog.locator('input[maxlength="80"]').fill('用户异常')
  await dialog.getByRole('button', { name: '保存' }).click()
  await page.getByText('通知渠道').click()
  const original = page.getByRole('row').filter({ has: page.getByText('运营', { exact: true }) })
  const remove = original.getByRole('button', { name: '删除' })
  await expect(remove).toBeDisabled()
  await expect(original).toContainText('点击规则名更换机器人')
  await page.getByText('告警规则', { exact: true }).click()
  await page.getByText('暂停', { exact: true }).click()
  await expect(page.getByText('已暂停')).toBeVisible()
  await page.getByText('通知渠道').click()
  await expect(remove).toBeDisabled()
  await page.getByText('添加机器人').click()
  await dialog.locator('input[maxlength="80"]').fill('新渠道')
  await dialog.locator('input[type=password]').first().fill('fixture-only')
  await dialog.getByRole('button', { name: '保存' }).click()
  await original.getByRole('button', { name: '用户异常 (已暂停)' }).click()
  await dialog
    .locator('.ed-select')
    .filter({ has: page.getByRole('combobox', { name: '钉钉群机器人' }) })
    .click()
  await page.getByRole('option', { name: '新渠道' }).click()
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(remove).toBeEnabled()
  const replacement = page
    .getByRole('row')
    .filter({ has: page.getByText('新渠道', { exact: true }) })
  await expect(replacement).toContainText('用户异常')
  await expect(replacement.getByRole('button', { name: '删除' })).toBeDisabled()
  await remove.click()
  await page.locator('.ed-message-box__btns .ed-button--primary').click()
  await expect(original).toHaveCount(0)
  await expect(replacement).toBeVisible()
  expect(await page.evaluate(() => window.posts)).toEqual([
    'rules',
    'rules/9/enable',
    'channels',
    'rules/9',
    'channels/45/delete'
  ])
})
