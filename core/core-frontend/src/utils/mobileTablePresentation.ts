// Presentation of authorized table results only. No data requests.
export interface MobileField {
  id: string
  key: string
  label: string
  measure: boolean
  date: boolean
  rank: boolean
  city: boolean
  additive: boolean
  summary?: string
  formatter?: BaseFormatter
}
type Row = Record<string, unknown>
export interface MobileTableModel {
  mode: 'table' | 'empty' | 'kpi-grid' | 'ranking-list' | 'card-list'
  dimensions: MobileField[]
  measures: MobileField[]
  rank?: MobileField
  cityKey?: string
  grouping?: CardGrouping
  dimensionLabel?: string
  updatedAt?: string
  citySummary?: Chart['data']['mobileCitySummary']
  customTotals?: Record<string, unknown>
  rows: Row[]
}
const table = (): MobileTableModel => ({ mode: 'table', dimensions: [], measures: [], rows: [] })
const numeric = (value: unknown) =>
  typeof value === 'number'
    ? Number.isFinite(value)
    : typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))

export type MetricCardStyle = 'color' | 'focus' | 'simple'
export interface MetricCardSettings {
  metricCards?: boolean
  metricCardStyle?: MetricCardStyle
  primaryMetrics?: Record<string, string>
  groupTotals?: Record<string, CardGrouping>
}

const isRank = (label: string) => /rank|ranking|排名|名次/i.test(label)
const numericField = (axis: Axis) => [2, 3, 4].includes(axis.deType)

// PC 和手机采用相同口径。数据集已经算好的比例无法从各行比例推算出整体比例。
export function tableSummaryMethod(
  axis: Partial<Axis>,
  option?: Partial<ChartBasicStyle['seriesSummary'][number]>
) {
  if (option?.show === false) return 'hidden'
  if (option?.summary && (option.summary !== 'sum' || option.manual)) return option.summary
  const aggregation = axis.summary?.toLowerCase()
  if (axis.agg || aggregation === 'count_distinct' || aggregation === 'avg') return 'recompute'
  const formatter = axis.formatterCfg
  const ratio =
    formatter?.type === 'percent' ||
    /[%％]/.test(formatter?.suffix || '') ||
    axis.compareCalc?.type === 'percent' ||
    [axis.chartShowName, axis.name].some(name =>
      /(?:率|比例|占比|佔比|比重|百分比|[%％]|(?:^|[ _-])(?:ratio|rate|percent|pct))\s*$/i.test(
        name || ''
      )
    )
  if (ratio) return 'ratio'
  return aggregation === 'min' || aggregation === 'max' ? aggregation : 'sum'
}

// PC 定义统计口径，移动布局只覆盖展示样式。兼容已保存的旧移动布局。
export function mobileTableAttributes(pc: ChartAttr, mobile?: ChartAttr) {
  if (!mobile || !pc?.basicStyle) return mobile || pc
  const original = pc.basicStyle.seriesSummary || []
  const saved = mobile.basicStyle?.seriesSummary || []
  const active = new Set(original.map(item => item.field))
  return {
    ...mobile,
    basicStyle: {
      ...mobile.basicStyle,
      showSummary: pc.basicStyle.showSummary ?? mobile.basicStyle?.showSummary,
      seriesSummary: [
        ...saved.filter(
          item =>
            !active.has(item.field) &&
            !['ratio', 'custom', 'recompute', 'closing'].includes(item.summary)
        ),
        ...original.map(item => ({ ...item }))
      ]
    }
  }
}

// 设计器没有结果行。仅列出可用轴字段，实际突出项仍由查看者拿到的可见指标决定。
export const primaryMetricOptions = (chart: Chart) => {
  if (!['table-normal', 'table-info'].includes(chart.type) || chart.drill) return []
  const attr = chart.customAttr
  if (typeof attr === 'object' && attr?.tableHeader?.headerGroup) return []
  const axes = [...(chart.xAxis || []), ...(chart.yAxis || [])]
  if (axes.some(axis => !axis.hide && axis.deType === 7)) return []
  const options = new Map<string, string>()
  for (const axis of axes) {
    const label = axis.chartShowName || axis.name || axis.dataeaseName
    if (axis.hide || axis.id == null || isRank(label)) continue
    if (chart.yAxis?.includes(axis) || (chart.type === 'table-info' && numericField(axis))) {
      options.set(String(axis.id), label)
    }
  }
  return Array.from(options, ([id, label]) => ({ id, label }))
}

