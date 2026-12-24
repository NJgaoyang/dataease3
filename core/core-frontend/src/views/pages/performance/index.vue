<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import request from '@/config/axios'
import { captureAuthScope } from '@/utils/authSessionScope'
import dayjs from 'dayjs'
import { useI18n } from '@/hooks/web/useI18n'

declare const __DE_PLUGIN_CACHE_VERSION__: string
const { t } = useI18n()
const frontendBuild =
  typeof __DE_PLUGIN_CACHE_VERSION__ === 'string' ? __DE_PLUGIN_CACHE_VERSION__ : '—'
type RuntimeInfo = {
  backend: string
  commit?: string
  worktree?: string
  artifact?: string
  built?: string
  migration?: string
  uptime: number
}
const runtime = ref<RuntimeInfo>()
const unavailable = ref(false)
const showRuntime = async (event: Event) => {
  if (!(event.target as HTMLDetailsElement).open) return
  const current = captureAuthScope()
  unavailable.value = false
  runtime.value = undefined
  try {
    const result = await request.get<{ data: RuntimeInfo }>({
      url: '/community/performance/runtime',
      handleErrorLocally: true
    })
    if (current()) runtime.value = result.data
  } catch {
    if (current()) unavailable.value = true
  }
}

type MonitorRow = {
  id: string
  kind:
    | 'REPORT'
    | 'SQL'
    | 'CHART_CLIENT'
    | 'CHART_SERVER'
    | 'FIRST_PAINT'
    | 'CANVAS'
    | 'BATCH'
    | 'POOL'
  createdAt: number
  userId: string
  userName?: string
  orgId: string
  orgName?: string
  reportId?: string
  reportName?: string
  chartId?: string
  sourceId?: string
  sourceName?: string
  trace?: string
  sql?: string
  truncated: boolean
  elapsedMs: number
  poolMs?: number
  executeMs?: number
  readMs?: number
  rows?: number
  success: boolean
  queryId?: string
  timingJson?: string
}
type SearchResult = {
  records: MonitorRow[]
  total: number
  available: boolean
  pending: number
  dropped: number
  metadataPool?: { active: number; idle: number; total: number; waiting: number; maximum: number }
  summary?: { samples: number; meanMs: number | null; maxMs: number | null }
}
const today = (): [Date, Date] => [dayjs().startOf('day').toDate(), dayjs().endOf('day').toDate()]
const dates = ref<[Date, Date]>(today())
const kind = ref<
  'REPORT' | 'SQL' | 'CHART_CLIENT' | 'CHART_SERVER' | 'FIRST_PAINT' | 'CANVAS' | 'BATCH' | 'POOL'
