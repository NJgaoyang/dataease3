const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { parse } = require('@vue/compiler-sfc')
const { runInNewContext } = require('node:vm')
const ts = require('typescript')
const vue = require('vue')
const { renderToString } = require('vue/server-renderer')
const text = readFileSync('src/views/mobile/home/index.vue', 'utf8')
const { descriptor } = parse(text)
const render = vue.compile(descriptor.template.content)
const ReportCard = {
  props: ['report', 'disabled'],
  emits: ['open'],
  render: vue.compile(
    parse(readFileSync('src/views/mobile/components/ReportCard.vue', 'utf8')).descriptor.template
      .content
  )
}
const src =
  descriptor.scriptSetup.content +
  '\nthis.api={load,open,invalidate,reports,brand,loading,opening,error,scrollArea}'
const script = ts.transpileModule(src, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
}).outputText

function home({ mini = false, query = {}, aborted = false, fullStorage = false } = {}) {
  const uid = '1'
  const org = '10'
  const state = new Map([
    ['user.oid', org],
    ['user.uid', uid],
    ['user.token', 'session']
  ])
  const pending = []
  const opened = []
  const dependencies = {
    vue: { ...vue, onMounted() {}, onBeforeUnmount() {} },
    'vue-router_2': {
      useRoute: () => ({ query }),
      useRouter: () => ({
        push: target => {
          assert.equal(target.path, '/panel/mobile')
          if (aborted) return new Error('Navigation aborted')
          opened.push(target.query.dvId)
        }
      })
    },
    '@/store/modules/appearance': { useAppearanceStoreWithOut: () => ({}) },
    '@/store/modules/user': { useUserStoreWithOut: () => ({ getUid: uid }) },
    '@/hooks/web/useCache': { useCache: () => ({ wsCache: state }) },
    '@/utils/authSessionScope': {
      captureAuthScope: () => () => state.get('user.uid') === uid && state.get('user.oid') === org
    },
    '@/utils/miniProgramNavigation': {
      showMiniProgramExpired: () => mini,
      openMiniProgramDashboard: async id => {
        if (mini) opened.push('native:' + id)
        return mini
      }
    },
    '@/utils/mobileReportLoader': {
      scheduleMobileReportWarmup: () => () => {},
      markReportClick: () => () => {}
    },
    '@/api/mobile/report': {
      mobileCatalog: rev => new Promise(resolve => pending.push({ rev, resolve }))
    }
  }
  const context = {
    exports: {},
    require: name => dependencies[name] || {},
    sessionStorage: {
      getItem: () => null,
      setItem() {
        if (fullStorage) throw new Error('QuotaExceededError')
      }
    },
    localStorage: {
      getItem: () => assert.fail('首页不应读取历史偏好'),
      setItem: () => assert.fail('首页不应写入历史偏好')
    }
  }
  runInNewContext(script, context)
  const html = () =>
    renderToString(
      vue.h({
        components: { ReportCard },
        setup: () => context.api,
        render
      })
    )
  return { ...context.api, opened, pending, state, html }
}
const items = [
  { id: '123', name: '日报', category: '运营', updatedAt: 1700000000000 },
  { id: '234', name: '订单', category: '财务' }
]
async function start(app) {
  const loading = app.load()
  app.pending.shift().resolve({ data: { revision: '1', items } })
  await loading
}

test('移动浏览器和小程序使用同一份授权列表，仅配置原生预览时交给宿主打开', async () => {
  let first
  for (const options of [{}, { mini: true }, { query: { miniProgram: '1' } }]) {
    const app = home(options)
    await start(app)
    const html = await app.html()
    assert.match(html, /class="report-icon".*日报.*订单/s)
    assert.doesNotMatch(
      html,
      /catalog-tools|<input|<select|<nav|favorite|[★☆]|<small|修改|运营|财务/
    )
    first ??= html
    assert.equal(html, first)
    await app.open(app.reports.value[0])
    assert.deepEqual(app.opened, [options.mini ? 'native:123' : '123'])
  }
})

test('WebView 存储已满仍可点击，大整数 ID 完整传递，连续点击只跳转一次', async () => {
  const app = home({ fullStorage: true })
  const report = { id: '7534457799065997312', name: '日报' }
  const loading = app.load()
  app.pending.shift().resolve({ data: { revision: '1', items: [report] } })
  await loading
  await Promise.all([app.open(report), app.open(report)])
  assert.deepEqual(app.opened, [report.id])
  assert.equal(app.error.value, '')
  assert.equal(app.opening.value, false)
})

test('路由取消或账号切换后显示提示，不会沿用旧授权打开报表', async () => {
  const app = home({ aborted: true })
  await start(app)
  await app.open(items[0])
  assert.match(await app.html(), /无法打开仪表板，请重试/)
  app.state.set('user.uid', '2')
  await app.open(items[0])
  assert.match(await app.html(), /权限或会话需要重新验证/)
  assert.equal(app.reports.value.length, 0)
  assert.deepEqual(app.opened, [])
})

test('版本未变时保留列表，后台检查期间仍能打开报表，撤回后拒绝原卡片', async () => {
  const app = home()
  await start(app)
  const old = app.reports.value[0]
  const refresh = app.load(true)
  assert.equal(app.pending[0].rev, '1')
  await app.open(old)
  assert.deepEqual(app.opened, ['123'])
  app.pending.shift().resolve({ data: { revision: '1', items: null } })
  await refresh
  assert.match(await app.html(), /日报.*订单/s)
  const retry = app.load(true)
  app.pending.shift().resolve({ data: { revision: '2', items: [items[1]] } })
  await retry
  assert.doesNotMatch(await app.html(), /日报/)
  await app.open(old)
  await app.open(items[1])
  assert.deepEqual(app.opened, ['123', '234'])
})

test('失效时清理列表，之前发出的查询不能恢复旧报表', async () => {
  const app = home()
  await start(app)
  const refresh = app.load(true)
  app.invalidate()
  app.pending.shift().resolve({ data: { revision: '2', items } })
  await refresh
  assert.equal(app.reports.value.length, 0)
  assert.match(await app.html(), /权限或会话需要重新验证/)
})

test('小程序收回全部授权后显示空状态，无法再从旧卡片打开报表', async () => {
  const app = home({ mini: true })
  await start(app)
  const old = app.reports.value[0]
  const refresh = app.load(true)
  app.pending.shift().resolve({ data: { revision: '2', items: [] } })
  await refresh
  assert.match(await app.html(), /暂无可查看的仪表板/)
  await app.open(old)
  assert.deepEqual(app.opened, [])
})

test('账号或组织切换后丢弃旧列表响应', async () => {
  for (const key of ['user.uid', 'user.oid']) {
    const app = home()
    await start(app)
    const pending = app.load()
    app.state.set(key, '2')
    app.pending.shift().resolve({ data: { revision: '2', items } })
    await pending
    assert.equal(app.reports.value.length, 0)
    await app.open(items[0])
    assert.deepEqual(app.opened, [])
  }
})
