import type {
  AiReportCombinationDefinition,
  AiReportCombinationResult,
  AiReportComparisonField,
  AiReportEditorPatch
} from '@/api/aiConversation'

export interface CombinationComponent {
  id: string
  component: string
  name: string
  label: string
  propValue: AiReportCombinationDefinition
  isLock?: boolean
  isShow?: boolean
}

export function editableCombinations(components: CombinationComponent[]) {
  return components.filter(
    item =>
      item.component === 'AiCombination' &&
      !item.isLock &&
      item.isShow !== false &&
      /^[1-9][0-9]{0,18}$/.test(String(item.id)) &&
      components.filter(other => String(item.id) === String(other.id)).length === 1 &&
      Array.isArray(item.propValue?.operands) &&
      item.propValue.operands.length >= 2 &&
      item.propValue.operands.length <= 4
  )
}

export function combinationSignature(item: CombinationComponent) {
  return JSON.stringify([item.name, item.label, item.propValue])
}

// Only update the definition that was actually selected. Geometry, ID, dependencies and the
// native chart inventory stay untouched. The caller records one ordinary undo snapshot.
export function applyCombinationEdit(
  components: CombinationComponent[],
  id: string,
  before: string,
  patch: AiReportEditorPatch
) {
  const target = editableCombinations(components).find(item => String(item.id) === id)
  const updates = JSON.parse(patch.componentData)
  if (
    !target ||
    combinationSignature(target) !== before ||
    patch.replaceId ||
    Object.keys(patch.canvasViewInfo).length ||
    !Array.isArray(updates) ||
    updates.length !== 1 ||
    updates[0]?.component !== 'AiCombination' ||
    !updates[0].name?.trim() ||
    !Array.isArray(updates[0].propValue?.operands) ||
    updates[0].propValue.operands.length < 2 ||
    updates[0].propValue.operands.length > 4 ||
    !updates[0].propValue.comparable ||
    !updates[0].propValue.formula ||
    Object.keys(updates[0].propValue).some(
      key => !['operands', 'grouped', 'comparable', 'formula'].includes(key)
    )
  )
    throw new Error('stale combination')
  target.name = updates[0].name
  target.label = updates[0].name
  target.propValue = updates[0].propValue
}

export function commonWindow(result: AiReportCombinationResult) {
  const first = result.operands[0].operand
  return result.operands.every(
    ({ operand }) =>
      !!operand.dateField === !!first.dateField &&
      operand.from === first.from &&
      operand.until === first.until
  )
}

// Never guess a mapping by name. IDs are reusable only inside the exact same dataset.
export function nativeMapping(
  result: AiReportCombinationResult,
  target: string,
  fields: AiReportComparisonField[]
) {
  const physical = new Set(fields.filter(field => !field.calculated).map(field => field.id))
  const fromTarget = result.operands.every(item => item.operand.datasetId === target)
  const shared = (ids: (string | undefined)[]) => {
    const id = ids[0]
    return fromTarget && id && physical.has(id) && ids.every(value => value === id) ? id : ''
  }
  return {
    fieldIds: result.operands.map(({ operand }) =>
      operand.datasetId === target && physical.has(operand.fieldId) ? operand.fieldId : ''
    ),
    groupField: shared(result.operands.map(item => item.key)),
    dateField: shared(result.operands.map(item => item.operand.dateField))
  }
}
