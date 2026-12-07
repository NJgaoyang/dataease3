// Copy only identifiers in known query binding structures. Dataset/field IDs,
// filter values and labels deliberately stay in their original namespace.
type CopyIdMap = Record<string, string>

export function remapCopiedQueryReferences(component: any, ids: CopyIdMap) {
  const mapped = (id: any) =>
    id != null && Object.prototype.hasOwnProperty.call(ids, String(id)) ? ids[String(id)] : id
  const keys = [
    'checkedFieldsMap',
    'checkedFieldsMapArr',
    'checkedFieldsMapStart',
    'checkedFieldsMapEnd',
    'checkedFieldsMapArrNum',
    'checkedFieldsMapStartNum',
    'checkedFieldsMapEndNum',
    'parametersArr'
  ]
  if (!component) return
  if (component.component === 'VQuery' || component.innerType === 'VQuery') {
    if (Array.isArray(component.propValue)) {
      component.propValue.forEach(condition => {
        if (!condition || typeof condition !== 'object') return
        if (condition.id != null) condition.id = mapped(condition.id)
        if (Array.isArray(condition.checkedFields)) {
          condition.checkedFields = condition.checkedFields.map(mapped)
        }
        keys.forEach(key => {
          const bindings = condition[key]
          if (!bindings || typeof bindings !== 'object' || Array.isArray(bindings)) return
          condition[key] = Object.fromEntries(
            Object.entries(bindings).map(([id, value]) => [mapped(id), value])
          )
        })
        const remapField = field => {
          if (field && typeof field === 'object' && field.chartId != null) {
            field.chartId = mapped(field.chartId)
          }
        }
        remapField(condition.field)
        if (Array.isArray(condition.dataset?.fields)) condition.dataset.fields.forEach(remapField)
        if (Array.isArray(condition.treeFieldList)) condition.treeFieldList.forEach(remapField)
      })
    }
    if (Array.isArray(component.cascade)) {
      component.cascade.forEach(group => {
        if (!Array.isArray(group)) return
        group.forEach(item => {
          if (typeof item?.datasetId !== 'string') return
          const parts = item.datasetId.split('--')
          if (parts.length === 3) {
            parts[1] = String(mapped(parts[1]))
            item.datasetId = parts.join('--')
          }
        })
      })
    }
  }
  if (component.component === 'Group' && Array.isArray(component.propValue)) {
    component.propValue.forEach(child => remapCopiedQueryReferences(child, ids))
  }
  if (['DeTabs', 'DeScreen'].includes(component.component) && Array.isArray(component.propValue)) {
    component.propValue.forEach(tab => {
      if (Array.isArray(tab?.componentData)) {
        tab.componentData.forEach(child => remapCopiedQueryReferences(child, ids))
      }
    })
  }
}
