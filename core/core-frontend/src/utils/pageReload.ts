// Only fixed cause codes are recorded, never URLs, credentials or report data.
export const reloadReasons = [
  'policy-generation',
  'report-publication',
  'publication-recovery',
  'share-authorization',
  'session-refresh-rejected',
  'locale-change',
  'report-timer',
  'preview-route-change',
  'preview-history-change'
] as const

export type ReloadReason = (typeof reloadReasons)[number]

export const reloadPage = (reason: ReloadReason) => {
  try {
    window.sessionStorage.setItem(
      'de-pending-auto-reload',
      JSON.stringify({ reason, at: Date.now() })
    )
  } catch {
    // Storage may be disabled. It must not prevent security recovery.
  }
  window.location.reload()
}
