type StartupReason = 'timeout' | 'network' | 'resource' | 'permission' | 'navigation' | 'startup'

interface StartupRecovery {
  fail(reason: StartupReason, force?: boolean): void
  ready(): void
  isReady(): boolean
}

const recovery = () =>
  (window as Window & { __deStartupRecovery?: StartupRecovery }).__deStartupRecovery

export const startupFailed = (reason: StartupReason, force = false) => {
  recovery()?.fail(reason, force)
}

export const startupReady = () => recovery()?.ready()
export const startupIsReady = () => recovery()?.isReady() === true

// Retry reads only, never writes or ticket exchanges. Each attempt must verify
// the same live session before and after the delay.
export const retryStartupRead = async <T>(
  read: () => Promise<T>,
  isCurrent: () => boolean,
  retryable: (error: unknown) => boolean = isStartupRetryable
): Promise<T> => {
  for (let attempt = 0; ; attempt++) {
    if (!isCurrent()) throw new Error('Obsolete startup')
    try {
      const result = await read()
      if (!isCurrent()) throw new Error('Obsolete startup')
      return result
    } catch (error) {
      if (attempt >= 2 || !isCurrent() || !retryable(error)) throw error
      await new Promise(resolve => setTimeout(resolve, attempt === 0 ? 250 : 750))
    }
  }
}

export const isStartupRetryable = (error: unknown) => {
  const failure = error as
    | {
        httpStatus?: number
        category?: string
        transportCode?: string
        code?: string | number
      }
    | undefined
  if (
    !failure ||
    failure.httpStatus === 401 ||
    failure.httpStatus === 403 ||
    failure.category === 'UNAUTHENTICATED' ||
    failure.category === 'FORBIDDEN'
  )
    return false
  if (failure.httpStatus === 409 && String(failure.code) === '50005') return true
  if ([502, 503, 504].includes(failure.httpStatus ?? 0)) return true
  return ['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT'].includes(
    failure.transportCode || String(failure.code || '')
  )
}

// Only non-security presentation settings may fall back; never use this for
// capabilities, permissions, identity, route records or resource trees.
export const optionalStartupConfig = async <T, F>(
  read: () => Promise<T>,
  fallback: F
): Promise<T | F> => {
  try {
    return await read()
  } catch (error) {
    const failure = error as
      | { httpStatus?: number; category?: string; transportCode?: string; code?: string }
      | undefined
    if (
      failure?.httpStatus === 401 ||
      failure?.httpStatus === 403 ||
      failure?.category === 'UNAUTHENTICATED' ||
      failure?.category === 'FORBIDDEN' ||
      failure?.transportCode === 'ERR_CANCELED' ||
      failure?.code === 'ERR_CANCELED'
    )
      throw error
    console.warn('[DataEase startup] optional configuration unavailable')
    return fallback
  }
}
