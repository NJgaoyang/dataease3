<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import request from '@/config/axios'
import LineageCanvas from './LineageCanvas.vue'

type Option = { id: string; name: string }
type Node = { id: string; type: string; label: string; layer: number }
type Edge = { source: string; target: string; relation: string }
type Graph = { nodes: Node[]; edges: Edge[]; warnings: string[] }
const options = ref<Option[]>([])
const cursor = ref<string>()
const keyword = ref('')
const selected = ref('')
const appliedKeyword = ref('')
const viewMode = ref<'graph' | 'list'>('graph')
const showFields = ref(false)
const graph = ref<Graph>()
const loading = ref(false)
const searching = ref(false)
const focus = ref('')
let searchSeq = 0
let graphSeq = 0
let impactSeq = 0
let physicalSeq = 0
type PhysicalColumn = { name: string; label: string; type: string }
type FieldMapping = { physicalColumn: string; fieldId: string; fieldName: string }
type PhysicalResult = { columns: PhysicalColumn[]; mappings: FieldMapping[]; warnings: string[] }
const physicalResult = ref<PhysicalResult>()
const physicalLoading = ref(false)
type ViewResult = {
  database: string
  root: string
  dependencies: { upstream: string; downstream: string }[]
  warnings: string[]
}
const viewResult = ref<ViewResult>()
const viewLoading = ref(false)
let viewSeq = 0
type SqlResult = {
  mappings: { output: string; fieldId: string; fieldName: string; table: string; column: string }[]
  unresolved: string[]
  warnings: string[]
  controls: { kind: string; table: string; column: string }[]
}
const controlLabels: Record<string, string> = {
  WHERE: '筛选',
  JOIN: '关联条件',
  GROUP_BY: '分组',
  HAVING: '聚合筛选',
  ORDER_BY: '排序'
}
const sqlResult = ref<SqlResult>()
const sqlLoading = ref(false)
let sqlSeq = 0
const sqlFocus = computed(() => {
  const node = graph.value?.nodes.find(n => n.id === focus.value)
  return node?.type === 'SQL' ? /^input:([0-9]+)$/.exec(node.id)?.[1] : undefined
})
async function inspectSql() {
  if (!sqlFocus.value || !selected.value) return
  const seq = ++sqlSeq
  sqlLoading.value = true
  sqlResult.value = undefined
  try {
    const res = await request.get({
      url: '/community/lineage/sql-columns',
      params: { datasetId: selected.value, inputId: sqlFocus.value }
    })
    if (seq === sqlSeq) sqlResult.value = res.data
  } finally {
    if (seq === sqlSeq) sqlLoading.value = false
  }
}
type ExcelResult = {
  sheet: string
  dependencies: { target: string; upstreamSheet: string; upstreamRange: string }[]
  unresolved: string[]
  warnings: string[]
}
const excelResult = ref<ExcelResult>()
const excelLoading = ref(false)
let excelSeq = 0
const isExcelSheet = computed(
  () => graph.value?.nodes.find(n => n.id === focus.value)?.type === 'EXCEL_SHEET'
)
async function inspectExcel() {
  const target = physicalFocus.value
  if (!target || !selected.value || !isExcelSheet.value) return
  const seq = ++excelSeq
  excelLoading.value = true
  excelResult.value = undefined
  try {
    const res = await request.get({
      url: '/community/lineage/excel-formulas',
      params: { ...target, datasetId: selected.value }
    })
    if (seq === excelSeq) excelResult.value = res.data
  } finally {
    if (seq === excelSeq) excelLoading.value = false
  }
}
const isDirectTable = computed(
  () => graph.value?.nodes.find(n => n.id === focus.value)?.type === 'TABLE'
)
const impactItems = ref<Option[]>([])
const impactCursor = ref<string>()
const impactWarnings = ref<string[]>([])
const impactLoading = ref(false)
const impactStarted = ref(false)
const direction = ref<'both' | 'up' | 'down'>('both')
const labels: Record<string, string> = {
  DATASOURCE: '数据源',
  TABLE: '物理表',
  EXCEL_SHEET: 'Excel 工作表',
  SQL_TABLE: 'SQL 引用表',
  SQL: '自定义 SQL',
  INPUT: '其他输入',
  DATASET: '数据集',
  FIELD: '数据集字段',
  CALCULATED_FIELD: '计算字段',
  GROUP_FIELD: '分组字段',
  CHART: '图表',
  DASHBOARD: '仪表板',
  SCREEN: '数据大屏',
  DRAFT_CHART: '草稿图表',
  DRAFT_DASHBOARD: '仪表板草稿',
  DRAFT_SCREEN: '大屏草稿'
}
const warnings: Record<string, string> = {
  DRAFT_FIELD_PARTIAL: '部分草稿计算字段无法确认版本，仅显示直接字段引用。',
  DRAFT_LIMIT: '已达到草稿图表展示上限。',
  CHART_FIELD_PARTIAL: '部分图表的自定义字段或旧扩展配置无法可靠解析，字段级影响只展示已确认引用。',
  EXCEL_FORMULA_UNSUPPORTED: '仅支持已保存的本地 XLSX 工作簿。',
  EXCEL_FORMULA_LIMIT: '达到工作簿大小或公式数量限制。',
  EXCEL_FORMULA_UNAVAILABLE: '工作簿或工作表元数据不可用。',
  EXCEL_FORMULA_PARTIAL:
    '部分共享公式、动态引用、未授权工作表或复杂公式无法静态解析（已确认的共享公式仍会展示）。',
  SQL_CONTROL_CONDITIONAL: '动态条件按启用时的潜在字段依赖展示，实际生效取决于参数。',
  SQL_CONTROL_PARTIAL: '部分查询控制条件无法可靠解析；仅展示已确认的字段依赖。',
  SQL_PROJECTION_UNRESOLVED: 'SQL 输出字段无法可靠解析，未推测上游关系。',
  SQL_PROJECTION_PARTIAL: '部分字段无法确认物理来源（歧义、常量、未支持表达式或缺失元数据）。',
  SQL_UNRESOLVED: '部分自定义 SQL 未能解析，保留已确认的输入关系。',
  SQL_TABLE_LIMIT: '部分 SQL 引用表达到展示上限。',
  INPUT_LIMIT: '输入表达到展示上限。',
  CHART_LIMIT: '图表达到展示上限。',
  FIELD_LIMIT: '字段达到展示上限。',
  CANVAS_UNRESOLVED: '部分画布配置无法解析。',
  PHYSICAL_TABLE_MISSING: '数据源中已不存在该表或表不可见。',
  PHYSICAL_FIELD_LIMIT: '物理字段达到展示上限。',
  FIELD_UNRESOLVED: '部分原始数据集字段未匹配到当前物理字段。',
  EXPRESSION_PARTIAL:
    '超出可验证表达式语法的计算字段仅展示明确的字段 ID 引用，不代表完整 SQL 字段血缘。',
  EXPRESSION_UNRESOLVED: '部分派生字段无法确认来源（隐藏字段、缺失引用、循环或不支持的表达式）。',
  VIEW_UNSUPPORTED_SOURCE: '此功能仅支持 StarRocks 数据源。',
  VIEW_DATABASE_UNKNOWN: '无法确认当前数据库。',
  VIEW_METADATA_UNAVAILABLE: '部分视图定义或对象元数据不可用。',
  VIEW_CYCLE: '检测到循环引用，已停止追溯该路径。',
  VIEW_LIMIT: '已达到本次追溯上限。',
  VIEW_EXTERNAL_REFERENCE: '部分引用标识不明确或旧版本无法确认 Catalog，未解析。',
  VIEW_REFERENCE_NOT_VISIBLE: '部分上游对象无法通过当前数据源账号确认可见性。',
  VIEW_DEFINITION_UNRESOLVED: '部分视图 SQL 无法解析。'
}
const fieldTypes = new Set(['FIELD', 'CALCULATED_FIELD', 'GROUP_FIELD'])
const rootNode = computed(() =>
  graph.value?.nodes.find(node => node.id === 'dataset:' + selected.value)
)
const nodeMap = computed(() => new Map(graph.value?.nodes.map(node => [node.id, node]) || []))
const detailNode = computed(() => nodeMap.value.get(focus.value) || rootNode.value)
const displayNodes = computed(() =>
  (graph.value?.nodes || []).filter(node => showFields.value || !fieldTypes.has(node.type))
)
const displayEdges = computed(() => {
  const ids = new Set(displayNodes.value.map(node => node.id))
  return (graph.value?.edges || []).filter(edge => ids.has(edge.source) && ids.has(edge.target))
})
const relationLabels: Record<string, string> = {
  CONTAINS: '包含',
  INPUT: '输入依赖',
  SQL_REFERENCE: 'SQL 引用',
  FIELD_SOURCE: '字段来源',
  FIELD_MEMBER: '所属数据集',
  FIELD_REFERENCE: '字段引用',
  FIELD_REFERENCE_PARTIAL: '部分字段引用',
  USES_DATASET: '使用数据集',
  CONTAINS_CHART: '包含图表',
  FIELD_USED_BY_CHART: '图表使用字段',
  FIELD_USED_BY_CHART_DERIVED: '图表使用派生字段'
}
const links = computed(() =>
  (graph.value?.edges || []).map(edge => ({
    ...edge,
    from: nodeMap.value.get(edge.source)?.label,
    to: nodeMap.value.get(edge.target)?.label,
    relationName: relationLabels[edge.relation] || edge.relation
  }))
)
const fieldFocus = computed(() => fieldTypes.has(detailNode.value?.type || ''))
function reachable(reverse: boolean) {
  const ids = new Set<string>()
  if (!focus.value) return ids
  const adjacent = new Map<string, string[]>()
  for (const e of graph.value?.edges || []) {
    // For a specific field, do not traverse field membership into all charts
    // using the dataset; only verified field-use and field-reference edges count.
    if (
      !reverse &&
      fieldFocus.value &&
      ['FIELD_MEMBER', 'FIELD_REFERENCE_PARTIAL'].includes(e.relation)
    )
      continue
    const from = reverse ? e.target : e.source
    const to = reverse ? e.source : e.target
    const list = adjacent.get(from) || []
    list.push(to)
    adjacent.set(from, list)
  }
  const queue = [focus.value]
  ids.add(focus.value)
  for (let i = 0; i < queue.length; i++) {
    for (const next of adjacent.get(queue[i]) || []) {
      if (!ids.has(next)) {
        ids.add(next)
        queue.push(next)
      }
    }
  }
  return ids
}
const upstream = computed(() => reachable(true))
const downstream = computed(() => reachable(false))
const active = computed(() =>
  direction.value === 'up'
    ? upstream.value
    : direction.value === 'down'
    ? downstream.value
    : new Set([...upstream.value, ...downstream.value])
)
const visibleLinks = computed(() =>
  links.value.filter(
    edge => !focus.value || (active.value.has(edge.source) && active.value.has(edge.target))
  )
)
const upstreamSources = computed(() =>
  (graph.value?.nodes || [])
    .filter(node => node.type === 'DATASOURCE' && upstream.value.has(node.id))
    .map(node => node.label)
)
const physicalFocus = computed(() => {
  const node = graph.value?.nodes.find(n => n.id === focus.value)
  if (!node || !['TABLE', 'SQL_TABLE', 'EXCEL_SHEET'].includes(node.type)) return undefined
  const match = /^table:([0-9]+):(.+)$/.exec(node.id)
  return match ? { datasourceId: match[1], table: match[2] } : undefined
})
function resetImpact() {
  excelSeq++
  excelResult.value = undefined
  excelLoading.value = false
  sqlSeq++
  sqlResult.value = undefined
  sqlLoading.value = false
  impactSeq++
  physicalSeq++
  physicalResult.value = undefined
  physicalLoading.value = false
  viewSeq++
  viewResult.value = undefined
  viewLoading.value = false
  impactItems.value = []
  impactCursor.value = undefined
  impactWarnings.value = []
  impactLoading.value = false
  impactStarted.value = false
}
function selectFocus(id: string) {
  if (!nodeMap.value.has(id)) return
  focus.value = id
  if (fieldTypes.has(nodeMap.value.get(id)?.type || '')) showFields.value = true
  direction.value = 'both'
  resetImpact()
}
function resetFocus() {
  focus.value = rootNode.value?.id || ''
  direction.value = 'both'
  resetImpact()
}
function toggleFields(value: boolean) {
  showFields.value = value
  if (!value && fieldFocus.value) resetFocus()
}
function clearGraph() {
  graphSeq++
  graph.value = undefined
  loading.value = false
  focus.value = ''
  direction.value = 'both'
  resetImpact()
}
async function inspectViews() {
  const target = physicalFocus.value
  if (!target || !isDirectTable.value || !selected.value) return
  const seq = ++viewSeq
  viewLoading.value = true
  viewResult.value = undefined
  try {
    const res = await request.get({
      url: '/community/lineage/view-dependencies',
      params: { ...target, datasetId: selected.value }
    })
    if (seq === viewSeq) viewResult.value = res.data
  } finally {
    if (seq === viewSeq) viewLoading.value = false
  }
}
async function inspectPhysical() {
  const target = physicalFocus.value
  if (!target || !isDirectTable.value || !selected.value) return
  const seq = ++physicalSeq
  physicalLoading.value = true
  physicalResult.value = undefined
  try {
    const res = await request.get({
      url: '/community/lineage/physical-columns',
      params: { ...target, datasetId: selected.value }
    })
    if (seq === physicalSeq) physicalResult.value = res.data
  } finally {
    if (seq === physicalSeq) physicalLoading.value = false
  }
}
async function findImpact(append = false) {
  const target = physicalFocus.value
  if (!target) return
  const seq = ++impactSeq
  impactLoading.value = true
  try {
    const res = await request.get({
      url: '/community/lineage/table-impact',
      params: { ...target, cursor: append ? impactCursor.value : undefined }
    })
    if (seq !== impactSeq) return
    const merged = new Map<string, Option>(
      (append ? impactItems.value : []).map(item => [item.id, item])
    )
    for (const item of (res.data?.items || []) as Option[]) merged.set(item.id, item)
    impactItems.value = [...merged.values()]
    impactCursor.value = res.data?.nextCursor
    impactWarnings.value = [
      ...new Set<string>([...(append ? impactWarnings.value : []), ...(res.data?.warnings || [])])
    ]
    impactStarted.value = true
  } finally {
    if (seq === impactSeq) impactLoading.value = false
  }
}
function openDataset(item: Option) {
  if (!options.value.some(o => o.id === item.id)) options.value = [...options.value, item]
  selected.value = item.id
  load()
}
async function search(append = false) {
  const seq = ++searchSeq
  const term = append ? appliedKeyword.value : keyword.value.trim()
  searching.value = true
  try {
    let nextCursor = append ? cursor.value : undefined
    let items: Option[] = []
    // A page can contain only inaccessible datasets. Skip a bounded number of empty pages.
    for (let page = 0; page < 4; page++) {
      const res = await request.get({
        url: '/community/lineage/datasets',
        params: { keyword: term, cursor: nextCursor }
      })
      if (seq !== searchSeq) return
      items = (res.data?.items || []) as Option[]
      const previousCursor = nextCursor
      nextCursor = res.data?.nextCursor || undefined
      if (items.length || !nextCursor) break
      if (nextCursor === previousCursor) {
        nextCursor = undefined
        break
      }
    }
    const current = options.value.find(item => item.id === selected.value)
    const merged = new Map<string, Option>()
    if (current) merged.set(current.id, current)
    for (const item of append ? options.value : []) merged.set(item.id, item)
    for (const item of items) merged.set(item.id, item)
    options.value = [...merged.values()]
    cursor.value = nextCursor
    appliedKeyword.value = term
  } catch {
    // The request interceptor displays the error; preserve the previous search results.
  } finally {
    if (seq === searchSeq) searching.value = false
  }
}
async function load() {
  clearGraph()
  const seq = graphSeq
  const id = selected.value
  if (!id) return
  loading.value = true
  try {
    const res = await request.get({
      url: '/community/lineage/datasets/' + encodeURIComponent(id)
    })
    if (seq !== graphSeq || selected.value !== id) return
    graph.value = res.data
    resetFocus()
  } catch {
    // Never retain an old graph after a failed authorization or metadata request.
  } finally {
    if (seq === graphSeq) loading.value = false
  }
}
onMounted(() => search())
onBeforeUnmount(() => {
  searchSeq++
  clearGraph()
})
</script>
<template>
  <div class="lineage-page" v-loading="loading">
    <div class="heading">
      <h2>血缘分析</h2>
      <p>基于已保存的 BI 元数据查看数据集上游与下游影响范围</p>
    </div>
    <div class="controls dataset-toolbar">
      <div class="dataset-search">
        <el-input
          v-model="keyword"
          placeholder="搜索数据集名称"
          maxlength="128"
          clearable
          @clear="search()"
          @keyup.enter="search()"
        />
        <el-button :loading="searching" @click="search()">搜索</el-button>
      </div>
      <div class="dataset-picker">
        <span class="filter-label">数据集</span>
        <el-select
          v-model="selected"
          class="dataset-select"
          filterable
          clearable
          placeholder="请选择数据集"
          @change="clearGraph"
        >
          <el-option v-for="item in options" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
      </div>
      <el-button v-if="cursor" :loading="searching" @click="search(true)">加载更多</el-button>
      <el-button type="primary" :disabled="!selected" :loading="loading" @click="load">
        查询
      </el-button>
      <el-button :disabled="!graph || loading" @click="load">刷新血缘</el-button>
      <el-radio-group v-model="viewMode" class="view-switch">
        <el-radio-button label="graph">图谱视图</el-radio-button>
        <el-radio-button label="list">列表视图</el-radio-button>
      </el-radio-group>
    </div>
    <el-empty v-if="!graph" description="选择数据集并查询血缘" />
    <template v-else>
      <div v-for="warning in graph.warnings" :key="warning" class="warning">
        {{ warnings[warning] || warning }}
      </div>
      <div class="lineage-workspace">
        <div class="workspace-main">
          <div class="graph-filters">
            <el-radio-group v-model="direction" size="small">
              <el-radio-button label="both">全部关联</el-radio-button>
              <el-radio-button label="up">上游追溯</el-radio-button>
              <el-radio-button label="down">下游影响</el-radio-button>
            </el-radio-group>
            <el-checkbox
              v-if="viewMode === 'graph'"
              :model-value="showFields"
              @change="toggleFields"
            >
              显示字段
            </el-checkbox>
            <el-button v-if="focus !== rootNode?.id" link type="primary" @click="resetFocus">
              回到当前数据集
            </el-button>
          </div>
          <LineageCanvas
            v-if="viewMode === 'graph'"
            :nodes="displayNodes"
            :edges="displayEdges"
            :labels="labels"
            :focus="focus"
            :active="active"
            @select="selectFocus"
          />
          <section v-else class="lineage-list">
            <div class="list-heading">
              <strong>依赖关系</strong>
              <span>共 {{ visibleLinks.length }} 条关系</span>
            </div>
            <el-table :data="visibleLinks" max-height="560" empty-text="暂无依赖关系">
              <el-table-column label="上游节点" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <el-button link type="primary" @click="selectFocus(row.source)">
                    {{ row.from }}
                  </el-button>
                </template>
              </el-table-column>
              <el-table-column label="下游节点" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <el-button link type="primary" @click="selectFocus(row.target)">
                    {{ row.to }}
                  </el-button>
                </template>
              </el-table-column>
              <el-table-column prop="relationName" label="依赖关系" min-width="120" />
            </el-table>
          </section>
        </div>
        <aside class="detail-panel">
          <section v-if="detailNode" class="detail-card">
            <div class="detail-heading">
              <strong>{{ detailNode.label }}</strong>
              <span>{{ labels[detailNode.type] || detailNode.type }}</span>
            </div>
            <dl class="detail-values">
              <dt>节点名称</dt>
              <dd>{{ detailNode.label }}</dd>
              <dt>节点类型</dt>
              <dd>{{ labels[detailNode.type] || detailNode.type }}</dd>
              <dt>关联数据源</dt>
              <dd>{{ upstreamSources.join('、') || '—' }}</dd>
              <dt>所属数据集</dt>
              <dd>{{ rootNode?.label || '—' }}</dd>
            </dl>
          </section>
          <section class="detail-card">
            <h3>影响范围</h3>
            <button type="button" class="impact-link" @click="direction = 'up'">
              <span>↑ 上游依赖</span>
              <strong>{{ Math.max(0, upstream.size - 1) }} 个节点</strong>
            </button>
            <button type="button" class="impact-link" @click="direction = 'down'">
              <span>↓ 下游引用</span>
              <strong>{{ Math.max(0, downstream.size - 1) }} 个节点</strong>
            </button>
            <p v-if="fieldFocus" class="detail-note">
              字段影响仅统计已确认字段引用，不把使用同一数据集的全部图表视为受影响。
            </p>
            <p v-else class="detail-note">仅统计当前有权查看的已保存元数据关系。</p>
          </section>
          <section v-if="physicalFocus || sqlFocus" class="detail-card">
            <h3>深入分析</h3>
            <div class="detail-actions">
              <el-button v-if="physicalFocus" :loading="impactLoading" @click="findImpact()"
                >跨数据集影响分析</el-button
              >
              <el-button
                v-if="physicalFocus && isExcelSheet"
                :loading="excelLoading"
                @click="inspectExcel"
                >Excel 公式血缘</el-button
              >
              <el-button
                v-if="physicalFocus && isDirectTable"
                :loading="physicalLoading"
                @click="inspectPhysical"
                >读取物理字段血缘</el-button
              >
              <el-button
                v-if="physicalFocus && isDirectTable"
                :loading="viewLoading"
                @click="inspectViews"
                >StarRocks 视图 / 物化视图追溯</el-button
              >
              <el-button v-if="sqlFocus" :loading="sqlLoading" @click="inspectSql"
                >SQL 字段血缘</el-button
              >
            </div>
          </section>
        </aside>
      </div>
      <section v-if="excelResult" class="impact">
        <h3>Excel 公式血缘（{{ excelResult.dependencies.length }} 条）</h3>
        <p>{{ excelResult.sheet }} · 仅显示原工作簿的静态引用，不执行公式，不返回数据值。</p>
        <div v-for="warning in excelResult.warnings" :key="warning" class="warning">
          {{ warnings[warning] || warning }}
        </div>
        <el-table :data="excelResult.dependencies" max-height="360" empty-text="无已确认引用">
          <el-table-column prop="target" label="公式单元格" />
          <el-table-column prop="upstreamSheet" label="上游工作表" />
          <el-table-column prop="upstreamRange" label="上游单元格 / 区域" />
        </el-table>
        <p v-if="excelResult.unresolved.length">未确认：{{ excelResult.unresolved.join('、') }}</p>
      </section>
      <section v-if="sqlResult" class="impact">
        <h3>SQL 输出字段血缘（{{ sqlResult.mappings.length }} 条已确认关系）</h3>
        <p>
          仅分析 SELECT 输出值的字段来源，不执行
          SQL。窗口函数会纳入分区、排序及可解析窗口边界的字段依赖；普通查询条件单独列在下方控制依赖中，不混入输出字段值来源。
        </p>
        <div v-for="warning in sqlResult.warnings" :key="warning" class="warning">
          {{ warnings[warning] || warning }}
        </div>
        <el-table :data="sqlResult.mappings" max-height="360" empty-text="无已确认字段关系">
          <el-table-column prop="table" label="上游表" />
          <el-table-column prop="column" label="上游字段" />
          <el-table-column prop="output" label="SQL 输出字段" />
          <el-table-column prop="fieldName" label="数据集字段" />
        </el-table>
        <p v-if="sqlResult.unresolved.length">未确认：{{ sqlResult.unresolved.join('、') }}</p>
        <h3>SQL 控制依赖（{{ sqlResult.controls?.length || 0 }} 条）</h3>
        <p>
          展示 SQL 各查询块中确认的筛选、关联、分组与排序字段，不代表每个输出字段均直接依赖它们。
        </p>
        <el-table :data="sqlResult.controls || []" max-height="360" empty-text="无已确认控制依赖">
          <el-table-column label="依赖类型"
            ><template #default="{ row }">{{
              controlLabels[row.kind] || row.kind
            }}</template></el-table-column
          >
          <el-table-column prop="table" label="上游表" />
          <el-table-column prop="column" label="上游字段" />
        </el-table>
      </section>
      <section v-if="viewResult" class="impact">
        <h3>StarRocks 视图上游（{{ viewResult.dependencies.length }} 条引用）</h3>
        <p>
          {{ viewResult.database }} / {{ viewResult.root }} ·
          仅解析当前库可见的视图及物化视图定义，未执行业务 SQL。
        </p>
        <div v-for="warning in viewResult.warnings" :key="warning" class="warning">
          {{ warnings[warning] || warning }}
        </div>
        <el-table :data="viewResult.dependencies" max-height="360" empty-text="未确认上游视图引用">
          <el-table-column prop="upstream" label="上游表 / 视图" />
          <el-table-column prop="downstream" label="下游视图" />
        </el-table>
      </section>
      <section v-if="physicalResult" class="impact">
        <h3>物理字段血缘（{{ physicalResult.mappings.length }} 条已确认关系）</h3>
        <p>
          需要数据源和数据集授权管理权限。仅查询外部数据源的结构元数据，按原始字段名精确匹配；不将
          SQL 或计算字段推测为物理字段。
        </p>
        <div v-for="warning in physicalResult.warnings" :key="warning" class="warning">
          {{ warnings[warning] || warning }}
        </div>
        <el-table :data="physicalResult.columns" max-height="320">
          <el-table-column prop="name" label="物理字段" />
          <el-table-column prop="label" label="字段名称" />
          <el-table-column prop="type" label="字段类型" />
        </el-table>
        <el-table :data="physicalResult.mappings" max-height="320">
          <el-table-column prop="physicalColumn" label="物理字段" />
          <el-table-column prop="fieldName" label="数据集字段" />
          <el-table-column prop="fieldId" label="字段 ID" />
        </el-table>
      </section>
      <section v-if="physicalFocus && impactStarted" class="impact">
        <h3>受影响的数据集（{{ impactItems.length }}）</h3>
        <p>
          仅显示当前有权查看的数据集。按已保存的表标识精确匹配，不推测不同库、大小写或未解析 SQL
          的关系；请继续加载直到扫描结束。
        </p>
        <div v-for="warning in impactWarnings" :key="warning" class="warning">
          {{ warnings[warning] || warning }}
        </div>
        <el-table :data="impactItems" max-height="300">
          <el-table-column prop="name" label="数据集" />
          <el-table-column label="操作" width="140"
            ><template #default="{ row }"
              ><el-button link type="primary" @click="openDataset(row)"
                >查看血缘</el-button
              ></template
            ></el-table-column
          >
        </el-table>
        <el-button v-if="impactCursor" :loading="impactLoading" @click="findImpact(true)"
          >继续扫描</el-button
        >
        <span v-else>扫描完成（已保存元数据范围）</span>
      </section>
    </template>
  </div>
