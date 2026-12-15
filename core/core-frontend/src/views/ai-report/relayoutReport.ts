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
      component.dashboardHidden ||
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
    if (
      native &&
      !component.isLock &&
      !component.freeze &&
      component.isShow !== false &&
      !component.dashboardHidden
    )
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

// Explicit opt-in for nested dashboard layout. Tabs use their own 72-column grid;
// groups use native normalized groupStyle geometry. Never expand a group or mutate
// another page's settings, external DeScreen references or mobile coordinates.
export function relayoutNestedReport(
  components: any[],
  views: Record<string, any>,
  columns: number
) {
  if (![1, 2, 3].includes(columns)) throw new Error('unsupported columns')
  const seen = new Set<string>()
  let changed = false
  const movable = (c: any) =>
    ['UserView', 'VQuery'].includes(c.component) &&
    !c.isLock &&
    !c.freeze &&
    !c.isHang &&
    c.isShow !== false &&
    !c.dashboardHidden
  const editableContainer = (c: any) =>
    !c.isLock &&
    !c.freeze &&
    !c.isHang &&
    c.isShow !== false &&
    !c.dashboardHidden &&
    !c.style?.rotate
  const verifyView = (c: any) => {
    const view = views[String(c.id)]
    if (
      !view ||
      String(view.id) !== String(c.id) ||
      (c.component === 'VQuery') !== (view.type === 'VQuery')
    )
      throw new Error('invalid nested chart')
  }
  const groupLayout = (parent: any, children: any[]) => {
    if (!children.some(movable)) return children
    const width = parent.style?.width,
      height = parent.style?.height
    if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0)
      throw new Error('invalid group size')
    const geometry = (c: any) => {
      const g = c.groupStyle
      if (
        !g ||
        ![g.left, g.top, g.width, g.height].every(Number.isFinite) ||
        g.left < 0 ||
        g.top < 0 ||
        g.width <= 0 ||
        g.height <= 0 ||
        g.left + g.width > 1.000001 ||
        g.top + g.height > 1.000001 ||
        c.isHang ||
        c.style?.rotate
      )
        throw new Error('unsupported group geometry')
      return { x: g.left * 72, y: g.top * 72, w: g.width * 72, h: g.height * 72 }
    }
    const occupied = children.filter(c => !movable(c)).map(geometry)
    const intersects = (a: any, b: any) =>
      a.x < b.x + b.w - 1e-7 &&
      b.x < a.x + a.w - 1e-7 &&
      a.y < b.y + b.h - 1e-7 &&
      b.y < a.y + a.h - 1e-7
    const positions = new Map<string, any>()
    const ordered = [
      ...children.filter(c => movable(c) && c.component === 'VQuery'),
      ...children.filter(c => movable(c) && c.component === 'UserView')
    ]
    for (const c of ordered) {
      verifyView(c)
      const rect = geometry(c)
      const w = c.component === 'VQuery' ? 72 : 72 / columns
      const h = Math.max(1, Math.ceil(rect.h - 1e-7))
      let chosen: { x: number; y: number; w: number; h: number } | undefined
      for (let y = 0; y + h <= 72 && !chosen; y++)
        for (let x = 0; x + w <= 72; x += w) {
          const candidate = { x, y, w, h }
          if (!occupied.some(r => intersects(r, candidate))) {
            chosen = candidate
            break
          }
        }
      if (!chosen) throw new Error('group has no available space')
      occupied.push(chosen)
      const groupStyle = {
        ...c.groupStyle,
        left: chosen.x / 72,
        top: chosen.y / 72,
        width: w / 72,
        height: h / 72
      }
      positions.set(String(c.id), {
        ...c,
        groupStyle,
        style: {
          ...c.style,
          left: groupStyle.left * width,
          top: groupStyle.top * height,
          width: groupStyle.width * width,
          height: groupStyle.height * height
        }
      })
      changed = true
    }
    return children.map(c => positions.get(String(c.id)) ?? c)
  }
  const visit = (items: any[], depth: number, group?: any): any[] => {
    if (!Array.isArray(items) || depth > 8 || items.length > 128)
      throw new Error('nested layout bound')
    const nested = items.map(c => {
      const id = String(c?.id)
      if (!/^[1-9][0-9]{0,18}$/.test(id) || seen.has(id) || seen.size >= 512)
        throw new Error('invalid nested inventory')
      seen.add(id)
      if (!editableContainer(c)) return c
      if (c.component === 'Group' && Array.isArray(c.propValue))
        return { ...c, propValue: visit(c.propValue, depth + 1, c) }
      if (c.component === 'DeTabs' && Array.isArray(c.propValue)) {
        const pages = c.propValue.map(tab =>
          tab.hidden || !Array.isArray(tab.componentData)
            ? tab
            : { ...tab, componentData: visit(tab.componentData, depth + 1) }
        )
        return { ...c, propValue: pages }
      }
      return c
    })
    if (group) return groupLayout(group, nested)
    if (!nested.some(movable)) return nested
    changed = true
    return relayoutAroundFixed(nested, views, columns)
  }
  const result = visit(components, 0)
  if (!changed) throw new Error('no movable chart')
  return result
}
