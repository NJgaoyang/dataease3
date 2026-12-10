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
