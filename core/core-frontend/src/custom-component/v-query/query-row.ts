import { computed, inject, provide, shallowReactive, watch, type InjectionKey } from 'vue'

type GridItem = {
  id: string
  component: string
  y: number
  sizeY: number
  isShow?: boolean
  isPlayer?: boolean
}

const heightsKey: InjectionKey<Map<string, number>> = Symbol('queryRowHeights')

// Each canvas owns its measurements. Never write zoomed pixels to the saved grid.
export function useQueryRowHeight(id: () => string, height: () => number) {
  const heights = inject(heightsKey, null)
  if (!heights) return
  watch(
    [id, height],
    ([key, value], _, cleanup) => {
      if (!key || !Number.isFinite(value) || value <= 0) return
      heights.set(key, value)
      cleanup(() => heights.delete(key))
    },
    { immediate: true }
  )
}

export function useQueryRows(items: () => GridItem[], cellHeight: () => number, gap: () => number) {
  const heights = shallowReactive(new Map<string, number>())
  provide(heightsKey, heights)

  const rows = computed(() => {
    if (!heights.size || !cellHeight()) return []
    const visible = items().filter(item => item.isShow !== false && item.component !== 'GroupArea')
    return visible.flatMap(item => {
      // Only fit the default three-row query card. Keep manual heights and shared rows intact.
      if (item.component !== 'VQuery' || item.sizeY !== 3 || item.isPlayer) return []
      const content = heights.get(item.id)
      if (!content) return []
      const end = item.y + item.sizeY
      if (
        visible.some(other => other !== item && other.y < end && other.y + other.sizeY > item.y)
      ) {
        return []
      }
      const height = Math.ceil(content + 2 * gap())
      return [{ id: item.id, end, height, delta: height - item.sizeY * cellHeight() }]
    })
  })

  return (item: GridItem, style: { top?: string; height?: string }) => {
    if (!rows.value.length) return style
    let offset = 0
    for (const row of rows.value) {
      if (row.id === item.id) style.height = row.height + 'px'
      if (item.y >= row.end) offset += row.delta
    }
    if (offset && style.top) style.top = parseFloat(style.top) + offset + 'px'
    return style
  }
}
