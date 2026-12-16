const { test, expect } = module.require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const { readFileSync } = module.require('node:fs')
const path = module.require('node:path')
const { parse, compileScript, compileStyleAsync } = module.require('@vue/compiler-sfc')
const ts = module.require('typescript')
const src = path.resolve(__dirname, '../../src')
const compile = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText

// 用实际的属性面板、开关和 Tab 组件，隔离画布、数据请求及其他无关属性。
test.beforeEach(async ({ page }) => {
  await page.setContent('<div id="app"></div>')
  await page.addStyleTag({ path: require.resolve('element-plus-secondary/dist/index.css') })
  await page.addStyleTag({
    content: `
    body {font:14px sans-serif;color:#1f2329}
    #report {width:620px;height:200px;background:white;padding:8px 12px}
    #settings {width:320px}
    table {border-collapse:collapse;width:100%;font-size:12px;text-align:left}
    th,td {padding:6px 8px;border:1px solid #eee}
    th {background:#fbe4ec}
  `
  })
  await page.addScriptTag({ path: require.resolve('vue/dist/vue.runtime.global.prod.js') })
  await page.addScriptTag({
    path: require.resolve('element-plus-secondary/dist/index.full.min.js')
  })
  const files = [
    'components/collapse-switch-item/src/CollapseSwitchItem.vue',
    'custom-component/common/CommonAttr.vue',
    'custom-component/de-tabs/DeCustomTab.vue',
    'custom-component/de-tabs/Component.vue',
    'custom-component/de-tabs/Attr.vue'
  ]
  const scripts = {
    tabHeading: compile(
      readFileSync(path.join(src, 'custom-component/de-tabs/tabHeading.ts'), 'utf8')
    )
  }
  for (const file of files) {
    const filename = path.join(src, file)
    const name = path.basename(file, '.vue')
    const id = 'data-v-' + name
    const { descriptor } = parse(readFileSync(filename, 'utf8'), { filename })
    scripts[name] = compile(compileScript(descriptor, { id, inlineTemplate: true }).content)
    for (const style of descriptor.styles) {
      const result = await compileStyleAsync({
        filename,
        id,
        source: readFileSync(path.join(src, 'style/variable.less'), 'utf8') + style.content,
        preprocessLang: style.lang,
        scoped: style.scoped
      })
      expect(result.errors).toEqual([])
      await page.addStyleTag({ content: result.code })
    }
  }
  await page.evaluate(scripts => {
    const { ref, h } = Vue
    const noop = () => {}
    const tab = ref({
      component: 'DeTabs',
      id: 'group',
      name: '选项卡',
      collapseName: [],
      style: {
        showTabTitle: true,
        fontSize: 14,
        activeFontSize: 14,
        headFontColor: '#1f2329',
        headFontActiveColor: '#3370ff',
        headHorizontalPosition: 'left'
      },
      titleBackground: { enable: false, active: { innerImage: '' }, inActive: { innerImage: '' } },
      editableTabsValue: 'tab0',
      propValue: ['在租用户统计', '用户日报数据', '新增用户统计', '退租用户统计'].map(
        (title, i) => ({ name: 'tab' + i, title, componentData: [] })
      )
    })
    const mobile = ref(false)
    const store = {
      curComponent: tab,
      mobileInPc: mobile,
      editMode: ref('preview'),
      tabMoveInActiveId: ref(null),
      dvInfo: ref({ type: 'dashboard' }),
      batchOptStatus: ref(false)
    }
    const snapshots = []
    window.fixture = { tab, mobile, snapshots }
    const labels = {
      'visualization.show_tab_heading': '显示标题',
      'chart.table_align_right': '右对齐'
    }
    const deps = {
      default: { render: () => h('span') },
      isDashboard: () => true,
      useI18n: () => ({ t: k => labels[k] || k }),
      storeToRefs: s => s,
      dvMainStoreWithOut: () => store,
      snapshotStoreWithOut: () => ({ recordSnapshotCache: key => snapshots.push(key) }),
      useEmitt: noop,
      COLOR_PANEL: ['#3370ff'],
      debounce: fn => fn,
      groupSizeStyleAdaptor: noop
    }
    const rows = [
      ['城市', '在租用户数', '48V租用户数', '60V租用户数', '72V租用户数'],
      ['温州市', '1,270', '0', '0', '1,270'],
      ['杭州市', '2,124', '180', '641', '1,303'],
      ['宁波市', '862', '121', '328', '413']
    ]
    const modules = {
      vue: Vue,
      'element-plus-secondary': ElementPlusSecondary,
      'element-resize-detector': { default: () => ({ listenTo: noop }) },
      router: { default: { currentRoute: ref({ query: {} }) } },
      g2plot_tooltip_carousel: { default: { resume: noop, paused: noop } },
      DePreview: {
        default: {
          render: () =>
            h(
              'table',
              rows.map((row, i) =>
                h(
                  'tr',
                  row.map(value => h(i ? 'td' : 'th', value))
                )
              )
            )
        }
      }
    }
    for (const [name, code] of Object.entries(scripts)) {
      const exports = {}
      new Function('exports', 'require', code)(
        exports,
        key =>
          modules[
            key
              .split('/')
              .pop()
              .replace(/\.vue$/, '')
          ] || deps
      )
      if (exports.default) exports.default.__scopeId = 'data-v-' + name
      modules[name] = exports
    }
    const app = Vue.createApp({
      render: () => [
        h(
          'div',
          { id: 'report', style: { width: mobile.value ? '350px' : '620px' } },
          h(modules.Component.default, {
            key: String(mobile.value),
            element: tab.value,
            canvasStyleData: { dashboard: { gap: 'no' } },
            canvasViewInfo: {},
            dvInfo: store.dvInfo.value,
            showPosition: 'preview'
          })
        ),
        h('div', { id: 'settings' }, h(modules.Attr.default, { themes: 'light' }))
      ]
    })
    app.config.globalProperties.$t = k => k
    app.use(ElementPlusSecondary, { namespace: 'ed' }).mount('#app')
  }, scripts)
})