>('REPORT')
const keyword = ref('')
const success = ref('')
const queryPhase = ref('')
const summary = ref<SearchResult['summary']>()
const minMs = ref<number>()
const page = ref(1)
const size = ref(20)
const rows = ref<MonitorRow[]>([])
const total = ref(0)
const loading = ref(false)
const available = ref(true)
const dropped = ref(0)
const pending = ref(0)
const metadataPool = ref<SearchResult['metadataPool']>()
const error = ref('')
const selected = ref<MonitorRow>()
const detailVisible = ref(false)
const linked = ref<MonitorRow>()
let sequence = 0
const labels = {
  REPORT: '画布就绪耗时',
  SQL: '查询总耗时',
  CHART_CLIENT: '前端图表耗时',
  CHART_SERVER: '后端图表耗时',
  FIRST_PAINT: '首屏就绪采样耗时',
  CANVAS: '画布后端耗时',
  BATCH: '交付处理耗时',
  POOL: '等待线程'
}
const label = computed(() => labels[kind.value])
const stageLabels: Record<string, string> = {
  auth: '初始权限校验',
  calculate: '后端计算（含子阶段）',
  encode: '结果编码',
  recheck: '权限复核',
  metadata: '元数据读取',
  policy: '行列权限',
  filter: '过滤条件处理',
  compile: 'SQL 生成',
  provider: '图表查询处理（含 JDBC）',
  finalSql: '最终 SQL 生成',
  fetch: '数据提供器调用（含 JDBC）',
  postProcess: '排序及图表结果转换',
  tableBuild: '汇总表维度及指标构造',
  pageSql: '分页 SQL 生成',
  pageFetch: '分页数据查询（含 JDBC）',
  countSql: 'COUNT SQL 生成',
  countFetch: 'COUNT 查询（含 JDBC）',
  tablePost: '汇总表结果转换',
  tableExtras: '辅助线及自定义汇总',
  countSkipped: '省略 COUNT 次数',
  countMerged: '合并 COUNT 次数',
  countOnly: '独立 COUNT 次数',
  countDeferred: '延后 COUNT 次数',
  versionCacheHit: '跨请求版本缓存命中',
  processAge: '进程启动后时间（上限 10 分钟）',
  querySequence: '本进程查询序号',
  earlyQuery: '启动初期查询标记',
  longTasks: '主线程长任务数',
  longTaskMs: '主线程长任务重叠时间',
  longTaskMax: '最长任务重叠时间',
  streamFrame: '流式交付帧序号',
  sqlCount: '实际 SQL 次数',
  poolActive: '使用中连接',
  poolIdle: '空闲连接',
  poolTotal: '当前连接总数',
  poolWaiting: '等待线程',
  poolMaximum: '最大连接数',
  httpCount: '累计 HTTP 交付次数',
  batchItems: '批次图表数',
  batchDelivered: '本次交付图表数',
  batchRemaining: '剩余图表数',
  poll: '轮询响应标记',
  collect: '结果收集',
  verify: '交付权限复核',
  canvasAuth: '画布权限校验',
  canvasRead: '画布内容读取',
  canvasCharts: '图表配置读取',
  canvasDecorate: '水印及权限信息',
  canvasRecheck: '最终权限复核',
  dialect: 'StarRocks 方言转换累计',
  metaLoad: '批次元数据加载累计',
  metaWait: '批次缓存等待及查找累计',
  unionCompile: '固定数据集 SQL 编译',
  unionReuse: '关联 SQL 复用次数',
  canvasResponse: '画布接口响应',
  canvasDecode: '画布配置解码',
  canvasAdapt: '历史配置适配',
  canvasInstall: '组件状态安装',
  result: '结果计算',
  viewport: '视口等待',
  prepare: '请求准备',
  queue: '请求排队',
  response: '发送至响应解析（含服务端）',
  decode: '业务数据解码',
  server: '后端图表处理',
  responseOther: '剩余响应耗时（网络、调度、序列化等）',
  render: '组件处理及渲染回调',
  paint: '回调至后续绘制帧',
  charts: '登记图表数',
  failed: '失败或未绘制数',
  pending: '超时未完成数'
}
const stages = (row: MonitorRow) => {
  try {
    const parsed = JSON.parse(row.timingJson || '{}')
    return Object.entries(parsed).filter(
      ([key, value]) => key in stageLabels && typeof value === 'number'
    )
  } catch {
    return []
  }
}
const stage = (row: MonitorRow, key: string) =>
  stages(row).find(([name]) => name === key)?.[1] as number | undefined
