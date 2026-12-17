import Decimal from 'decimal.js'
import { tableSummaryMethod } from './mobileTablePresentation'

type Row = Record<string, unknown>
type Field = Pick<Axis, 'dataeaseName' | 'hide'>
type SummaryConfig = Array<Partial<ChartBasicStyle['seriesSummary'][number]>>

// 汇总器只保留每列的统计量。跨页平均值按所有明细行计算，不平均各页的小计。
function tableAccumulator(axis: Field[], config: SummaryConfig, custom: Row) {
  const columns = axis
    .filter(field => !field.hide)
    .map(field => {
      const key = field.dataeaseName
      const option = config?.find(item => item.field === key)
      return {
        key,
        method: tableSummaryMethod(field, option),
        valid: 0,
        sum: new Decimal(0),
        mean: new Decimal(0),
        deviation: new Decimal(0),
        extreme: undefined as number | undefined
      }
    })
  let count = 0
  const add = (rows: Row[]) => {
    for (const row of rows) {
      if (row.SUMMARY === true) continue
      count++
      for (const col of columns) {
        if (['hidden', 'custom', 'ratio', 'recompute', 'closing'].includes(col.method)) continue
        const raw = row[col.key]
        const text = raw == null ? '' : String(raw).trim()
        const value = text ? Number(text) : NaN
        if (Number.isFinite(value)) col.valid++
        if (col.method === 'max' || col.method === 'min') {
          if (Number.isFinite(value)) {
            const compare = col.method === 'max' ? Math.max : Math.min
            col.extreme = compare(col.extreme ?? value, value)
          }
          continue
        }
        const n = Number.isFinite(value) ? new Decimal(text) : new Decimal(0)
        if (col.method === 'var_pop' || col.method === 'stddev_pop') {
          const delta = new Decimal(n).minus(col.mean)
          col.mean = col.mean.plus(delta.div(count))
          col.deviation = col.deviation.plus(delta.times(new Decimal(n).minus(col.mean)))
        } else {
          col.sum = col.sum.plus(n)
        }
      }
    }
  }
  const result = () => {
    const total: Row = { SUMMARY: true }
    for (const { key, method, sum, valid, extreme, deviation } of columns) {
      if (method === 'hidden') continue
      if (
        method === 'ratio' ||
        method === 'recompute' ||
        method === 'closing' ||
        Object.prototype.hasOwnProperty.call(custom, key)
      ) {
        total[key] = custom?.[key] ?? '—'
        continue
      }
      if (method === 'sum' && valid) total[key] = sum.toNumber()
      if (method === 'avg' && valid) total[key] = sum.div(valid).toNumber()
      if (method === 'avgZero' && count) total[key] = sum.div(count).toNumber()
      if (method === 'max' || method === 'min') total[key] = extreme
      if (method === 'custom') total[key] = custom?.[key]
      if ((method === 'var_pop' || method === 'stddev_pop') && count > 1) {
        const variance = deviation.div(count - 1)
        total[key] = (method === 'stddev_pop' ? variance.sqrt() : variance).toNumber()
      }
    }
    return total
  }
  return {
    add,
    result,
    needsRows: columns.some(
      col => !['hidden', 'custom', 'ratio', 'recompute', 'closing'].includes(col.method)
    )
  }
}

export function getSummaryRow(
  rows: Row[],
  axis: Field[],
  config: SummaryConfig = [],
  custom: Row = {}
) {
  const summary = tableAccumulator(axis, config, custom)
  summary.add(rows)
  return summary.result()
}

type Page = {
  totalItems?: number
  data?: Partial<Chart['data']>
  code?: number | string
  paginationCountPending?: boolean
}

// 不改变画面页码。两页时只补另一页，更多页时按批读取并即时释放明细。
export async function getPagedSummary(
  chart: Chart,
  currentPage: number,
  pageSize: number,
  config: SummaryConfig,
  fetchPage: (page: number, size: number) => Promise<Page>,
  current: () => boolean,
  visibleRows: (chart: Chart) => Row[]
) {
  const total = Number(chart.totalItems)
  const fields = chart.data.fields
  const axis =
    chart.type === 'table-normal'
      ? chart.yAxis
      : chart.xAxis?.filter(field => [2, 3, 4].includes(field.deType))
  const available = new Set(fields.map(field => field.dataeaseName))
  const measures = (axis ?? []).filter(field => available.has(field.dataeaseName) && !field.hide)
  const summary = tableAccumulator(measures, config, chart.data.customSumResult)
  if (!summary.needsRows) return summary.result()
  if (!Number.isSafeInteger(total) || !Number.isSafeInteger(pageSize) || total < 1 || pageSize <= 0)
    throw new Error('Invalid summary pagination')
  const size = total <= pageSize * 2 ? pageSize : Math.max(pageSize, 1000)
  for (let page = 1; (page - 1) * size < total; page++) {
    if (!current()) return
    const batch = size === pageSize && currentPage === page ? chart : await fetchPage(page, size)
    if (!current()) return
    const data = batch?.data
    if (
      batch?.code ||
      batch?.paginationCountPending ||
      Number(batch?.totalItems) !== total ||
      !Array.isArray(data?.tableRow) ||
      data.tableRow.length !== Math.min(size, total - (page - 1) * size) ||
      data.fields?.length !== fields.length ||
      fields.some(
        (field, i) =>
          field.dataeaseName !== data.fields[i].dataeaseName ||
          field.deType !== data.fields[i].deType ||
          String(field.id) !== String(data.fields[i].id)
      )
    )
      throw new Error('Incomplete or inconsistent summary data')
    summary.add(visibleRows({ ...chart, data: { ...chart.data, ...data } }))
  }
  return summary.result()
}
