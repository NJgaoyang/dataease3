import { toRaw } from 'vue'
import { cloneDeep } from 'lodash-es'
import { mobileReportFilters } from './mobileReportLayout'
import type { ReportComponent } from './mobileReportDate'

// 只在当前 WebView 内存中保留已应用的选择。永远使用本次授权返回的组件、绑定及候选项。
const pairs = [
  ['selectValue', 'defaultValue'],
  ['mapValue', 'defaultMapValue'],
  ['conditionValueF', 'defaultConditionValueF'],
  ['conditionValueS', 'defaultConditionValueS'],
  ['conditionValueOperatorF', 'defaultConditionValueOperatorF'],
  ['conditionValueOperatorS', 'defaultConditionValueOperatorS'],
  ['numValueStart', 'defaultNumValueStart'],
  ['numValueEnd', 'defaultNumValueEnd']
] as const
type Selection = Record<string, unknown>
type Report = { id?: string; contentId?: string; updateTime?: string | number }
const published = new WeakMap<object, object[]>()
const memory = new Map<string, { valid: () => boolean; values: Map<string, Selection> }>()
const version = (report: Report) => [report.id, report.contentId, report.updateTime].join('/')
const key = (id: unknown, item: Selection) =>
  JSON.stringify([
    id,
    item.id,
    item.displayType,
    (item.field as { id?: string })?.id,
    (item.dataset as { id?: string })?.id,
    item.checkedFieldsMap,
    item.timeGranularity,
    item.timeGranularityMultiple
  ])

export const clearMobileSelections = () => memory.clear()
if (typeof window !== 'undefined')
  window.addEventListener('de-permission-invalidated', clearMobileSelections)
export const publishedConditions = (source: object) => published.get(toRaw(source))

export function rememberMobileSelections(
  report: Report,
  items: ReportComponent[],
  valid: () => boolean
) {
  if (!report.id || !valid()) return
  const id = version(report)
  const previous = memory.get(id)
  const values = previous?.valid() ? previous.values : new Map<string, Selection>()
  for (const filter of mobileReportFilters(items)) {
    for (const condition of filter.propValue || []) {
      const item = condition as Selection
      if (!item.visible || !item.id) continue
      const selected: Selection = {}
      for (const [field] of pairs) selected[field] = cloneDeep(item[field])
      values.set(key(filter.id, item), selected)
    }
  }
  memory.delete(id)
  if (memory.size >= 20) memory.delete(memory.keys().next().value)
  memory.set(id, { valid, values })
}

export function restoreMobileSelections(report: Report, items: ReportComponent[]) {
  const snapshot = memory.get(version(report))
  if (!snapshot) return
  if (!snapshot.valid()) {
    memory.clear()
    return
  }
  for (const filter of mobileReportFilters(items, true)) {
    const defaults = cloneDeep(filter.propValue || [])
    for (const condition of filter.propValue || []) {
      const item = condition as Selection
      if (!item.visible || !item.id) continue
      const selection = snapshot.values.get(key(filter.id, item))
      if (!selection) continue
      published.set(toRaw(filter), defaults)
      for (const [field, initial] of pairs) {
        if (selection[field] === undefined && !(field in item || initial in item)) continue
        item[field] = cloneDeep(selection[field])
        item[initial] = cloneDeep(selection[field])
      }
      item.defaultValueFirstItem = false
      const selected = selection.selectValue
      item.defaultValueCheck =
        [8, 22].includes(Number(item.displayType)) ||
        (Array.isArray(selected) ? selected.length > 0 : selected != null && selected !== '')
      if ([1, 7].includes(Number(item.displayType))) item.timeType = 'fixed'
    }
  }
}
