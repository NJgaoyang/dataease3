import dayjs from 'dayjs'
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

// 顶栏只读主画布筛选器，按配置顺序选取第一个有效日期。昨日仅为显示值。
export function mobileReportDate(
  components: ReportComponent[],
  applied: boolean,
  now = new Date()
) {
  for (const component of components) {
    if (
      component.component !== 'VQuery' ||
      component.category === 'hidden' ||
      component.isShow === false ||
      component.isPlayer ||
      !Array.isArray(component.propValue)
    )
      continue
    for (const item of component.propValue) {
      try {
        const label = conditionDate(item, applied, now)
        if (label) return label
      } catch (error) {
        if (!(error instanceof DynamicTimeError || error instanceof FixedTimeError)) throw error
      }
    }
  }
  return dayjs(now).subtract(1, 'day').format('YYYY-MM-DD')
}
