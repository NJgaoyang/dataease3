import { hasNativeReportPage } from './miniProgramNavigation'

type Runtime = typeof import('@/views/mobile/panel/mobileReportRuntime')
let runtime: Promise<Runtime> | undefined

export const loadMobileReportRuntime = () => {
  if (!runtime) {
    runtime = import('@/views/mobile/panel/mobileReportRuntime').catch(error => {
      runtime = undefined
      throw error
    })
  }
  return runtime
}

// Only warm shared code. Do not mount the canvas or request data for any report.
export const scheduleMobileReportWarmup = (canLoad: () => boolean) => {
  if (runtime || document.hidden || hasNativeReportPage()) return
  const warm = () => {
    const { connection } = navigator as Navigator & {
      connection?: { saveData?: boolean; effectiveType?: string }
    }
    if (
      document.hidden ||
      navigator.onLine === false ||
      connection?.saveData ||
      ['slow-2g', '2g', '3g'].includes(connection?.effectiveType) ||
      !canLoad()
    )
      return
    void loadMobileReportRuntime().catch(() => {
      // A speculative failure must not interrupt the list. Opening will retry.
    })
  }
  if (window.requestIdleCallback && window.cancelIdleCallback) {
    const id = window.requestIdleCallback(warm)
    return () => window.cancelIdleCallback(id)
  }
  const timer = window.setTimeout(warm, 500)
  return () => window.clearTimeout(timer)
}

// One navigation only, never persisted in router history, URLs or storage.
let opening: { id: string; start: number } | undefined
export const markReportClick = (id: string) => {
  const click = { id, start: performance.now() }
  opening = click
  return () => {
    if (opening === click) opening = undefined
  }
}

export const takeReportClick = (id: unknown) => {
  if (!opening || opening.id !== id) return
  const { start } = opening
  opening = undefined
  return start
}
