import { expect, test } from '@playwright/test'

// Opt-in synthetic AI draft only. Never change the title value or save, publish, or call a model.
const editorPath = process.env.AI_REPORT_NATIVE_EDITOR_PATH
const editorTitles = process.env.AI_REPORT_NATIVE_EDITOR_TITLES
const fixture = editorPath || editorTitles ? test : test.skip

function readFixture(baseURL) {
  if (
    !baseURL ||
    !/^\/?#\/(?:dashboard\?resourceId|dvCanvas\?dvId)=[1-9]\d{0,18}$/.test(editorPath || '')
  ) {
    throw new Error('Provide a same-origin editor path for a prepared development draft')
  }
  let titles
  try {
    titles = JSON.parse(editorTitles)
  } catch {
    throw new Error('Provide the expected visible chart titles as a JSON array')
  }
  if (
    !Array.isArray(titles) ||
    !titles.length ||
    titles.length > 24 ||
    new Set(titles).size !== titles.length ||
    titles.some(title => typeof title !== 'string' || !title.trim() || title.length > 80)
  ) {
    throw new Error('Provide one to 24 unique titles from the synthetic draft')
  }
  return { url: new URL(editorPath, baseURL), titles }
}

async function renderedChart(page, title) {
  const heading = page.getByTitle(title, { exact: true })
  const chart = page.locator('.bash-shape .chart-area[data-chart-runtime]').filter({ has: heading })
  await expect(chart).toHaveCount(1, { timeout: 30_000 })
  await chart.scrollIntoViewIfNeeded()
  await expect(chart).toHaveClass(/\breport-load-finish\b/, { timeout: 60_000 })
  // The native editor uses G2, S2 and DeIndicator. A title-only tile or error surface fails.
  await expect.poll(
    () => chart.evaluate(node => {
      const content = node.querySelectorAll('.canvas-content canvas, .canvas-content svg, .indicator-value')
      return Array.from(content).some(element => {
        const bounds = element.getBoundingClientRect()
        if (bounds.width < 1 || bounds.height < 1 || getComputedStyle(element).visibility === 'hidden')
          return false
        if (element instanceof HTMLCanvasElement) return element.width > 0 && element.height > 0
        if (element instanceof SVGSVGElement) return !!element.querySelector('path,rect,text,circle')
        return !!element.textContent?.trim()
      })
    }),
    { timeout: 60_000, message: 'Expected a native chart, table or indicator to render' }
  ).toBeTruthy()
  return chart
}

fixture('已生成的原生草稿可绘制、进入标题编辑并重新打开', async ({ page, baseURL }) => {
  const { url, titles } = readFixture(baseURL)
  let blocked = 0
  let errors = 0
  page.on('pageerror', () => errors++)
  await page.route('**/*', route => {
    const request = route.request()
    const target = new URL(request.url())
    if (target.origin !== url.origin) return route.abort()
    const path = target.pathname
    const writing = !['GET', 'HEAD', 'OPTIONS'].includes(request.method())
    if (
      /\/ai\/conversations(?:\/|$)/.test(path) ||
      (writing && path.includes('/ai/report/')) ||
      (writing && /\/(?:save|saveCanvas|updateCanvas|updateBase|publish|updatePublishStatus|recoverToPublished|saveLinkage|saveView|deleteLogic|move|copy)(?:\/|$)/.test(path))
    ) {
      blocked++
      return route.abort()
    }
    return route.continue()
  })
  await page.goto(url.href)
  for (const title of titles) {
    const chart = await renderedChart(page, title)
    const runtimeId = await chart.getAttribute('data-chart-runtime')
    expect(/^chart-runtime-\d+$/.test(runtimeId)).toBeTruthy()
    const current = page.locator(`.chart-area[data-chart-runtime="${runtimeId}"]`)
    const heading = current.locator('.title-content > p.ellipsis')
    await heading.click()
    await heading.dblclick()
    const input = current.locator('.title-content.is-editing input')
    await expect(input).toBeEditable()
    expect((await input.inputValue()) === title, 'Unexpected editable chart title').toBeTruthy()
    await input.press('Enter')
    await expect(heading).toBeVisible()
  }
  await page.reload()
  for (const title of titles) await renderedChart(page, title)
  expect(blocked, 'Unexpected model or mutation request').toBe(0)
  expect(errors, 'Editor encountered uncaught browser errors').toBe(0)
})
