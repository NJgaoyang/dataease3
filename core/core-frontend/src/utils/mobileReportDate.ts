import dayjs from 'dayjs'
import { mobileReportFilters } from './mobileReportLayout'
import {
  DynamicTimeError,
  evaluateRuntimeDynamicDefault,
  type DynamicDefaultConfig
} from '@/custom-component/v-query/dynamic-default-time'
import { FixedTimeError, readFixedTimeValue } from '@/custom-component/v-query/fixed-time-value'

type DateCondition = Partial<DynamicDefaultConfig> & {
  name?: string
  visible?: boolean
  field?: { deType?: number }
  selectValue?: unknown
  defaultValue?: unknown
  defaultValueFirstItem?: boolean
}

export type ReportComponent = {
  id?: string | number
  component: string
  isShow?: boolean
  category?: string
  isPlayer?: boolean
  propValue?: DateCondition[]
}

const conditionDate = (item: DateCondition, applied: boolean, now: Date) => {
  if (!item.visible || (!applied && !item.defaultValueCheck)) return ''
  const type = Number(item.displayType)
  const value = applied || item.defaultValueFirstItem ? item.selectValue : item.defaultValue
  if (type === 1 || type === 7) {
    const selected =
      !applied && item.timeType === 'dynamic'
        ? evaluateRuntimeDynamicDefault(item as DynamicDefaultConfig, now)
        : readFixedTimeValue(value)
    const unit =
      type === 1 ? item.timeGranularity : item.timeGranularityMultiple?.replace(/range$/, '')
    const format = unit === 'year' ? 'YYYY' : unit === 'month' ? 'YYYY-MM' : 'YYYY-MM-DD'
    const values = Array.isArray(selected) ? selected : [selected]
    const dates = values.map(entry => {
      if (!(entry instanceof Date) && typeof entry !== 'string' && typeof entry !== 'number')
        return ''
      const date = dayjs(entry)
      return date.isValid() ? date.format(format) : ''
    })
    return dates.every(Boolean) ? [...new Set(dates)].join(' ~ ') : ''
  }
  // 枚举类型只读可见标签，不展示后端映射 ID。
  if (![0, 2, 5].includes(type)) return ''
  if (
    item.field?.deType !== 1 &&
    !/日期|月份|年月|年度|年份|\b(?:date|month|year)\b/i.test(item.name || '')
  )
    return ''
  return (Array.isArray(value) ? value : [value])
    .filter(
      label =>
        (typeof label === 'string' && label.trim() && label !== '_empty_$') ||
        typeof label === 'number'
    )
    .join('、')
}

// 顶栏优先读主画布，再读当前 Tab 的第一个有效日期。昨日仅为显示值。
export function reportDateDisplay(
  components: ReportComponent[],
  applied: boolean,
  now = new Date()
) {
  for (const component of mobileReportFilters(components)) {
    for (const item of component.propValue) {
      try {
        const label = conditionDate(item, applied, now)
        if (label) return { text: label, reference: false }
      } catch (error) {
        if (!(error instanceof DynamicTimeError || error instanceof FixedTimeError)) throw error
      }
    }
  }
  return { text: dayjs(now).subtract(1, 'day').format('YYYY-MM-DD'), reference: true }
}

export function mobileReportDate(
  components: ReportComponent[],
  applied: boolean,
  now = new Date()
) {
  return reportDateDisplay(components, applied, now).text
}
