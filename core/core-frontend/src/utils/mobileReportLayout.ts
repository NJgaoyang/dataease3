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

interface MobileGridItem {
  id: string
  component: string
  y: number
  sizeY: number
  isPlayer?: boolean
  propValue?: { visible?: boolean }[]
}

// 仅移除查询组件独占的网格区间，保留并排图表和设计者预留的空行。
export function mobileFilterLayout<T extends MobileGridItem>(items: T[]) {
  const filters = items.filter(
    item =>
      item.component === 'VQuery' &&
      !item.isPlayer &&
      Array.isArray(item.propValue) &&
      item.propValue.some(field => field.visible)
  )
  const offsets = new Map<number, number>()
  if (!filters.length) return { filters, charts: items, offsets }
  const charts = items.filter(item => !filters.includes(item))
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
    if (filters.some(covers) && !charts.some(covers)) offset += edges[index + 1] - start
  })
  return { filters, charts, offsets }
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
