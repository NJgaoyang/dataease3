import { getPolicyService } from '@/config/axios/policyService'

export const readPermissionRevision = async () => {
  const service = await getPolicyService()
  const result = await service<{ data: { broad: string } }, { data: { broad: string } }>({
    url: '/community/query-policy/scoped-revision',
    method: 'post',
    data: [],
    headers: { 'X-DE-Canvas-Policy-Protocol': '2' },
    timeout: 8000,
    handleErrorLocally: true
  })
  const broad = result.data?.broad
  if (typeof broad !== 'string' || !/^(0|[1-9][0-9]*)$/.test(broad))
    throw new Error('Invalid permission revision')
  return broad
}

export interface BootstrapUser {
  id: string
  oid: string
  name?: string
  language?: string
  systemAdmin: boolean
  orgAdmin: boolean
}

export interface PermissionBootstrap {
  broad: string
  policyBroad?: string
  security?: string
  deletions?: string
  menus: AppCustomRouteRecordRaw[]
  user: BootstrapUser
}

// Compare the complete authorized route snapshot, not just the broad data
// generation. A report/dataset mutation can change that generation without
// changing any menu. Never reuse a route snapshot across identities or roles.
export const permissionRouteSnapshot = (bootstrap: PermissionBootstrap, isDesktop: boolean) =>
  JSON.stringify([
    isDesktop,
    bootstrap.user.id,
    bootstrap.user.oid,
    bootstrap.user.systemAdmin,
    bootstrap.user.orgAdmin,
    bootstrap.menus.filter(item => !isDesktop || item.name !== 'system')
  ])

// Catalog-only refresh is allowed only when the authenticated server proves
// that neither general permissions nor dataset security changed.
export const isCatalogOnlyRefresh = (
  previous: PermissionBootstrap | undefined,
  next: PermissionBootstrap
) =>
  !!previous &&
  [
    previous.policyBroad,
    previous.security,
    previous.deletions,
    next.policyBroad,
    next.security,
    next.deletions
  ].every(value => typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)) &&
  previous.policyBroad === next.policyBroad &&
  previous.security === next.security &&
  BigInt(next.deletions!) > BigInt(previous.deletions!)

// Older servers may supply only the role flags. Keep the ordinary profile
// request as a compatibility fallback rather than writing incomplete user data.
export const hasBootstrapProfile = (user: BootstrapUser) =>
  typeof user.name === 'string' && typeof user.language === 'string'

export const readPermissionBootstrap = async (): Promise<PermissionBootstrap> => {
  const service = await getPolicyService()
  const result = await service<{ data: PermissionBootstrap }, { data: PermissionBootstrap }>({
    url: '/community/query-policy/bootstrap',
    method: 'get',
    headers: { 'X-DE-Canvas-Policy-Protocol': '2' },
    timeout: 8000,
    handleErrorLocally: true
  })
  const data = result.data
  if (
    typeof data?.broad !== 'string' ||
    !/^(0|[1-9][0-9]*)$/.test(data.broad) ||
    !Array.isArray(data.menus) ||
    typeof data.user?.id !== 'string' ||
    !/^[1-9][0-9]*$/.test(data.user.id) ||
    typeof data.user.oid !== 'string' ||
    !/^[1-9][0-9]*$/.test(data.user.oid) ||
    typeof data.user.systemAdmin !== 'boolean' ||
    typeof data.user.orgAdmin !== 'boolean'
  )
    throw new Error('Invalid permission bootstrap')
  return data
}

// Return the original, coherent permission snapshot only after the profile is
// installed by the caller. Never install a response from an obsolete login.
export const preparePermissionBootstrap = async (
  isCurrent: () => boolean,
  hydrate: (user?: BootstrapUser) => Promise<boolean>,
  initialBootstrap?: PermissionBootstrap
): Promise<PermissionBootstrap | undefined> => {
  if (!isCurrent()) return
  const bootstrap = initialBootstrap ?? (await readPermissionBootstrap())
  if (!isCurrent()) return
  // Initial profile installation intentionally advances the auth generation.
  // hydrate owns the pre-commit check and post-commit identity validation.
  if (!(await hydrate(hasBootstrapProfile(bootstrap.user) ? bootstrap.user : undefined))) return
  return bootstrap
}

// An authenticated bootstrap may deliberately handle HTTP errors locally.
// Only an explicit authentication rejection of the still-current cold session
// may discard its cached credentials. A timeout or a forbidden resource must not.
export const recoverColdPermissionSession = (
  error: unknown,
  isCurrent: () => boolean,
  clear: () => void
): boolean => {
  if (!error || typeof error !== 'object' || !isCurrent()) return false
  const failure = error as { httpStatus?: number; category?: string }
  if (failure.httpStatus !== 401 && failure.category !== 'UNAUTHENTICATED') return false
  clear()
  return true
}