</template>
<style scoped lang="less">
.lineage-page {
  margin: 8px;
  padding: 24px;
  background: var(--ContentBG, #fff);
  border-radius: 12px;
  min-height: calc(100% - 16px);
}
.heading h2 {
  margin: 0;
  font-size: 20px;
}
.heading p {
  font-size: 13px;
  color: #909399;
  margin: 8px 0 20px;
}
.controls {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 20px;
}
.dataset-toolbar {
  gap: 12px;
  padding: 12px 0;
  border-top: 1px solid #dee0e3;
  border-bottom: 1px solid #dee0e3;
}
.dataset-search,
.dataset-picker {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.dataset-search {
  flex: 0 1 328px;
}
.dataset-picker {
  flex: 0 1 360px;
}
.dataset-search :deep(.ed-input),
.dataset-search :deep(.el-input) {
  flex: 1;
  min-width: 0;
}
.filter-label {
  flex-shrink: 0;
  font-size: 14px;
  color: #646a73;
}
.dataset-select {
  flex: 1;
  min-width: 0;
}
.dataset-toolbar :deep(.ed-button),
.dataset-toolbar :deep(.el-button) {
  flex-shrink: 0;
  margin-left: 0;
}
@media (max-width: 768px) {
  .dataset-search,
  .dataset-picker {
    flex-basis: 100%;
  }
}
.view-switch {
  margin-left: auto;
}
.lineage-workspace {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  align-items: start;
  gap: 16px;
}
.workspace-main {
  min-width: 0;
}
.graph-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.lineage-list,
.detail-card {
  border: 1px solid #dee0e3;
  border-radius: 6px;
  background: var(--ContentBG, #fff);
  overflow: hidden;
}
.list-heading,
.detail-heading {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-bottom: 1px solid #eff0f1;
}
.list-heading span,
.detail-heading span {
  color: #646a73;
  font-size: 12px;
}
.detail-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.detail-heading {
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  overflow-wrap: anywhere;
}
.detail-heading strong {
  font-size: 15px;
}
.detail-values {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  gap: 14px 12px;
  margin: 0;
  padding: 16px;
  font-size: 13px;
}
.detail-values dt {
  color: #646a73;
}
.detail-values dd {
  margin: 0;
  overflow-wrap: anywhere;
}
.detail-card h3 {
  font-size: 14px;
  font-weight: 500;
  margin: 0;
  padding: 14px 16px;
}
.impact-link {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: calc(100% - 32px);
  margin: 0 16px 8px;
  padding: 12px;
  border: 1px solid #dee0e3;
  border-radius: 4px;
  background: transparent;
  color: inherit;
  cursor: pointer;
  &:hover {
    border-color: var(--ed-color-primary, #3370ff);
    color: var(--ed-color-primary, #3370ff);
  }
}
.impact-link strong {
  font-size: 13px;
  font-weight: 500;
}
.detail-note {
  margin: 12px 16px;
  font-size: 12px;
  color: #646a73;
  line-height: 1.6;
}
.detail-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 0 16px 16px;
}
.detail-actions :deep(.ed-button),
.detail-actions :deep(.el-button) {
  margin: 0;
  width: 100%;
}
@media (max-width: 1100px) {
  .lineage-workspace {
    grid-template-columns: minmax(0, 1fr);
  }
}
.warning {
  color: #a66a13;
  font-size: 13px;
  margin: 6px 0;
}
.impact {
  margin-top: 20px;
}
.impact p {
  font-size: 13px;
  color: #909399;
}
.impact > button,
.impact > span {
  margin-top: 12px;
}
</style>
