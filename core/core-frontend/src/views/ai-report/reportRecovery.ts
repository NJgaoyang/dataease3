// Transport failure is not a confirmed model failure. Only repeat a frozen operation with
// its original server idempotency key; never retry a new model execution implicitly.
export const uncertainReportResponse = (error: unknown): boolean => {
  if (!error || typeof error !== 'object') return false
  const e = error as {
    response?: { status?: number }
    transportCode?: string
    code?: string | number
    messageKey?: string
  }
  if (!e.response)
    return ['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT', 'ECONNRESET'].includes(
      String(e.transportCode ?? e.code)
    )
  if (e.messageKey) return e.messageKey === 'i18n_ai_execution_route_unavailable'
  return [502, 503, 504].includes(e.response.status ?? 0)
}
export async function replayReportOperation<T>(
  operation: () => Promise<T>,
  current: () => boolean,
  wait: (ms: number) => Promise<unknown> = ms => new Promise(resolve => setTimeout(resolve, ms))
): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    if (!current()) throw new Error('scope changed')
    try {
      return await operation()
    } catch (error) {
      if (attempt >= 2 || !current() || !uncertainReportResponse(error)) throw error
      await wait(attempt === 0 ? 200 : 800)
    }
  }
}
