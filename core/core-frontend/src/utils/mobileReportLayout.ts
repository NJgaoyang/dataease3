// Match the CSS grid breakpoint. Only the available CSS viewport width selects
// the published canvas; device names, orientation and physical pixels do not.
export const REPORT_LAYOUT_BREAKPOINT = 768

export const useDesktopReportLayout = (width: number = window.innerWidth): boolean =>
  width >= REPORT_LAYOUT_BREAKPOINT

export const isResponsiveReportEntry = (path: string) =>
  ['/', '/login', '/workbranch/index'].includes(path)

// Listen only for transitions across the breakpoint, not each resize event.
// The existing canvas resize detector handles resizing within the same mode.
export const observeReportLayout = (
  onChange: (desktop: boolean) => void,
  viewport: Pick<Window, 'innerWidth' | 'addEventListener' | 'removeEventListener'> = window
) => {
  let previous = useDesktopReportLayout(viewport.innerWidth)
  const resize = () => {
    const next = useDesktopReportLayout(viewport.innerWidth)
    if (next === previous) return
    previous = next
    onChange(next)
  }
  viewport.addEventListener('resize', resize)
  return () => viewport.removeEventListener('resize', resize)
}

export const isMobileReportPreview = () =>
  typeof window !== 'undefined' &&
  window.location?.pathname?.endsWith('/mobile.html') &&
  /^#\/panel\/mobile(?:\?|$)/.test(window.location?.hash || '')
