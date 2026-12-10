// Only accept a server-returned local SPA route; never navigate to a supplied origin.
export const externalLoginDestination = (value: unknown, mobile: boolean, miniProgram = false) => {
  const fallback = mobile ? '/index' : '/workbranch/index'
  if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//')) return fallback
  if (
    value.includes('\\') ||
    value.includes('#') ||
    Array.from(value).some(c => c.charCodeAt(0) < 32 || c.charCodeAt(0) === 127)
  )
    return fallback
  const path = value.split('?')[0]
  if (path.includes('%') || ['/authorization', '/login', '/admin-login'].includes(path))
    return fallback
  if (mobile && miniProgram && !['/index', '/panel/mobile'].includes(path)) return fallback
  if (mobile && !['/index', '/preview', '/panel', '/panel/mobile'].includes(path)) return fallback
  return value
}

export const externalLoginData = (result: any, ok: boolean, now: number) => {
  const data = result?.data
  if (
    !ok ||
    result?.code !== 0 ||
    typeof data?.token !== 'string' ||
    !data.token ||
    typeof data.exp !== 'number' ||
    !Number.isFinite(data.exp) ||
    data.exp <= now
  )
    throw new Error('invalid login')
  return data as { token: string; exp: number; redirectUrl?: string }
}
