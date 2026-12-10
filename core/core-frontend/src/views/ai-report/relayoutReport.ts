// Only ordinary top-level dashboard charts and native query controls.
// Preserve every identity, binding, mobile position, and non-geometric setting.
export function relayoutReport(components: any[], views: Record<string, any>, columns: number) {
  if (![1, 2, 3].includes(columns) || !components.length || components.length > 64)
    throw new Error('unsupported layout')
  const ids = new Set<string>()
  for (const component of components) {
    const id = String(component.id)
    if (
      !/^[1-9][0-9]{0,18}$/.test(id) ||
      ids.has(id) ||
      !views[id] ||
      String(views[id].id) !== id ||
      component.isLock ||
      component.isHang ||
      component.freeze ||
      component.isShow === false ||
      !['UserView', 'VQuery'].includes(component.component) ||
      (component.component === 'VQuery') !== (views[id].type === 'VQuery') ||
      !component.style ||
      typeof component.style !== 'object' ||
      ![component.x, component.y, component.sizeX, component.sizeY].every(
        v => Number.isInteger(v) && v > 0
      ) ||
      component.x + component.sizeX > 73 ||
      component.sizeY > 144
    )
      throw new Error('unsupported component')
    ids.add(id)
  }
  const positions = new Map<string, any>()
  let y = 1
  const setPosition = (component: any, x: number, top: number, width: number, height: number) => {
    positions.set(String(component.id), {
      ...component,
      x,
      y: top,
      sizeX: width,
      sizeY: height,
      style: {
        ...component.style,
        left: ((x - 1) * 1200) / 72,
        top: (top - 1) * 22,
        width: (width * 1200) / 72,
        height: height * 22
      }
    })
  }
  // Keep filter controls at the top and preserve their existing height.
  for (const component of components.filter(c => c.component === 'VQuery')) {
    setPosition(component, 1, y, 72, component.sizeY)
    y += component.sizeY
  }
  const charts = components.filter(c => c.component === 'UserView')
  const width = 72 / columns
  for (let i = 0; i < charts.length; i += columns) {
    const row = charts.slice(i, i + columns)
    const height = Math.max(...row.map(c => c.sizeY))
    row.forEach((component, index) =>
      setPosition(component, 1 + index * width, y, width, component.sizeY)
    )
    y += height
  }
  return components.map(component => positions.get(String(component.id)))
}

// Complex dashboards retain fixed top-level objects (groups, tabs, locked or hidden
// components, labels, etc.). Reflow only movable native charts/filters around their
// existing grid rectangles. Never enter or rewrite a nested canvas.
export function relayoutAroundFixed(
  components: any[],
  views: Record<string, any>,
  columns: number
) {
  if (![1, 2, 3].includes(columns) || !components.length || components.length > 128)
    throw new Error('unsupported layout')
  const ids = new Set<string>()
  const fixed: any[] = []
  const movable: any[] = []
  for (const component of components) {
    const id = String(component?.id)
    if (
      !/^[1-9][0-9]{0,18}$/.test(id) ||
      ids.has(id) ||
      !component.style ||
      ![component.x, component.y, component.sizeX, component.sizeY].every(
        v => Number.isSafeInteger(v) && v > 0
      ) ||
      component.x + component.sizeX > 73 ||
      component.y + component.sizeY > 4097 ||
      component.sizeY > 144 ||
      component.isHang ||
      (component.style.rotate && component.style.rotate !== 0)
    )
      throw new Error('unsupported component geometry')
    ids.add(id)
    const native = ['UserView', 'VQuery'].includes(component.component)
    if (
      native &&
      (!views[id] ||
        String(views[id].id) !== id ||
        (component.component === 'VQuery') !== (views[id].type === 'VQuery'))
    )
      throw new Error('unsupported view')
    if (native && !component.isLock && !component.freeze && component.isShow !== false)
      movable.push(component)
    else fixed.push(component)
  }
  if (!movable.length) throw new Error('no movable chart')
  if (!fixed.length && components.length <= 64) return relayoutReport(components, views, columns)
  const occupied = fixed.map(c => ({ x: c.x, y: c.y, w: c.sizeX, h: c.sizeY }))
  const intersects = (a: any, b: any) =>
    a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
  const positions = new Map<string, any>()
  const ordered = [
    ...movable.filter(c => c.component === 'VQuery'),
    ...movable.filter(c => c.component === 'UserView')
  ]
  for (const component of ordered) {
    const w = component.component === 'VQuery' ? 72 : 72 / columns
    const h = component.sizeY
    let chosen: { x: number; y: number; w: number; h: number } | undefined
    for (let y = 1; y + h <= 4097 && !chosen; y++) {
      for (let x = 1; x + w <= 73; x += w) {
        const candidate = { x, y, w, h }
        if (!occupied.some(rect => intersects(rect, candidate))) {
          chosen = candidate
          break
        }
      }
    }
    if (!chosen) throw new Error('layout exceeds native grid bound')
    occupied.push(chosen)
    const { x, y } = chosen
    positions.set(String(component.id), {
      ...component,
      x,
      y,
      sizeX: w,
      sizeY: h,
      style: {
        ...component.style,
        left: ((x - 1) * 1200) / 72,
        top: (y - 1) * 22,
        width: (w * 1200) / 72,
        height: h * 22
      }
    })
  }
  return components.map(c => positions.get(String(c.id)) ?? c)
}
