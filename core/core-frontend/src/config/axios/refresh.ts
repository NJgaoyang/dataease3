import { useCache } from '@/hooks/web/useCache'
import { refreshApi } from '@/api/login'
import { onPolicyTokenRotated } from './policyRuntime'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useRequestStoreWithOut } from '@/store/modules/request'
import { captureAuthScope } from '@/utils/authSessionScope'

import { isLink } from '@/utils/utils'
const { wsCache } = useCache()
const userStore = useUserStoreWithOut()
const requestStore = useRequestStoreWithOut()
const refreshUrl = '/login/refresh'

// Refresh near actual expiry, not every 90 seconds. Rotation invalidates
// the previous session and must not interrupt in-flight chart queries.
const expConstants = 60000

const isExpired = () => {
  const exp = Number(wsCache.get('user.exp'))
  return Number.isFinite(exp) && exp > 0 && exp - Date.now() < expConstants
}

const takeCachedRequests = () => {
  const requests = [...requestStore.getRequestList]
  requestStore.cleanCacheRequest()
  activeRefresh = undefined
  return requests
}

const delayExecute = (token: string) => {
  takeCachedRequests().forEach(request => request.resolve(token))
}

const rejectCachedRequests = (error: unknown) => {
  takeCachedRequests().forEach(request => request.reject(error))
}

// The request queue belongs to this tab. A shared storage lock cannot release another tab's queue.
let activeRefresh:
  | { token: string; uid: unknown; oid: unknown; isCurrent: () => boolean }
  | undefined
const isRefreshOwner = (flight: NonNullable<typeof activeRefresh>) =>
  flight.isCurrent() &&
  wsCache.get('user.token') === flight.token &&
  wsCache.get('user.uid') === flight.uid &&
  wsCache.get('user.oid') === flight.oid
const obsoleteSession = () => new Error('Authentication session changed during refresh')

export const configHandler = config => {
  // Reject the previous session's queue before accepting any new work.
  if (activeRefresh && !isRefreshOwner(activeRefresh)) rejectCachedRequests(obsoleteSession())
  const desktop = wsCache.get('app.desktop')
  if (desktop) {
    return config
  }
  if (isLink()) {
    return config
  }
  // Anonymous bootstrap requests must not carry a stale login token or join its refresh queue.
  const publicPath = (config.url || '').split('?')[0].replace(/^\/+/, '')
  const publicRequest = [
    'login/localLogin',
    'dekey',
    'model',
    'xpackModel',
    'community/capabilities',
    'community/password-policy',
    'sysParameter/ui',
    'sysParameter/defaultLogin',
    'sysParameter/defaultSettings',
    'sysParameter/requestTimeOut',
    'sysParameter/i18nOptions',
    'typeface/listFont',
    'typeface/defaultFont',
    'perSetting/hmac/info',
    'perSetting/hmac/exchange'
  ].includes(publicPath)
  if (publicRequest) {
    return config
  }
  // Do not replace the dialog's explicitly supplied restricted credential with a cached user.
  if (publicPath === 'login/modifyInvalidPwd' && config.headers['X-DE-TOKEN']) {
    return config
  }
  if (wsCache.get('user.token')) {
    config.headers['X-DE-TOKEN'] = wsCache.get('user.token')
    const expired = isExpired()
    // Restricted first-login/MFA tokens cannot use the ordinary refresh endpoint.
    const restrictedFlow = /^\/?(?:login\/modifyInvalidPwd|mfa\/|logout(?:$|\?))/.test(
      config.url || ''
    )
    if (expired && !restrictedFlow && !config.url.includes(refreshUrl)) {
      const retry = new Promise<typeof config>((resolve, reject) => {
        requestStore.addCacheRequest({
          resolve: token => {
            config.headers['X-DE-TOKEN'] = token
            resolve(config)
          },
          reject
        })
      })
      if (!activeRefresh) {
        const flight = {
          token: wsCache.get('user.token'),
          uid: wsCache.get('user.uid'),
          oid: wsCache.get('user.oid'),
          isCurrent: captureAuthScope()
        }
        activeRefresh = flight
        refreshApi(Date.now())
          .then(res => {
            // A delayed refresh cannot restore a logged-out session or replace a new login.
            if (activeRefresh !== flight) return
            if (!isRefreshOwner(flight)) {
              rejectCachedRequests(obsoleteSession())
              return
            }
            const expiresAt = Number(res?.data?.exp)
            if (
              typeof res?.data?.token === 'string' &&
              res.data.token.trim() &&
              Number.isFinite(expiresAt) &&
              expiresAt > Date.now()
            ) {
              userStore.setToken(res.data.token, true)
              onPolicyTokenRotated(flight.token, res.data.token)
              userStore.setExp(res.data.exp)
              userStore.setTime(Date.now())
              config.headers['X-DE-TOKEN'] = res.data.token
              delayExecute(res.data.token)
            } else {
              rejectCachedRequests(new Error('Refresh response has invalid credentials or expiry'))
            }
          })
          .catch(error => {
            // A failure from a superseded flight must not reject the new session's queue.
            if (activeRefresh === flight) rejectCachedRequests(error)
          })
      }
      return retry
    } else {
      return config
    }
  }
  return config
}
