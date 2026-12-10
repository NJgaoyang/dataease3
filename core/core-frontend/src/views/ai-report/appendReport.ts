import type { AiReportEditorPatch } from '@/api/aiConversation'

// No destructive edits: retain existing components, chart definitions and nested IDs.
export function appendReportPatch(
  components: any[],
  views: Record<string, any>,
  patch: AiReportEditorPatch
) {
  const additions = JSON.parse(patch.componentData)
  if (!Array.isArray(additions) || additions.length < 1 || additions.length > 12)
    throw new Error('invalid patch')
  const ids = new Set(Object.keys(views))
  for (const component of components) ids.add(String(component.id))
  const nextViews = { ...views }
  let bottom = 1
  for (const component of components) {
    const end = Number(component.y) + Number(component.sizeY)
    if (!Number.isFinite(end) || end < 1) throw new Error('invalid grid')
    bottom = Math.max(bottom, end)
  }
  const appended = additions.map(component => {
    const id = String(component.id)
    if (
      !/^[1-9][0-9]{0,18}$/.test(id) ||
      ids.has(id) ||
      component.component !== 'UserView' ||
      !patch.canvasViewInfo[id] ||
      String(patch.canvasViewInfo[id].id) !== id
    )
      throw new Error('invalid chart')
    ids.add(id)
    nextViews[id] = patch.canvasViewInfo[id]
    return {
      ...component,
      y: bottom + Number(component.y) - 1,
      style: { ...component.style, top: (bottom - 1) * 22 + Number(component.style.top || 0) }
    }
  })
  return { components: [...components, ...appended], views: nextViews }
}
