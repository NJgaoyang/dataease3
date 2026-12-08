import { useCache } from '@/hooks/web/useCache'
import { useEmbedded } from '@/store/modules/embedded'
import { useLinkStoreWithOut } from '@/store/modules/link'
import { captureAuthScope } from '@/utils/authSessionScope'
import { CanceledError } from 'axios'

const clearers = new Set<() => void>()
let sessionEpoch = 0

const credentialScope = () => {
  const { wsCache } = useCache()
  const embedded = useEmbedded()
  const link = useLinkStoreWithOut()
  return JSON.stringify([
    wsCache.get('user.proxyInfo'),
    embedded.baseUrl,
    embedded.token,
    link.getLinkToken
  ])
}


// 与请求拦截器使用的身份保持一致；凭据仅用于内存比较，不写入持久化缓存。
const getScope = () => {
  const { wsCache } = useCache()
  const embedded = useEmbedded()
  const link = useLinkStoreWithOut()
  return JSON.stringify([
    wsCache.get('user.token'),
    wsCache.get('user.uid'),
    wsCache.get('user.oid'),
    wsCache.get('user.proxyInfo'),
    wsCache.get('user.language'),
    wsCache.get('app.desktop'),
    embedded.baseUrl,
    embedded.token,
    link.getLinkToken
  ])
}

export const clearConfigRequestCaches = () => {
  sessionEpoch++
  clearers.forEach(clear => clear())
}

export const createConfigRequestCache = <T>(load: () => Promise<T>) => {
  let current:
    | {
        scope: string
        promise: Promise<T>
        refresh: boolean
        pending: boolean
        isCurrent: () => boolean
      }
    | undefined
  const clear = () => {
    current = undefined
  }
  clearers.add(clear)
  const get = (force = false): Promise<T> => {
    const scope = getScope()
    if (
      force &&
      current?.scope === scope &&
      current.isCurrent() &&
      current.refresh &&
      current.pending
    ) {
      return current.promise
    }
    if (force) clear()
    if (current?.scope === scope && current.isCurrent()) return current.promise
    const authCurrent = captureAuthScope()
    const credentials = credentialScope()
    const epoch = sessionEpoch
    const isCurrent = () =>
      epoch === sessionEpoch && authCurrent() && credentials === credentialScope()
    const obsolete = () => new CanceledError('Obsolete configuration request')
    const entry = {
      scope,
      promise: undefined as Promise<T>,
      refresh: force,
      pending: true,
      isCurrent
    }
    current = entry
    entry.promise = Promise.resolve()
      .then(() => {
        if (!isCurrent()) throw obsolete()
        return load()
      })
      .then(
        value => {
          entry.pending = false
          // A caller from a revoked session must never receive a new session's configuration.
          // Only a refresh in the same live identity may join the replacement request.
          if (!isCurrent()) throw obsolete()
          if (current !== entry || getScope() !== scope) return get()
          return value
        },
        error => {
          entry.pending = false
          if (!isCurrent()) throw obsolete()
          if (current !== entry || getScope() !== scope) return get()
          clear()
          throw error
        }
      )
    return entry.promise
  }
  return { get, clear }
}