const cityLabel = (name?: string) => /城市|\bcity\b/i.test(name || '')

export interface CardGrouping {
  fieldId?: string
  updatedField?: string
  threshold?: number
  details?: boolean
}

function groupDimension(axes: Axis[], grouping?: CardGrouping) {
  return axes?.find(
    field =>
      !field.hide &&
      !field.desensitized &&
      field.deType === 0 &&
      (grouping?.fieldId
        ? String(field.id) === grouping.fieldId
        : [field.chartShowName, field.name].some(cityLabel))
  )
}

// 只调整本次手机请求，保留 PC 的页码、分页模式和设计稿。
export function mobileCardRequest(
  chart: Chart,
  attr: DeepPartial<ChartAttr>,
  grouping?: CardGrouping
): Chart {
  if (chart.dataFrom === 'template' || !primaryMetricOptions({ ...chart, customAttr: attr }).length)
    return chart
  const basic = attr.basicStyle
  const configured = Number(chart.chartExtRequest?.pageSize ?? basic.tablePageSize)
  const pageSize =
    basic.tablePageMode === 'page' && Number.isSafeInteger(configured) && configured > 0
      ? Math.min(configured, 10)
      : 10
  const city = groupDimension(chart.xAxis, grouping)
  const updated = chart.xAxis?.find(
    field =>
      field.id != null &&
      String(field.id) === grouping?.updatedField &&
      field.deType === 1 &&
      !field.hide &&
      !field.desensitized
  )
  return {
    ...chart,
    customAttr: {
      ...attr,
      basicStyle: {
        ...basic,
        tablePageMode: 'page',
        tablePageSize: pageSize,
        mobileUpdatedField: updated ? String(updated.id) : undefined
      }
    },
    chartExtRequest: {
      ...chart.chartExtRequest,
      pageSize,
      goPage: 1,
      mobileCityKey: city?.dataeaseName
    }
  }
}

export const metricCardLayout = (
  measures: MobileField[],
  settings: MetricCardSettings | undefined,
  chartId: string
) => {
  const style = settings?.metricCards === true ? settings.metricCardStyle || 'color' : 'plain'
  if (style !== 'focus')
    return { style: style === 'simple' || style === 'plain' ? style : 'color', measures }
  const id = settings?.primaryMetrics?.[chartId]
  const primary = measures.find(field => field.id === id) || measures[0]
  return { style, primary, measures: measures.filter(field => field !== primary) }
}