test('外层标题默认关闭，启用后紧贴页签，切换和重新开关均保留标题', async ({ page }) => {
  const heading = page.locator('.tab-container-heading')
  const toggle = page
    .locator('.collapse-header')
    .filter({ hasText: '显示标题' })
    .locator('.ed-switch')
  const tabs = page.locator('.de-tabs')
  await expect(heading).toHaveCount(0)
  await expect(tabs).toHaveCSS('height', '200px')
  await toggle.click()
  await expect(heading).toHaveText('选项卡')
  await page.getByPlaceholder('选项卡').fill('用户')
  await expect(heading).toHaveText('用户')
  await expect(heading).toHaveCSS('font-weight', '700')
  await expect(heading).toHaveCSS('text-align', 'left')
  await expect(tabs).toHaveCSS('height', '172px')
  const pos = await heading.boundingBox()
  expect((await tabs.boundingBox()).y).toBe(pos.y + pos.height)
  if (process.env.TAB_HEADING_PREVIEW)
    await page
      .locator('#report')
      .screenshot({ path: process.env.TAB_HEADING_PREVIEW, animations: 'disabled' })
  await page.getByText('用户日报数据', { exact: true }).click()
  await expect(page.locator('#tab-tab1')).toHaveClass(/is-active/)
  await expect(heading).toHaveText('用户')
  await toggle.click()
  await expect(heading).toHaveCount(0)
  await expect(tabs).toHaveCSS('height', '200px')
  await toggle.click()
  await expect(heading).toHaveText('用户')
  expect(await page.evaluate(() => fixture.snapshots)).toContain('tabHeading')
})

test('字号、粗细和对齐随配置保留，手机窄屏长标题不挤占第二行', async ({ page }) => {
  await page
    .locator('.collapse-header')
    .filter({ hasText: '显示标题' })
    .locator('.ed-switch')
    .click()
  const text = '用户日报'.repeat(15)
  await page.getByPlaceholder('选项卡').fill(text)
  const tools = page.locator('.tab-heading-tools')
  const size = tools.locator('.ed-input-number input')
  await size.fill('20')
  await size.blur()
  await tools.locator('.ed-checkbox').click()
  await tools.locator('.ed-color-picker__trigger').click()
  await page.locator('.ed-color-predefine__color-selector').first().click()
  await page.locator('.tab-container-heading').click()
  await tools.locator('.ed-select').click()
  await page.getByText('右对齐', { exact: true }).last().click()
  await page.evaluate(() => {
    const saved = JSON.parse(JSON.stringify(fixture.tab.value))
    saved.style = { ...saved.style, showTabTitle: false }
    fixture.tab.value = saved
    fixture.mobile.value = true
  })
  await expect(page.locator('.tab-heading-settings')).toHaveCount(0)
  const heading = page.locator('.tab-container-heading')
  await expect(heading).toHaveText(text)
  await expect(heading).toHaveCSS('font-size', '20px')
  await expect(heading).toHaveCSS('font-weight', '400')
  await expect(heading).toHaveCSS('color', 'rgb(51, 112, 255)')
  await expect(heading).toHaveCSS('text-align', 'right')
  await expect(heading).toHaveCSS('height', '34px')
  await expect(heading).toHaveCSS('text-overflow', 'ellipsis')
  await expect(page.locator('.ed-tabs__header')).toBeHidden()
  await expect(page.locator('.ed-tabs__content')).toHaveCSS('height', '166px')
})

