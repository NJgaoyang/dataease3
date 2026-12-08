// Presentation of authorized table results only. No data requests or inferred totals.
export interface MobileField {
  id: string
  key: string
  label: string
  measure: boolean
  date: boolean
  rank: boolean
  city: boolean
  formatter?: BaseFormatter
}
type Row = Record<string, unknown>
export interface MobileTableModel {
  mode: 'table' | 'kpi-grid' | 'ranking-list' | 'card-list'
  dimensions: MobileField[]
  measures: MobileField[]
  rank?: MobileField
  rows: Row[]
}
const table = (): MobileTableModel => ({ mode: 'table', dimensions: [], measures: [], rows: [] })
const numeric = (value: unknown) =>
  typeof value === 'number'
    ? Number.isFinite(value)
    : typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))

export const resolveMobileTable = (chart: ChartObj, total?: number): MobileTableModel => {
  if (!['table-info', 'table-normal'].includes(chart.type) || chart.drill) return table()
  const fields = chart.data?.fields || []
  const rows = (chart.data?.tableRow || []) as Row[]
  // A page or top-N subset is not a complete summary. Keep the original table.
  if (!rows.length || rows.length > 100 || (total != null && total > rows.length)) return table()
  const attr = chart.customAttr
  if (attr?.basicStyle?.tablePageMode === 'page' && Number(total) !== rows.length) return table()
  if (
    attr?.tableHeader?.headerGroup ||
    attr?.tableCell?.mergeCells ||
    attr?.basicStyle?.showSummary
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
    if (!key || !rows.every(row => Object.prototype.hasOwnProperty.call(row, key))) return table()
    const label = axis.chartShowName || field.chartShowName || field.name || key
    const rank = /rank|ranking|排名|名次/i.test(label)
    const measure =
      (chart.yAxis || []).some(item => item.dataeaseName === key) ||
      ([2, 3, 4].includes(axis.deType) && rows.every(row => row[key] == null || numeric(row[key])))
    visible.push({
      id: String(field.id),
      key,
      label,
      measure: measure && !rank,
      date: axis.deType === 1,
      rank,
      city: /city|城市/i.test(label),
      formatter: axis.formatterCfg
    })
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
