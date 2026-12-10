// Old database menu records may survive an upgrade. Never mount a retired
// feature merely because a legacy route is still present in the menu response.
export const isRetiredMenuComponent = (component?: string | null): boolean =>
  typeof component === 'string' &&
  /^\/?menu\/(?:system\/(?:report|sync)|setting\/plugin|data\/(?:data-filling|spreadsheet)|spreadsheet)(?:\/|$)/.test(
    component
  )
