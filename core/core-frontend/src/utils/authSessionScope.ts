import { useCache } from '@/hooks/web/useCache'

const { wsCache } = useCache()
let generation = 0
let observedToken: unknown

const synchronize = () => {
  const token = wsCache.get('user.token')
  if (token !== observedToken) {
    observedToken = token
    generation++
  }
}

// Only the owned refresh flight may preserve the current session generation.
export const updateAuthSessionToken = (previous: unknown, next: unknown, rotation: boolean) => {
  if (!rotation || observedToken !== previous) generation++
  observedToken = next
}

export const invalidateAuthSession = () => {
  generation++
  observedToken = undefined
}

// Explicit identity writes also invalidate A -> B -> A transitions between callbacks.
export const updateAuthSessionIdentity = (previous: unknown, next: unknown) => {
  if (previous !== next) invalidateAuthSession()
}

export const captureAuthScope = () => {
  synchronize()
  const epoch = generation
  const uid = wsCache.get('user.uid')
  const oid = wsCache.get('user.oid')
  return () => {
    synchronize()
    return (
      epoch === generation && uid === wsCache.get('user.uid') && oid === wsCache.get('user.oid')
    )
  }
}
