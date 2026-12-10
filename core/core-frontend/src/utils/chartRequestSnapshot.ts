// Only the parent renderer can mark its detached, generation-owned request.
const owned = new WeakSet<object>()
export const markChartRequestSnapshot = <T extends object>(value: T): T => {
  owned.add(value)
  return value
}

export const rendererChartRequest = <T extends object>(value: T): T => {
  if (owned.has(value)) return value
  return JSON.parse(JSON.stringify({ ...value, data: undefined })) as T
}

// The API encodes originName and may change xAxis[0].sort. Preserve the
// renderer-owned snapshot without cloning all presentation settings again.
export const copyChartQueryAxes = (query: Record<string, any>, fields: string[]) => {
  for (const key of fields) {
    if (Array.isArray(query[key])) query[key] = query[key].map(field => ({ ...field }))
  }
}
