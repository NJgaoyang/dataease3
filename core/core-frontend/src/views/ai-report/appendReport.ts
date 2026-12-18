import type { AiReportEditorPatch } from '@/api/aiConversation'

const idPattern = /^[1-9][0-9]{0,18}$/
const containsId = (value: any, id: string): boolean => {
  if (value == null) return false
  if (typeof value === 'string' || typeof value === 'number')
    return String(value).split('#')[0] === id
  if (Array.isArray(value)) return value.some(item => containsId(item, id))
  if (typeof value !== 'object') return false
  return Object.entries(value).some(
    ([key, item]) => key.split('#')[0] === id || containsId(item, id)
  )
}

// Conservatively limit destructive edits to top-level independent charts. Native save still performs CAS.
export function independentChart(
  components: any[],
  views: Record<string, any>,
  id: string,
  dependencies: unknown[]
) {
  const target = components.find(component => String(component.id) === id)
  if (
    !idPattern.test(id) ||
    !target ||
    target.component !== 'UserView' ||
    target.isLock ||
    target.freeze ||
    target.isHang ||
    target.isShow === false ||
    target.dashboardHidden ||
    !views[id] ||
    target.linkageFilters?.length ||
    components.some(component => component !== target && containsId(component, id)) ||
    Object.entries(views).some(([key, view]) => key !== id && containsId(view, id)) ||
    dependencies.some(value => containsId(value, id))
  ) {
    throw new Error('chart has dependencies or is not an editable top-level chart')
  }
  return target
}

// Validate the entire patch before modifying any editor state.
export function appendReportPatch(
  components: any[],
  views: Record<string, any>,
  patch: AiReportEditorPatch,
  dependencies: unknown[] = []
) {
  const additions = JSON.parse(patch.componentData)
  // Up to 24 native visualizations plus one shared VQuery control.
  if (
    !Array.isArray(additions) ||
    additions.length < 1 ||
    additions.length > 25 ||
    additions.filter(item => item?.component === 'UserView').length > 24
  )
    throw new Error('invalid patch')
  const ids = new Set(Object.keys(views))
  for (const component of components) ids.add(String(component.id))
  const nextViews = { ...views }
  const combinationPatch = additions.length === 1 && additions[0]?.component === 'AiCombination'
  if (
    combinationPatch &&
    (patch.replaceId ||
      Object.keys(patch.canvasViewInfo).length ||
      components.filter(item => item.component === 'AiCombination').length >= 4)
  )
    throw new Error('invalid combination patch')
  const replacing = patch.replaceId
    ? independentChart(components, views, patch.replaceId, dependencies)
    : undefined
  if (replacing && (additions.length !== 1 || additions[0].component !== 'UserView'))
    throw new Error('invalid replacement')
  let bottom = 1
  let mobileBottom = 1
  for (const component of components) {
    const end = Number(component.y) + Number(component.sizeY)
    if (!Number.isFinite(end) || end < 1) throw new Error('invalid grid')
    bottom = Math.max(bottom, end)
    if (component.inMobile) {
      const mobileEnd = Number(component.my) + Number(component.mSizeY)
      if (!Number.isFinite(mobileEnd) || mobileEnd < 1) throw new Error('invalid mobile grid')
      mobileBottom = Math.max(mobileBottom, mobileEnd)
    }
  }
  let queries = 0
  const added = new Set<string>()
  const appended = additions.map(component => {
    const id = String(component.id)
    const view = patch.canvasViewInfo[id]
    const combination = combinationPatch && component.component === 'AiCombination'
    if (
      !idPattern.test(id) ||
      (ids.has(id) && !(replacing && id === patch.replaceId)) ||
      (!combination &&
        (!['UserView', 'VQuery'].includes(component.component) ||
          !view ||
          String(view.id) !== id ||
          (component.component === 'VQuery') !== (view.type === 'VQuery'))) ||
      (combination && (!component.propValue || view))
    )
      throw new Error('invalid chart')
    if (component.component === 'VQuery' && ++queries > 1) throw new Error('invalid query')
    const { x, y, sizeX, sizeY } = component
    if (
      ![x, y, sizeX, sizeY].every(value => Number.isInteger(value) && value > 0) ||
      x + sizeX > 73
    )
      throw new Error('invalid grid')
    ids.add(id)
    if (!combination) {
      added.add(id)
      nextViews[id] = view
    }
    if (replacing) {
      if (String(view.tableId) !== String(views[patch.replaceId!]?.tableId))
        throw new Error('replacement dataset changed')
      return {
        ...component,
        x: replacing.x,
        y: replacing.y,
        sizeX: replacing.sizeX,
        sizeY: replacing.sizeY,
        inMobile: replacing.inMobile,
        mx: replacing.mx,
        my: replacing.my,
        mSizeX: replacing.mSizeX,
        mSizeY: replacing.mSizeY,
        mStyle: replacing.mStyle,
        style: {
          ...component.style,
          left: replacing.style.left,
          top: replacing.style.top,
          width: replacing.style.width,
          height: replacing.style.height
        }
      }
    }
    if (component.inMobile) {
      if (
        ![component.mx, component.my, component.mSizeX, component.mSizeY].every(
          v => Number.isInteger(v) && v > 0
        ) ||
        component.mx + component.mSizeX > 73
      )
        throw new Error('invalid mobile grid')
      component.my = mobileBottom + component.my - 1
      component.mStyle = { ...component.mStyle, top: (component.my - 1) * 12 }
    }
    return {
      ...component,
      y: bottom + y - 1,
      style: { ...component.style, top: (bottom - 1) * 22 + Number(component.style.top || 0) }
    }
  })
  if (Object.keys(patch.canvasViewInfo).length !== added.size) throw new Error('invalid inventory')
  for (const item of additions.filter(component => component.component === 'VQuery')) {
    if (!Array.isArray(item.propValue) || !item.propValue.length || item.propValue.length > 4)
      throw new Error('invalid query')
    for (const condition of item.propValue) {
      if (
        !Array.isArray(condition.checkedFields) ||
        !condition.checkedFields.length ||
        condition.checkedFields.some(
          id =>
            !added.has(String(id)) ||
            patch.canvasViewInfo[id]?.type === 'VQuery' ||
            String(patch.canvasViewInfo[id]?.tableId) !== String(condition.dataset?.id) ||
            String(condition.checkedFieldsMap?.[id]) !== String(condition.field?.id)
        )
      )
        throw new Error('invalid query binding')
    }
  }
  if (replacing) {
    if (String(appended[0].id) !== patch.replaceId) delete nextViews[patch.replaceId]
    return {
      components: components.map(item => (item === replacing ? appended[0] : item)),
      views: nextViews
    }
  }
  return { components: [...components, ...appended], views: nextViews }
}
