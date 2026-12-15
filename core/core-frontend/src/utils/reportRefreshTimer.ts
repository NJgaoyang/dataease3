import { reloadPage } from './pageReload'

// Each loaded report owns its own timeout. A superseded async load may not
// schedule a timeout, even when its response completes after a newer load.
export const createReportRefreshTimer = () => {
  let generation = 0
  let disposed = false
  let timer: ReturnType<typeof setTimeout> | undefined

  const cancel = () => {
    generation++
    if (timer !== undefined) clearTimeout(timer)
    timer = undefined
  }

  const begin = () => {
    cancel()
    const owner = generation
    const href = window.location.href
    const current = () => !disposed && generation === owner
    const sameRoute = () => current() && window.location.href === href
    return {
      current,
      schedule(enabled: boolean, amount: unknown, unit: string) {
        if (!sameRoute()) return
        if (timer !== undefined) clearTimeout(timer)
        timer = undefined
        const delay = Number(amount) * (unit === 'minute' ? 60 : 1) * 1000
        if (!enabled || !Number.isFinite(delay) || delay <= 0 || delay > 2147483647) return
        const handle = setTimeout(() => {
          if (timer !== handle) return
          timer = undefined
          if (sameRoute()) reloadPage('report-timer')
        }, delay)
        timer = handle
      }
    }
  }

  return {
    begin,
    dispose() {
      disposed = true
      cancel()
    }
  }
}