const detailRows = computed(() => {
  const row = selected.value
  if (!row) return []
  const values = Object.fromEntries(stages(row))
  const mobileStages: Record<string, string> =
    row.kind === 'REPORT' && 'prepare' in values
      ? { queue: '点击至报表页加载', prepare: '报表组件加载', auth: '移动报表权限校验' }
      : {}
  const order =
    row.kind === 'CHART_CLIENT'
      ? [
          'viewport',
          'prepare',
          'queue',
          'response',
          'server',
          'responseOther',
          'decode',
          'render',
          'paint'
        ]
      : row.kind === 'CHART_SERVER'
      ? [
          'auth',
          'calculate',
          'metadata',
          'policy',
          'filter',
          'compile',
          'provider',
          ...[
            'finalSql',
            'fetch',
            'postProcess',
            'tableBuild',
            'pageSql',
            'pageFetch',
            'countSql',
            'countFetch',
            'tablePost',
            'tableExtras',
            'countSkipped'
          ].filter(key => key in values),
          'result',
          'encode',
          'recheck'
        ]
      : Object.keys(values)
  const nested =
    row.kind === 'CHART_CLIENT'
      ? ['server', 'responseOther']
      : [
          'metadata',
          'policy',
          'filter',
          'compile',
          'provider',
          'finalSql',
          'fetch',
          'postProcess',
          'tableBuild',
          'pageSql',
          'pageFetch',
          'countSql',
          'countFetch',
          'tablePost',
          'tableExtras',
          'countSkipped',
          'result'
        ]
  const notes: Record<string, string> = {
    earlyQuery: '本进程前 20 次图表请求为启动初期采样，不等于数据库冷缓存',
    longTaskMs: '浏览器主线程 50ms 以上任务与本图表时间重叠；不同图表可能重复覆盖',
    longTaskMax: '不是单张图表独占 CPU 时间',
    processAge: '超过 10 分钟记录上限，不代表准确进程运行时长',
    streamFrame: '同一 HTTP 连接中的结果帧，不是新的 HTTP 请求',
    response: '包含后端处理及剩余响应耗时',
    server: '包含在发送至响应解析中',
    responseOther: '包含批次调度、网络、序列化和响应解析；不等于纯网络耗时',
    calculate: '包含下方计算子阶段',
    paint: '完成回调之后，不计入总耗时',
    provider: '包含最终 SQL 构造、数据提供器调用及图表查询处理，并非纯 JDBC',
    finalSql: '图表查询处理子阶段（支持的图表）',
    fetch: '图表查询处理子阶段，包含 JDBC',
    postProcess: '图表查询处理子阶段',
    compile: 'SQL 前置构造阶段，不包含全部最终 SQL 生成',
    dialect: '跨 SQL 阶段累计，已包含在 SQL 生成耗时内，不重复累加',
    metaLoad: '跨阶段累计，包括加载及快照复制，不重复累加',
    metaWait: '缓存等待与查找的近似值，不等于纯锁等待',
    unionCompile: '包含在 SQL 前置生成中',
    unionReuse: '仅当前批次无变量的固定数据集 SQL',
    countSkipped: '第一页无额外探测行或达到自定义上限，已知准确总数',
    pageFetch: '图表查询处理子阶段，包含 JDBC',
    countFetch: '图表查询处理子阶段，包含 JDBC'
  }
  if (row.kind === 'SQL') {
    return [
      { key: 'pool', name: '连接获取', value: row.poolMs, nested: false, unit: 'ms', note: '' },
      {
        key: 'execute',
        name: 'SQL 执行',
        value: row.executeMs,
        nested: false,
        unit: 'ms',
        note: ''
      },
      { key: 'read', name: '结果读取', value: row.readMs, nested: false, unit: 'ms', note: '' },
      { key: 'rows', name: '返回行数', value: row.rows, nested: false, unit: '行', note: '' }
    ]
  }
  return [...new Set([...order, ...Object.keys(values)])].map(key => ({
    key,
    name: mobileStages[key] ?? stageLabels[key],
    value: values[key] as number | undefined,
    nested: nested.includes(key),
    unit: [
      'countSkipped',
      'countMerged',
      'countOnly',
      'countDeferred',
      'sqlCount',
      'unionReuse',
      'httpCount',
      'versionCacheHit',
      'querySequence',
      'earlyQuery',
      'longTasks',
      'streamFrame'
    ].includes(key)
      ? '次'
      : [
          'charts',
          'failed',
          'pending',
          'poolActive',
          'poolIdle',
          'poolTotal',
          'poolWaiting',
          'poolMaximum',
          'batchItems',
          'batchDelivered',
          'batchRemaining',
          'poll'
        ].includes(key)
      ? '个'
      : 'ms',
    note:
      mobileStages[key] && key !== 'queue'
        ? '组件加载与权限校验并行执行，耗时不可相加'
        : notes[key] || (nested.includes(key) ? '后端计算子阶段' : '')
  }))
})
const formatTime = (value: number) => dayjs(value).format('YYYY-MM-DD HH:mm:ss')
const formatMs = (value?: number) => (value == null ? '—' : value + ' ms')
const search = async (reset = false) => {
  if (reset) page.value = 1
  const current = ++sequence
  const scope = captureAuthScope()
  loading.value = true
  error.value = ''
  try {
    const response = await request.post({
      url: '/community/performance/search',
      data: {
        kind: kind.value,
        from: dates.value?.[0] ? dayjs(dates.value[0]).startOf('day').valueOf() : undefined,
        to: dates.value?.[1] ? dayjs(dates.value[1]).endOf('day').valueOf() + 1 : undefined,
        keyword: keyword.value.trim(),
        success: success.value === '' ? undefined : success.value === 'true',
        minMs: minMs.value,
        queryPhase: kind.value === 'CHART_SERVER' ? queryPhase.value || undefined : undefined,
        trace: linked.value?.trace,
        reportId: linked.value?.reportId,
        userId: linked.value?.userId,
        orgId: linked.value?.orgId,
        queryId: linked.value?.queryId,
        page: page.value,
        size: size.value
      },
      timeout: 10000,
      handleErrorLocally: true
    })
    if (current !== sequence || !scope()) return
    const data = response.data as SearchResult
    rows.value = data.records
    total.value = data.total
    available.value = data.available
    dropped.value = data.dropped
    pending.value = data.pending
    metadataPool.value = data.metadataPool
    summary.value = data.summary
  } catch {
    if (current !== sequence || !scope()) return
    rows.value = []
    summary.value = undefined
    total.value = 0
    error.value = '查询失败，请确认当前账号为系统管理员后重试。'
  } finally {
    if (current === sequence) loading.value = false
  }
}
const reset = () => {
  dates.value = today()
  keyword.value = ''
  success.value = ''
  queryPhase.value = ''
  minMs.value = undefined
  linked.value = undefined
  void search(true)
}
const switchKind = () => {
  if (kind.value === 'REPORT') linked.value = undefined
  void search(true)
}
const showSql = (row: MonitorRow) => {
  selected.value = row
  detailVisible.value = true
}
const showRelated = (row: MonitorRow, target: typeof kind.value = 'CHART_CLIENT') => {
  linked.value = row
  kind.value = target
  keyword.value = ''
  success.value = ''
  queryPhase.value = ''
  minMs.value = undefined
  // Include events just before midnight as well as queries after canvas readiness.
  dates.value = [
    dayjs(row.createdAt).subtract(1, 'day').startOf('day').toDate(),
    dayjs(row.createdAt).add(1, 'day').endOf('day').toDate()
  ]
  void search(true)
}
const openRelatedDetail = () => {
  const row = selected.value
  if (!row) return
  detailVisible.value = false
  showRelated(
    row,
    row.kind === 'REPORT' || row.kind === 'FIRST_PAINT'
      ? 'CHART_CLIENT'
      : row.kind === 'CHART_CLIENT'
      ? 'CHART_SERVER'
      : 'SQL'
  )
}
const clearRelated = () => {
  linked.value = undefined
  void search(true)
}
onMounted(() => void search())
onBeforeUnmount(() => {
  sequence++
  rows.value = []
  selected.value = undefined
})
</script>

