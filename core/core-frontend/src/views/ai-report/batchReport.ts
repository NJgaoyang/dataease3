import type { AiReportEditorPatch, AiReportMetricPatch } from '@/api/aiConversation'
import { independentChart } from './appendReport'
import { appendMetricExtension, metricExtensionTarget } from './extendMetrics'

type Row = Record<string, unknown>
type Component = Row & { id?: string | number; component?: string; propValue?: unknown[] }
export type BatchCanvas = {
  target: string
  components: Component[]
  views: Record<string, Row>
  dependencies: unknown[]
}
export type BatchMode = 'rename' | 'extend' | 'replace'
export interface BatchTarget {
  id: string
  dataset: string
  title: string
  type: string
  path: string
  modes: BatchMode[]
  signature: string
}
export type BatchEdit = {
  target: BatchTarget
  mode: BatchMode
  patch: AiReportEditorPatch | AiReportMetricPatch
  expectedType: string
  expectedTitle: string
}
export const batchLimit = 8

function key(value: unknown) {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) return ''
  return /^[1-9][0-9]{0,18}$/.test(String(value)) ? String(value) : ''
}

// Flatten native containers only for dependency checks. A parent owning a child is not a
// dependent chart. Keep its other settings (and every hidden tab's bindings) in the check.
function indexCanvas(canvas: BatchCanvas) {
  const seen = new Set<string>()
  const flat: Component[] = []
  const charts = new Map<string, Component>()
  const paths = new Map<string, string>()
  const unlocked = (c: Row) =>
    !c.isLock && !c.freeze && !c.isHang && !c.dashboardHidden && c.isShow !== false && !c.hidden
  function visit(items: Component[], path: string, editable: boolean, depth: number) {
    if (!Array.isArray(items) || items.length > 512 || depth > 8) throw Error('invalid canvas')
    for (const c of items) {
      const id = String(c?.id ?? '')
      if (!id || seen.has(id) || seen.size >= 512) throw Error('invalid component')
      seen.add(id)
      const active = editable && unlocked(c)
      const name = String(c.name || c.label || id)
      if (c.component === 'Group' && Array.isArray(c.propValue)) {
        flat.push({ ...c, propValue: [] })
        visit(c.propValue as Component[], path + name + ' / ', active, depth + 1)
      } else if (c.component === 'DeTabs' && Array.isArray(c.propValue)) {
        const tabs = c.propValue as Row[]
        flat.push({ ...c, propValue: tabs.map(tab => ({ ...tab, componentData: [] })) })
        tabs.forEach((tab, i) => {
          if (tab.componentData == null) return
          const label = String(tab.label || tab.title || tab.name || i + 1)
          visit(
            tab.componentData as Component[],
            path + name + ' / ' + label + ' / ',
            active && unlocked(tab),
            depth + 1
          )
        })
      } else {
        flat.push(c)
        if (active && c.component === 'UserView' && key(c.id) && !c.isPlugin) {
          charts.set(id, c)
          paths.set(id, path)
        }
      }
    }
  }
  visit(canvas.components, '', true, 0)
  const targets: BatchTarget[] = []
  for (const [id, item] of charts) {
    const view = canvas.views[id]
    if (
      !view ||
      key(view.id) !== id ||
      !key(view.tableId) ||
      (view.sceneId != null && key(view.sceneId) !== canvas.target) ||
      view.isPlugin ||
      view.type === 'VQuery' ||
      !view.type ||
      !['antv', 'custom'].includes(String(view.render))
    )
      continue
    const modes: BatchMode[] = ['rename']
    try {
      metricExtensionTarget([item], canvas.views, id)
      modes.push('extend')
    } catch {
      // Other native chart types can still keep their bindings and change title.
    }
    try {
      independentChart(flat, canvas.views, id, canvas.dependencies)
      if (!view.jumpActive) modes.push('replace')
    } catch {
      // Never replace the axes or style of a referenced chart.
    }
    const path = paths.get(id)!
    targets.push({
      id,
      dataset: key(view.tableId),
      title: String(view.title || item.name || id),
      type: String(view.type),
      path,
      modes,
      signature: JSON.stringify([canvas.target, path, item, view])
    })
  }
  return { charts, targets }
}

export function batchTargets(canvas: BatchCanvas) {
  return indexCanvas(canvas).targets
}

// No editor mutations until every target and server response has passed. Preserve all native
// containment, event, mobile, layout, lock and positioning metadata when replacing a chart.
export function prepareBatch(canvas: BatchCanvas, edits: BatchEdit[]) {
  if (!key(canvas.target) || !edits.length || edits.length > batchLimit) throw Error('batch size')
  const { charts, targets } = indexCanvas(canvas)
  const updates = new Map<string, Component>()
  const views = { ...canvas.views }
  const ids = new Set<string>()
  for (const { target, patch, mode, expectedTitle, expectedType } of edits) {
    const { id } = target
    const current = targets.find(item => item.id === id)
    const component = charts.get(id)
    if (
      ids.has(id) ||
      !current ||
      !component ||
      current.signature !== target.signature ||
      !current.modes.includes(mode)
    )
      throw Error('chart changed')
    ids.add(id)
    if (mode === 'extend') {
      if (!('chartId' in patch) || patch.chartId !== id) throw Error('invalid extension')
      views[id] = appendMetricExtension([component], views, patch)[id]
      continue
    }
    if (!('componentData' in patch) || patch.replaceId !== id) throw Error('invalid target')
    const nodes = JSON.parse(patch.componentData)
    const node = nodes?.[0]
    const view = patch.canvasViewInfo[id]
    if (
      !Array.isArray(nodes) ||
      nodes.length !== 1 ||
      node?.component !== 'UserView' ||
      key(node.id) !== id ||
      Object.keys(patch.canvasViewInfo).length !== 1 ||
      !view ||
      key(view.id) !== id ||
      key(view.sceneId) !== canvas.target ||
      key(view.tableId) !== current.dataset ||
      view.type !== expectedType ||
      view.type !== node.innerType ||
      view.render !== node.render ||
      view.isPlugin ||
      node.isPlugin ||
      view.title !== expectedTitle ||
      !expectedTitle?.trim() ||
      expectedTitle.length > 64 ||
      /[<>\p{Cc}]/u.test(expectedTitle)
    )
      throw Error('invalid patch')
    const updated = { ...component, name: expectedTitle, label: expectedTitle }
    if ('title' in component) Object.assign(updated, { title: expectedTitle })
    if (mode === 'rename') views[id] = { ...views[id], title: expectedTitle }
    else {
      Object.assign(updated, { innerType: view.type, icon: node.icon, render: view.render })
      views[id] = view
    }
    updates.set(id, updated)
  }
  function rewrite(items: Component[]): Component[] {
    let changed = false
    const result = items.map(c => {
      let next = updates.get(String(c.id)) ?? c
      if (c.component === 'Group' && Array.isArray(c.propValue)) {
        const propValue = rewrite(c.propValue as Component[])
        if (propValue !== c.propValue) next = { ...c, propValue }
      } else if (c.component === 'DeTabs' && Array.isArray(c.propValue)) {
        const tabs = c.propValue as Row[]
        const propValue = tabs.map(tab => {
          if (!Array.isArray(tab.componentData)) return tab
          const componentData = rewrite(tab.componentData)
          return componentData === tab.componentData ? tab : { ...tab, componentData }
        })
        if (propValue.some((tab, index) => tab !== tabs[index])) next = { ...c, propValue }
      }
      changed ||= next !== c
      return next
    })
    return changed ? result : items
  }
  return { components: rewrite(canvas.components), views }
}
