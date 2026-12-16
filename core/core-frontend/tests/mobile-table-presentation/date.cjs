const { test, after } = module.require('node:test')
const assert = module.require('node:assert/strict')
const fs = module.require('node:fs')
const path = module.require('node:path')
const os = module.require('node:os')
const { buildSync } = module.require('esbuild')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mobile-report-date-'))
after(() => fs.rmSync(dir, { recursive: true, force: true }))
const outfile = path.join(dir, 'date.cjs')
buildSync({
  entryPoints: ['src/utils/mobileReportDate.ts'],
  outfile,
  alias: { '@': path.resolve('src') },
  bundle: true,
  platform: 'node'
})
const { mobileReportDate } = module.require(outfile)
const now = new Date(2026, 11, 15, 8)
const date = {
  displayType: '1',
  timeGranularity: 'date',
  visible: true,
  defaultValueCheck: true,
  defaultValue: '2026-11-15',
  selectValue: '2026-12-01'
}
const query = (...propValue) => ({ component: 'VQuery', isShow: true, propValue })
const run = (items, applied = false) => mobileReportDate([query(...items)], applied, now)
test('手机顶栏不依赖表格，首屏读默认值，应用后读已选日期', () => {
  assert.equal(run([date]), '2026-11-15')
  assert.equal(run([date], true), '2026-12-01')
  assert.equal(run([{ ...date, selectValue: undefined }], true), '2026-12-14')
  assert.equal(run([{ ...date, timeGranularity: 'month' }]), '2026-11')
  const range = {
    ...date,
    displayType: '7',
    timeGranularityMultiple: 'daterange',
    defaultValue: ['2026-11-01', '2026-11-15']
  }
  assert.equal(run([range]), '2026-11-01 ~ 2026-11-15')
  assert.equal(run([{ ...range, timeGranularityMultiple: 'monthrange' }]), '2026-11')
  assert.equal(
    run([{ ...range, timeType: 'dynamic', relativeToCurrentRange: 'lastQuarter' }]),
    '2026-07-01 ~ 2026-09-30'
  )
})
test('月份枚举显示标签，不展示映射 ID，跳过城市和不可见条件', () => {
  const month = {
    ...date,
    displayType: '0',
    name: '月份',
    defaultValue: '2026年10月',
    defaultMapValue: ['id-10'],
    selectValue: '2026年12月',
    mapValue: ['id-12']
  }
  assert.equal(
    run([{ ...month, name: '城市' }, { ...date, visible: false }, month, date]),
    '2026年10月'
  )
  assert.equal(run([month], true), '2026年12月')
  assert.equal(run([{ ...month, defaultValueFirstItem: true }]), '2026年12月')
  assert.equal(run([{ ...month, defaultValue: undefined }]), '2026-12-14')
  assert.equal(
    mobileReportDate(
      [
        { ...query(date), category: 'hidden' },
        { ...query(date), isShow: false }
      ],
      false,
      now
    ),
    '2026-12-14'
  )
})
test('无筛选器、禁用默认值及空值回退到本地昨日，不改写过滤条件', () => {
  const components = [
    query(
      { ...date, defaultValueCheck: false },
      { ...date, defaultValue: null },
      { ...date, defaultValue: 'invalid' }
    ),
    { component: 'UserView' }
  ]
  const before = JSON.stringify(components)
  assert.equal(mobileReportDate(components, false, now), '2026-12-14')
  assert.equal(JSON.stringify(components), before)
  assert.equal(mobileReportDate([], false, new Date(2026, 0, 1)), '2025-12-31')
  assert.equal(mobileReportDate([], false, new Date(2024, 2, 1)), '2024-02-29')
})
test('没有主画布日期时读当前 Tab 日期，切换后不沿用上一页日期', () => {
  const tabs = {
    component: 'DeTabs',
    editableTabsValue: 'a',
    propValue: [
      { name: 'a', componentData: [query(date)] },
      { name: 'b', componentData: [query({ ...date, selectValue: '2026-12-05' })] }
    ]
  }
  assert.equal(mobileReportDate([tabs], true, now), '2026-12-01')
  tabs.editableTabsValue = 'b'
  assert.equal(mobileReportDate([tabs], true, now), '2026-12-05')
  assert.equal(mobileReportDate([tabs, query(date)], true, now), '2026-12-01')
})