<template>
  <div class="performance-page">
    <div class="page-title">性能监控</div>
    <details class="release-info" @toggle="showRuntime">
      <summary>{{ t('about.runtime') }}</summary>
      <div v-if="runtime">
        <span>{{ t('about.frontend') }} {{ frontendBuild }}</span>
        <span
          >{{ t('about.backend') }} {{ runtime.backend }} ·
          {{ runtime.artifact?.slice(0, 12) || '—' }}</span
        >
        <span>Git {{ runtime.commit?.slice(0, 12) || '—' }} {{ runtime.worktree }}</span>
        <span
          >{{ t('about.built') }}
          {{ runtime.built ? dayjs(runtime.built).format('YYYY-MM-DD HH:mm:ss') : '—' }}</span
        >
        <span>{{ t('about.schema') }} {{ runtime.migration || '—' }}</span>
        <span
          >{{ t('about.uptime') }} {{ Math.floor(runtime.uptime / 3600000) }}h
          {{ Math.floor(runtime.uptime / 60000) % 60 }}min</span
        >
      </div>
      <span v-else>{{ unavailable ? t('about.unavailable') : '…' }}</span>
    </details>
    <div class="description">
      查看报表画布加载及实际 SQL 执行记录，默认查询当天。数据异步写入，保留 7 天。
    </div>
    <el-tabs v-model="kind" @tab-change="switchKind">
      <el-tab-pane label="报表打开记录" name="REPORT" />
      <el-tab-pane label="首屏就绪" name="FIRST_PAINT" />
      <el-tab-pane label="前端图表" name="CHART_CLIENT" />
      <el-tab-pane label="后端图表" name="CHART_SERVER" />
      <el-tab-pane label="SQL 查询记录" name="SQL" />
      <el-tab-pane label="画布后端" name="CANVAS" />
      <el-tab-pane label="批次交付" name="BATCH" />
      <el-tab-pane label="连接池历史" name="POOL" />
    </el-tabs>
    <div class="filters">
      <el-date-picker
        v-model="dates"
        type="daterange"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        :clearable="false"
        :editable="false"
      />
      <el-input
        v-model="keyword"
        :placeholder="t('chart.query_lookup')"
        maxlength="128"
        clearable
        style="width: 240px"
        @keyup.enter="search(true)"
      />
      <el-select v-model="success" placeholder="执行状态" style="width: 120px">
        <el-option label="全部状态" value="" />
        <el-option label="成功" value="true" />
        <el-option label="失败" value="false" />
      </el-select>
      <el-select v-if="kind === 'CHART_SERVER'" v-model="queryPhase" style="width: 130px">
        <el-option label="全部查询阶段" value="" />
        <el-option label="启动初期" value="early" />
        <el-option label="常规查询" value="normal" />
      </el-select>
      <el-input-number
        v-model="minMs"
        :min="0"
        :max="600000"
        :controls="false"
        placeholder="最小耗时(ms)"
      />
      <el-button type="primary" @click="search(true)">搜索</el-button>
      <el-button @click="reset">重置</el-button>
      <el-button @click="search()">刷新</el-button>
    </div>
    <div v-if="linked" class="linked">
      <el-tag closable @close="clearRelated"
        >关联报表：{{ linked.reportName || linked.reportId }} ·
        {{ formatTime(linked.createdAt) }}</el-tag
      >
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert
      v-else-if="!available"
      title="监控存储暂不可用，请检查服务日志。"
      type="warning"
      :closable="false"
      show-icon
    />
    <div class="table-info">
      <span>共 {{ total }} 条记录</span>
      <span v-if="kind === 'CHART_SERVER' && summary?.samples">
        筛选范围平均 {{ summary.meanMs?.toFixed(1) }} ms · 最大 {{ summary.maxMs }} ms
      </span>
      <span v-if="pending || dropped">待写入 {{ pending }} · 本次启动丢弃 {{ dropped }}</span>
      <span v-if="metadataPool" :class="{ slow: metadataPool.waiting > 0 }">
        元数据库连接池（实时）：使用 {{ metadataPool.active }}/{{ metadataPool.maximum }} · 空闲
        {{ metadataPool.idle }} · 等待 {{ metadataPool.waiting }}
      </span>
      <span v-if="kind === 'REPORT'">耗时为画布初始化至就绪，不包含所有异步图表渲染。</span>
      <span v-else-if="kind === 'SQL'"
        >仅记录实际查询；参数化 SQL 保留占位符，不保存绑定参数。</span
      >
      <span v-else-if="kind === 'FIRST_PAINT'"
        >首屏初始可见且已登记图表；350ms 登记窗口，30s 未完成标记失败，不含懒加载。</span
      >
      <span v-else-if="kind === 'CHART_CLIENT'"
        >响应耗时包含后端和传输，渲染耗时至组件完成回调；绘制帧单独记录。</span
      >
      <span v-else-if="kind === 'POOL'"
        >每约 15 秒采样，可能漏掉短时等待；不代表单次 SQL 等待耗时。</span
      >
      <span v-else-if="kind === 'BATCH'">每条记录为一次成功的渐进式批次交付，不含取消请求。</span>
      <span v-else>计算含元数据、权限、SQL 和结果处理子阶段，不重复累加。</span>
    </div>
    <el-table v-loading="loading" :data="rows" row-key="id" height="100%" style="width: 100%">
      <el-table-column label="记录时间" min-width="176">
        <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column
        v-if="kind !== 'POOL'"
        label="报表名称"
        min-width="160"
        show-overflow-tooltip
      >
        <template #default="{ row }">{{ row.reportName || row.reportId || '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind !== 'POOL'" label="用户" min-width="100" show-overflow-tooltip>
        <template #default="{ row }">{{ row.userName || row.userId }}</template>
      </el-table-column>
      <el-table-column v-if="kind !== 'POOL'" label="组织" min-width="100" show-overflow-tooltip>
        <template #default="{ row }">{{ row.orgName || row.orgId }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'SQL'" label="数据源" min-width="130" show-overflow-tooltip>
        <template #default="{ row }">{{
          row.sourceName || row.sourceId || '跨源/未标识'
        }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'POOL'" label="使用中" min-width="110">
        <template #default="{ row }">{{ stage(row, 'poolActive') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'POOL'" label="空闲" min-width="110">
        <template #default="{ row }">{{ stage(row, 'poolIdle') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'POOL'" label="最大连接数" min-width="110">
        <template #default="{ row }">{{ stage(row, 'poolMaximum') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'POOL'" label="等待线程" min-width="110">
        <template #default="{ row }"
          ><span :class="{ slow: Number(stage(row, 'poolWaiting')) > 0 }">{{
            stage(row, 'poolWaiting') ?? '—'
          }}</span></template
        >
      </el-table-column>
      <el-table-column v-if="kind === 'BATCH'" label="HTTP 次数（累计）" min-width="140">
        <template #default="{ row }">{{ stage(row, 'httpCount') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'BATCH'" label="本次返回/总图表数" min-width="150">
        <template #default="{ row }"
          >{{ stage(row, 'batchDelivered') ?? '—' }} /
          {{ stage(row, 'batchItems') ?? '—' }}</template
        >
      </el-table-column>
      <el-table-column v-if="kind === 'CHART_SERVER'" label="查询阶段" min-width="115">
        <template #default="{ row }">{{
          stage(row, 'earlyQuery') == null
            ? '—'
            : stage(row, 'earlyQuery') === 1
            ? '启动初期'
            : '常规'
        }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'CHART_SERVER'" label="SQL 次数" min-width="90">
        <template #default="{ row }">{{ stage(row, 'sqlCount') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind !== 'POOL'" :label="label" min-width="136">
        <template #default="{ row }"
          ><span :class="{ slow: row.elapsedMs >= 1000 }">{{
            formatMs(row.elapsedMs)
          }}</span></template
        >
      </el-table-column>
      <el-table-column v-if="kind === 'SQL'" label="执行耗时" min-width="110">
        <template #default="{ row }">{{ formatMs(row.executeMs) }}</template>
      </el-table-column>
      <el-table-column
        v-if="kind === 'CHART_CLIENT' || kind === 'CHART_SERVER'"
        label="图表 ID"
        min-width="170"
        prop="chartId"
        show-overflow-tooltip
      />
      <el-table-column v-if="kind === 'CHART_CLIENT'" label="排队" min-width="96">
        <template #default="{ row }">{{ formatMs(stage(row, 'queue')) }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'CHART_CLIENT'" label="渲染" min-width="96">
        <template #default="{ row }">{{ formatMs(stage(row, 'render')) }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'CHART_SERVER'" label="权限校验" min-width="106">
        <template #default="{ row }">{{ formatMs(stage(row, 'auth')) }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'FIRST_PAINT'" label="图表数" min-width="90">
        <template #default="{ row }">{{ stage(row, 'charts') ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="kind !== 'POOL'" label="状态" width="90">
        <template #default="{ row }"
          ><el-tag :type="row.success ? 'success' : 'danger'">{{
            row.success ? '成功' : '失败'
          }}</el-tag></template
        >
      </el-table-column>
      <el-table-column v-if="kind === 'SQL'" label="SQL" min-width="200" show-overflow-tooltip>
        <template #default="{ row }"
          ><span class="sql-preview">{{ row.sql }}</span></template
        >
      </el-table-column>
      <el-table-column label="操作" :width="kind === 'REPORT' ? 190 : 108" fixed="right">
        <template #default="{ row }">
          <el-button v-if="kind === 'SQL'" text type="primary" @click="showSql(row)"
            >查看 SQL</el-button
          >
          <el-button
            v-else-if="kind === 'REPORT' || kind === 'FIRST_PAINT'"
            text
            type="primary"
            :disabled="!row.trace"
            @click="showRelated(row)"
            >图表明细</el-button
          >
          <el-button v-else text type="primary" @click="showSql(row)">耗时明细</el-button>
          <el-button v-if="kind === 'REPORT'" text type="primary" @click="showSql(row)"
            >耗时明细</el-button
          >
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="size"
      :total="total"
      :page-sizes="[20, 50, 100]"
      layout="total, sizes, prev, pager, next, jumper"
      @current-change="search()"
      @size-change="search(true)"
    />
    <el-dialog
      v-model="detailVisible"
      :title="selected?.kind === 'SQL' ? 'SQL 执行明细' : '图表耗时明细'"
      width="min(900px, 90vw)"
      destroy-on-close
    >
      <template v-if="selected">
        <div class="detail-summary">
          <div>
            <div class="detail-caption">
              {{ selected.kind === 'POOL' ? '采样等待线程' : '总耗时' }}
            </div>
            <div class="detail-total">
              {{
                selected.kind === 'POOL'
                  ? stage(selected, 'poolWaiting')
                  : formatMs(selected.elapsedMs)
              }}
            </div>
          </div>
          <el-tag :type="selected.success ? 'success' : 'danger'">{{
            selected.success ? '成功' : '失败'
          }}</el-tag>
        </div>
        <div class="detail-table-wrap">
          <table class="detail-table">
            <thead>
              <tr>
                <th>处理阶段</th>
                <th>耗时 / 数量</th>
                <th>说明</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="item in detailRows"
                :key="item.key"
                :class="{ 'nested-stage': item.nested }"
              >
                <td>
                  <span :class="{ 'nested-label': item.nested }">{{ item.name }}</span>
                </td>
                <td
                  class="duration-value"
                  :class="{ 'slow-stage': item.unit === 'ms' && Number(item.value) >= 300 }"
                >
                  {{ item.value == null ? '—' : item.value + ' ' + item.unit }}
                </td>
                <td class="detail-note">{{ item.note || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="detail-footer">
          <div v-if="selected.chartId" class="detail-id">图表 ID：{{ selected.chartId }}</div>
          <div v-if="selected.queryId" class="detail-id">查询编号：{{ selected.queryId }}</div>
          <el-button
            v-if="!['SQL', 'POOL', 'BATCH', 'CANVAS'].includes(selected.kind) && selected.trace"
            text
            type="primary"
            @click="openRelatedDetail"
            >关联记录</el-button
          >
        </div>
        <el-alert
          v-if="selected.truncated"
          title="SQL 超出记录上限，仅显示前 8192 字符。"
          type="warning"
          :closable="false"
        />
        <pre v-if="selected.kind === 'SQL'" class="sql-detail">{{ selected.sql }}</pre>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="less">
.release-info {
  margin: 8px 0;
  font-size: 13px;
  summary {
    cursor: pointer;
    color: var(--ed-color-primary);
  }
  div {
    display: flex;
    gap: 8px 24px;
    flex-wrap: wrap;
    padding: 10px 0;
  }
}
.performance-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;
  padding: 24px;
  background: #fff;
  color: #1f2329;
  .page-title {
    font-size: 20px;
    font-weight: 600;
  }
  .description,
  .table-info {
    color: #646a73;
    font-size: 13px;
  }
  .filters,
  .table-info {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12px;
  }
  .table-info {
    justify-content: space-between;
  }
  :deep(.ed-table) {
    flex: 1;
    min-height: 0;
  }
  :deep(.ed-pagination) {
    justify-content: flex-end;
  }
  .slow {
    color: #d46b08;
    font-weight: 600;
  }
  .detail-summary {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 0 0 16px;
  }
  .detail-caption,
  .detail-note {
    color: #646a73;
    font-size: 13px;
  }
  .detail-total {
    margin-top: 4px;
    font-size: 24px;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
  .detail-table-wrap {
    max-height: 52vh;
    overflow: auto;
  }
  .detail-table {
    width: 100%;
    border-collapse: collapse;
    text-align: left;
    table-layout: fixed;
    font-size: 14px;
    th,
    td {
      padding: 10px 12px;
      border-bottom: 1px solid #e5e6eb;
      overflow-wrap: anywhere;
    }
    th {
      position: sticky;
      top: 0;
      background: #f5f6f7;
      font-weight: 500;
    }
    th:first-child {
      width: 35%;
    }
    th:nth-child(2) {
      width: 22%;
    }
    .duration-value {
      font-variant-numeric: tabular-nums;
      font-weight: 500;
    }
    .slow-stage {
      color: #d46b08;
      font-weight: 600;
    }
    .nested-stage {
      background: #fafafb;
    }
    .nested-label {
      display: inline-block;
      padding-left: 14px;
      border-left: 2px solid #d9dce3;
    }
  }
  .detail-footer {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
    padding-top: 16px;
    .detail-id {
      overflow-wrap: anywhere;
      user-select: text;
      font-size: 13px;
      color: #646a73;
    }
  }
  .sql-preview,
  .sql-detail {
    font-family: monospace;
  }
  .sql-detail {
    max-height: 55vh;
    overflow: auto;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    padding: 16px;
    background: #f5f6f7;
    user-select: text;
  }
}
</style>
