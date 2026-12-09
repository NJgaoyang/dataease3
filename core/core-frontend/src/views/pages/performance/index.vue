<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import request from '@/config/axios'
import { captureAuthScope } from '@/utils/authSessionScope'
import dayjs from 'dayjs'

type MonitorRow = {
  id: string
  kind: 'REPORT' | 'SQL' | 'CHART_CLIENT' | 'CHART_SERVER' | 'FIRST_PAINT'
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
}
const today = (): [Date, Date] => [dayjs().startOf('day').toDate(), dayjs().endOf('day').toDate()]
const dates = ref<[Date, Date]>(today())
const kind = ref<'REPORT' | 'SQL' | 'CHART_CLIENT' | 'CHART_SERVER' | 'FIRST_PAINT'>('REPORT')
const keyword = ref('')
const success = ref('')
const minMs = ref<number>()
const page = ref(1)
const size = ref(20)
const rows = ref<MonitorRow[]>([])
const total = ref(0)
const loading = ref(false)
const available = ref(true)
const dropped = ref(0)
const pending = ref(0)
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
  FIRST_PAINT: '首屏就绪采样耗时'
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
  provider: '数据提供器（含 SQL）',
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
  } catch {
    if (current !== sequence || !scope()) return
    rows.value = []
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
  showRelated(row, row.kind === 'CHART_CLIENT' ? 'CHART_SERVER' : 'SQL')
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
    <div class="description">
      查看报表画布加载及实际 SQL 执行记录，默认查询当天。数据异步写入，保留 7 天。
    </div>
    <el-tabs v-model="kind" @tab-change="switchKind">
      <el-tab-pane label="报表打开记录" name="REPORT" />
      <el-tab-pane label="首屏就绪" name="FIRST_PAINT" />
      <el-tab-pane label="前端图表" name="CHART_CLIENT" />
      <el-tab-pane label="后端图表" name="CHART_SERVER" />
      <el-tab-pane label="SQL 查询记录" name="SQL" />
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
        placeholder="报表、用户、数据源或 SQL"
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
      <span v-if="pending || dropped">待写入 {{ pending }} · 本次启动丢弃 {{ dropped }}</span>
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
      <span v-else>计算含元数据、权限、SQL 和结果处理子阶段，不重复累加。</span>
    </div>
    <el-table v-loading="loading" :data="rows" row-key="id" height="100%" style="width: 100%">
      <el-table-column label="记录时间" min-width="176">
        <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="报表名称" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">{{ row.reportName || row.reportId || '—' }}</template>
      </el-table-column>
      <el-table-column label="用户" min-width="100" show-overflow-tooltip>
        <template #default="{ row }">{{ row.userName || row.userId }}</template>
      </el-table-column>
      <el-table-column label="组织" min-width="100" show-overflow-tooltip>
        <template #default="{ row }">{{ row.orgName || row.orgId }}</template>
      </el-table-column>
      <el-table-column v-if="kind === 'SQL'" label="数据源" min-width="130" show-overflow-tooltip>
        <template #default="{ row }">{{
          row.sourceName || row.sourceId || '跨源/未标识'
        }}</template>
      </el-table-column>
      <el-table-column :label="label" min-width="136">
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
      <el-table-column label="状态" width="90">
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
      <el-table-column label="操作" width="108" fixed="right">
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
        <div v-if="selected.kind !== 'SQL'" class="detail-info">
          <span>总耗时：{{ formatMs(selected.elapsedMs) }}</span>
          <span v-for="[name, value] in stages(selected)" :key="name"
            >{{ stageLabels[name] }}：{{ value
            }}{{ ['charts', 'failed', 'pending'].includes(name) ? '' : ' ms' }}</span
          >
          <span v-if="selected.queryId">查询编号：{{ selected.queryId }}</span>
          <el-button text type="primary" @click="openRelatedDetail">关联记录</el-button>
        </div>
        <div v-else class="detail-info">
          <span>总耗时：{{ formatMs(selected.elapsedMs) }}</span>
          <span>连接获取：{{ formatMs(selected.poolMs) }}</span>
          <span>执行：{{ formatMs(selected.executeMs) }}</span>
          <span>读取：{{ formatMs(selected.readMs) }}</span>
          <span>返回行数：{{ selected.rows ?? '—' }}</span>
          <span>图表 ID：{{ selected.chartId || '—' }}</span>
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
  .detail-info,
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