test('缩放 Tab 外框时整张表和分页跟随内容区，切回页签后底部不空置', async ({ page }) => {
  await page.addScriptTag({
    path: path.resolve(__dirname, '../../node_modules/@antv/s2/dist/s2.min.js')
  })
  await page.evaluate(async code => {
    const grid = {}
    const store = { pcMatrixCount: { x: 72, y: 36 } }
    new Function('exports', 'require', code)(grid, () => ({
      dvMainStoreWithOut: () => store,
      isTabCanvas: () => true
    }))
    const tab = fixture.tab.value
    tab.tabHeading = { enabled: true, text: '用户' }
    await Vue.nextTick()
    const report = document.querySelector('#report')
    report.style.height = '614px'
    const slot = report.querySelector('.tab-content-custom')
    const table = {
      id: 'users',
      component: 'UserView',
      innerType: 'table-normal',
      sizeX: 72,
      sizeY: 24,
      x: 1,
      y: 1
    }
    const style = grid.getShapeItemStyle(table, {
      dvModel: 'dashboard',
      cellWidth: slot.clientWidth / 72,
      cellHeight: slot.clientHeight / 36,
      curGap: 0,
      fillHeight: grid.shouldFillTabTable('group--tab0', [table], {})
    })
    const wrapper = document.createElement('div')
    wrapper.style.cssText = 'position:absolute;display:flex;flex-direction:column'
    Object.assign(wrapper.style, style)
    wrapper.innerHTML =
      '<div id="sheet" style="flex:1;min-height:0;position:relative"></div><div id="pager" style="height:26px;line-height:26px;flex:none">共22条　‹　1　2　3　›</div>'
    slot.replaceChildren(wrapper)
    const host = wrapper.firstElementChild
    const columns = ['城市', '在租用户数', '48V租用户数', '60V租用户数']
    const data = Array.from({ length: 10 }, (_, i) => ({
      城市: '城市' + (i + 1),
      在租用户数: 1234 + i,
      '48V租用户数': 120 + i,
      '60V租用户数': 320
    }))
    const sheet = new S2.TableSheet(
      host,
      { fields: { columns }, data },
      { width: host.clientWidth, height: host.clientHeight }
    )
    await sheet.render()
    window.resizeTab = async height => {
      report.style.height = height + 'px'
      sheet.changeSheetSize(host.clientWidth, host.clientHeight)
      await sheet.render(false)
      const bottom = el => el.getBoundingClientRect().bottom
      return {
        height: host.clientHeight,
        contentHeight: slot.clientHeight,
        space: bottom(slot) - bottom(wrapper.lastElementChild),
        gap: bottom(report) - bottom(wrapper.lastElementChild)
      }
    }
  }, compile(readFileSync(path.join(src, 'utils/style.ts'), 'utf8')))
  let initial
  for (const height of [614, 462, 535]) {
    const result = await page.evaluate(h => window.resizeTab(h), height)
    initial ??= result.height
    expect(result.space).toBeCloseTo(0)
    expect(result.gap).toBeCloseTo(8)
    expect(result.height).toBe(result.contentHeight - 26)
    expect(result.height - initial).toBe(height - 614)
  }
  await page.getByText('用户日报数据', { exact: true }).click()
  await page.getByText('在租用户统计', { exact: true }).click()
  await expect(page.locator('#pager')).toBeVisible()
  expect((await page.evaluate(() => window.resizeTab(614))).space).toBeCloseTo(0)
})