export const resolveMobileTable = (
  chart: ChartObj,
  total?: number,
  metricCards?: boolean,
  grouping?: CardGrouping
): MobileTableModel => {
  if (metricCards === false) return table()
  if (!['table-info', 'table-normal'].includes(chart.type) || chart.drill) return table()
  const fields = chart.data?.fields || []
  const attr = chart.customAttr
  const source = (chart.data?.tableRow || []) as Row[]
  const withSummary = metricCards === true && attr?.basicStyle?.showSummary
  // S2 在绘制时会往数组末尾追加 SUMMARY 行。切换 Tab 或展示方式后仍只取原始明细。
  const rows = withSummary ? source.filter(row => row.SUMMARY !== true) : source
  if (!rows.length) {
    // 空结果可能连字段列表也没有。只用配置判断能否展示卡片，不生成任何数据或字段标签。
    // 总数仍为正时可能只是当前页为空，保留原表的翻页能力。
    if (metricCards !== true || Number(total) > 0 || !primaryMetricOptions(chart).length)
      return table()
    return { mode: 'empty', dimensions: [], measures: [], rows: [] }
  }
  // 未配置的旧报表保留原自动识别规则。显式启用时只需当前页即可展示明细。
  if (!metricCards) {
    if (rows.length > 100 || (total != null && total > rows.length)) return table()
    if (attr?.basicStyle?.tablePageMode === 'page' && Number(total) !== rows.length) return table()
  }
  if (
    attr?.tableHeader?.headerGroup ||
    // 合并只影响 S2 的绘制，卡片可以直接按原始行展示重复的维度。
    (!metricCards && (attr?.tableCell?.mergeCells || attr?.basicStyle?.showSummary))
  )
    return table()
  const axes = [...(chart.xAxis || []), ...(chart.yAxis || [])]
  const visible: MobileField[] = []
  for (const field of fields) {
    const axis = axes.find(item => item.dataeaseName === field.dataeaseName)
    // Never display a column absent from the configured axes, or a hidden column.
    if (!axis) return table()
    if (axis.hide === true) continue
    if (axis.deType === 7) return table()
    const key = field.dataeaseName
    if (visible.some(item => item.key === key)) continue
    if (!key || !rows.every(row => Object.prototype.hasOwnProperty.call(row, key))) return table()
    const label = axis.chartShowName || field.chartShowName || field.name || key
    const rank = isRank(label)
    const measure =
      (chart.yAxis || []).some(item => item.dataeaseName === key) ||
      ((!metricCards || chart.type === 'table-info') &&
        numericField(axis) &&
        rows.every(row => row[key] == null || numeric(row[key])))
    const option = attr?.basicStyle?.seriesSummary?.find(item => item.field === key)
    // PC 的开关控制表尾是否可见，卡片总计仍需沿用各指标的统计口径。
    const totalConfig = metricCards ? option : undefined
    visible.push({
      id: String(field.id),
      key,
      label,
      measure: measure && !rank,
      date: axis.deType === 1 && !axis.desensitized && !field.desensitized,
      rank,
      city:
        !axis.desensitized && !field.desensitized && [label, axis.name, field.name].some(cityLabel),
      summary: tableSummaryMethod({ ...axis, agg: axis.agg || field.agg }, totalConfig),
      additive:
        (totalConfig?.manual && totalConfig.summary === 'sum') ||
        ((!axis.summary || ['sum', 'count'].includes(axis.summary.toLowerCase())) &&
          (!axis.compareCalc?.type || axis.compareCalc.type === 'none') &&
          axis.formatterCfg?.type !== 'percent' &&
          !/[%％]/.test(axis.formatterCfg?.suffix || '')),
      formatter: axis.formatterCfg
    })
  }
  if (metricCards) {
    const measures = visible.filter(field => field.measure)
    if (!measures.length) return table()
    const dimensions = visible.filter(field => !field.measure)
    const grouped = grouping?.fieldId
      ? dimensions.find(field => field.id === grouping.fieldId)
      : dimensions.find(field => field.city)
    const cityKey = grouped?.key
    const time = dimensions.find(field => field.date && field.id === grouping?.updatedField)
    const updatedAt =
      time &&
      (Number(total) > rows.length
        ? chart.data?.mobileUpdatedAt
        : rows
            .map(row => String(row[time.key] ?? ''))
            .filter(value => /^\d{4}[-/]\d{2}[-/]\d{2}/.test(value))
            .sort()
            .pop())
    return {
      cityKey,
      updatedAt,
      grouping,
      dimensionLabel: grouping?.fieldId ? grouped?.label : undefined,
      citySummary: chart.data?.mobileCitySummary,
      customTotals: chart.data?.customSumResult,
      mode: rows.length === 1 ? 'kpi-grid' : 'card-list',
      dimensions,
      measures,
      rows
    }
  }
  if (visible.filter(field => field.rank).length > 1) return table()
  const rank = visible.find(field => field.rank)
  const dimensions = visible.filter(field => !field.measure && !field.rank)
  const measures = visible.filter(field => field.measure)
  const model: MobileTableModel = { mode: 'table', dimensions, measures, rank, rows }
  // A single result row with at least two metrics is a KPI grid, not a horizontal table.
  if (rows.length === 1 && measures.length >= 2 && !rank && dimensions.length <= 2)
    return { ...model, mode: 'kpi-grid' }
  // Keep all metrics and identifying dimensions; do not discard additional columns.
  if (
    rows.length > 1 &&
    rank &&
    measures.length === 1 &&
    rows.every(row => numeric(row[measures[0].key])) &&
    dimensions.length <= 1 &&
    !dimensions.some(f => f.date)
  )
    return { ...model, mode: 'ranking-list' }
  if (
    rows.length > 1 &&
    !rank &&
    dimensions.length >= 1 &&
    dimensions.length <= 2 &&
    measures.length >= 1 &&
    measures.length <= 5 &&
    visible.length <= 7 &&
    !dimensions.some(field => field.date)
  )
    return { ...model, mode: 'card-list' }
  return table()
}
