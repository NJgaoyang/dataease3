// Match the CSS grid breakpoint. Only the available CSS viewport width selects
// the published canvas; device names, orientation and physical pixels do not.
export const REPORT_LAYOUT_BREAKPOINT = 768

export const useDesktopReportLayout = (width: number = window.innerWidth): boolean =>
  width >= REPORT_LAYOUT_BREAKPOINT

export const isResponsiveReportEntry = (path: string) =>
  ['/', '/login', '/workbranch/index'].includes(path)

// Listen only for transitions across the breakpoint, not each resize event.
// The existing canvas resize detector handles resizing within the same mode.
export const observeReportLayout = (
  onChange: (desktop: boolean) => void,
  viewport: Pick<Window, 'innerWidth' | 'addEventListener' | 'removeEventListener'> = window
) => {
  let previous = useDesktopReportLayout(viewport.innerWidth)
  const resize = () => {
    const next = useDesktopReportLayout(viewport.innerWidth)
    if (next === previous) return
    previous = next
    onChange(next)
  }
  viewport.addEventListener('resize', resize)
  return () => viewport.removeEventListener('resize', resize)
}

// /panel 为 PC 手机设计器，调用处再按 inMobile 区分预览与编辑。
export const isMobileReportPreview = () =>
  typeof window !== 'undefined' &&
  window.location?.pathname?.endsWith('/mobile.html') &&
  /^#\/panel(?:\/mobile)?(?:\?|$)/.test(window.location?.hash || '')

interface MobileComponent {
  id?: string | number
  component: string
  category?: string
  isShow?: boolean
  isPlayer?: boolean
  mobileFilterExcluded?: boolean
  editableTabsValue?: string
  propValue?: unknown
}

const visible = (item: MobileComponent) =>
  item.category !== 'hidden' && item.isShow !== false && !item.isPlayer

const hasConditions = (item: MobileComponent) =>
  item.component === 'VQuery' &&
  visible(item) &&
  Array.isArray(item.propValue) &&
  item.propValue.some(field => field.visible)

// 同一画布只挂载一个抽屉。保留查询组件原引用，应用时图表和日期都读到最新值。
export function mobileReportFilters<T extends MobileComponent>(items: T[], allTabs = false): T[] {
  const filters = items.filter(hasConditions)
  for (const item of items) {
    if (item.component !== 'DeTabs' || !visible(item) || !Array.isArray(item.propValue)) continue
    const tabs = item.propValue.filter(tab => !tab.hidden)
    const active = tabs.find(tab => tab.name === item.editableTabsValue) ?? tabs[0]
    for (const tab of tabs) {
      if ((allTabs || tab === active) && Array.isArray(tab.componentData)) {
        filters.push(...mobileReportFilters<T>(tab.componentData, allTabs))
      }
    }
  }
  return filters
}

// inMobile 只表示是否占用手机网格。复制和还原也会设为 false，
// 共用筛选按图表绑定进入抽屉，只有用户主动移除才记录 mobileFilterExcluded。
export function withMobileReportFilters<T extends MobileComponent>(
  items: T[],
  candidates: T[],
  views: Record<string, { tableId?: string | number }>
): T[] {
  if (!candidates.length) return items
  const charts = new Set<string>()
  const collect = (list: T[]) => {
    for (const item of list) {
      if (!visible(item)) continue
      if (item.component === 'UserView' && item.id != null) charts.add(String(item.id))
      if (item.component === 'Group' && Array.isArray(item.propValue)) collect(item.propValue)
      if (item.component === 'DeTabs' && Array.isArray(item.propValue)) {
        for (const tab of item.propValue) {
          if (!tab.hidden && Array.isArray(tab.componentData)) collect(tab.componentData)
        }
      }
    }
  }
  collect(items)
  const ids = new Set(items.map(item => String(item.id)))
  const extra = candidates.filter(item => {
    if (
      item.mobileFilterExcluded ||
      ids.has(String(item.id)) ||
      !hasConditions(item) ||
      !Array.isArray(item.propValue)
    )
      return false
    return item.propValue.some(field => {
      if (!field.visible) return false
      if (field.auto && field.dataset?.id != null) {
        return Array.from(charts).some(
          id =>
            String(views[id]?.tableId) === String(field.dataset.id) &&
            (!field.field?.chartId || String(field.field.chartId) === id)
        )
      }
      const bindings = field.treeCheckedList?.length ? field.treeCheckedList : [field]
      return bindings.some(binding =>
        binding.checkedFields?.some(id => charts.has(String(id)) && binding.checkedFieldsMap?.[id])
      )
    })
  })
  return items.concat(
    extra.map(item => ({ ...item, isShow: true, y: undefined, sizeY: undefined }))
  )
}

export interface MobileGridItem extends MobileComponent {
  id: string
  component: string
  y: number
  sizeY: number
  isPlayer?: boolean
  propValue?: {
    visible?: boolean
    name?: string
    hidden?: boolean
    componentData?: MobileGridItem[]
  }[]
}

// 仅移除查询组件独占的网格区间，保留并排图表和设计者预留的空行。
export function mobileFilterLayout<T extends MobileGridItem>(items: T[]) {
  const filters = mobileReportFilters(items)
  const availableFilters = mobileReportFilters(items, true)
  const local = items.filter(hasConditions)
  const offsets = new Map<number, number>()
  if (!local.length) return { filters, availableFilters, charts: items, offsets }
  const charts = items.filter(item => !local.includes(item))
  const grid = items.filter(
    item => !item.isPlayer && Number.isFinite(item.y) && Number.isFinite(item.sizeY)
  )
  const edges = [...new Set(grid.flatMap(item => [item.y, item.y + item.sizeY]))].sort(
    (a, b) => a - b
  )
  let offset = 0
  edges.forEach((start, index) => {
    offsets.set(start, offset)
    const covers = (item: T) => !item.isPlayer && item.y <= start && item.y + item.sizeY > start
    if (local.some(covers) && !charts.some(covers)) offset += edges[index + 1] - start
  })
  return { filters, availableFilters, charts, offsets }
}

// 只拉伸独占一行的卡片，不能盖住并排图表或下方的组件。布局仅用于渲染。
export function mobileCardSlot(item: MobileGridItem, charts: MobileGridItem[]) {
  if (item.isPlayer || item.component !== 'UserView') return ''
  const others = charts.filter(other => !other.isPlayer && other.id !== item.id)
  if (!others.length) return 'single'
  if (others.some(other => other.y < item.y + item.sizeY && other.y + other.sizeY > item.y))
    return 'shared'
  return others.some(other => other.y >= item.y + item.sizeY) ? 'row' : 'last'
}

// 与 DeTabs 子画布的 canvasId 一致，非当前页签的测量值不参与外层排版。
export function mobileMetricSource(item: MobileGridItem) {
  if (item.component === 'UserView') return String(item.id)
  if (item.component !== 'DeTabs' || !Array.isArray(item.propValue)) return
  const tabs = item.propValue.filter(tab => !tab.hidden)
  const active = tabs.find(tab => tab.name === item.editableTabsValue) ?? tabs[0]
  if (active) return item.id + '--' + active.name
}
