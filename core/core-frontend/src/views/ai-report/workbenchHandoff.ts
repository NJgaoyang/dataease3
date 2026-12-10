// A handoff carries only a resource ID and the requested native editor mode.
// Never carry SQL, formulas, tokens, model text or conversation IDs through a URL.
export type AiEditorMode = 'sql' | 'calc'
export const aiEditorHref = (dataset: string, mode: AiEditorMode): string => {
  if (!/^[1-9][0-9]{0,18}$/.test(dataset) || !['sql', 'calc'].includes(mode))
    throw new Error('invalid AI editor target')
  return '#/dataset-form?id=' + encodeURIComponent(dataset) + '&aiMode=' + mode
}
export const aiEditorMode = (
  mode: unknown,
  requestedId: unknown,
  loadedId: unknown,
  embedded: boolean
): AiEditorMode | '' =>
  !embedded &&
  typeof requestedId === 'string' &&
  /^[1-9][0-9]{0,18}$/.test(requestedId) &&
  requestedId === String(loadedId) &&
  (mode === 'sql' || mode === 'calc')
    ? mode
    : ''

type SqlNode = {
  id: string
  type: string
  tableName: string
  isShadow?: boolean
  children?: SqlNode[]
}
export function sqlEditorNodes<T extends SqlNode>(roots: T[]): T[] {
  const result: T[] = []
  const stack = [...roots].reverse()
  const seen = new Set<string>()
  while (stack.length && seen.size < 200) {
    const node = stack.pop()!
    if (!node || !node.id || seen.has(node.id) || node.isShadow) continue
    seen.add(node.id)
    if (node.type === 'sql') result.push(node)
    stack.push(...((node.children ?? []) as T[]).slice().reverse())
  }
  return result
}
