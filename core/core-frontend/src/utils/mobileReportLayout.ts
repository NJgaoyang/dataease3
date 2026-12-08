// Tablet detection is scoped to the report viewer; do not change global isMobile(),
// which is also used by PC editing, shared links and embedded components.
export interface ReportDevice {
  userAgent: string
  platform?: string
  maxTouchPoints?: number
}

export const isReportTablet = (device: ReportDevice = navigator): boolean => {
  const ua = device.userAgent
  return (
    /iPad|Silk|Galaxy Tab|MatePad|Lenovo Tab|Xiaomi Pad|OnePlus Pad|PlayBook|tablet|\bSM-T\d/i.test(
      ua
    ) ||
    (/Macintosh/i.test(ua) && (device.maxTouchPoints || 0) > 1) ||
    (/Android/i.test(ua) && !/Mobile|Phone/i.test(ua))
  )
}

export const useDesktopReportLayout = (
  device: ReportDevice = navigator,
  width: number = window.innerWidth
): boolean => {
  if (isReportTablet(device)) return true
  // A phone remains on its mobile canvas even in landscape.
  if (/iPhone|iPod|Android|Mobile|Phone/i.test(device.userAgent)) return false
  // Explicitly opened viewer on a wide unknown/desktop device: use the available space.
  return width >= 768
}

export const isTabletReportEntry = (path: string, device: ReportDevice = navigator) =>
  isReportTablet(device) && ['/', '/login', '/workbranch/index'].includes(path)

export const isMobileReportPreview = () =>
  typeof window !== 'undefined' &&
  window.location?.pathname?.endsWith('/mobile.html') &&
  /^#\/panel\/mobile(?:\?|$)/.test(window.location?.hash || '')
