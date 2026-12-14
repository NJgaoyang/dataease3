// Route permission rebuilding can replace the params object with an equivalent
// one. Compare normalized keys, preserving ordered array values and exact IDs.
export const stablePreviewParams = (params: Record<string, unknown>) =>
  JSON.stringify(
    Object.keys(params)
      .sort()
      .map(key => [key, params[key]])
  )
