// Opt-in local diagnostics. No SQL, data rows, tokens or telemetry upload.
const enabled = () => {
  try {
    return sessionStorage.getItem('de.chart.performance') === '1'
  } catch {
    return false
  }
}
export const chartClock = () => (enabled() ? performance.now() : -1)

export const recordChartTiming = (stage: string, id: unknown, started: number) => {
  if (started < 0 || !enabled()) return
  try {
    const name = 'de-chart:' + stage + ':' + String(id)
    performance.measure(name, { start: started, end: performance.now() })
    const entries = performance
      .getEntriesByType('measure')
      .filter(entry => entry.name.startsWith('de-chart:'))
    if (entries.length > 200) performance.clearMeasures(entries[0].name)
  } catch {
    // Diagnostics must not affect chart rendering.
  }
}

export const recordChartPaint = (id: unknown, started: number, current: () => boolean) => {
  if (started < 0 || !enabled() || typeof requestAnimationFrame !== 'function') return
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      if (current()) recordChartTiming('query-to-next-paint', id, started)
    })
  })
}
