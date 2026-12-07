import { clearConfigRequestCaches } from '@/utils/configRequestCache'
import { clearResourceImages } from '@/utils/resourceImageCache'
import { useCache } from '@/hooks/web/useCache'
import { invalidateAuthSession } from '@/utils/authSessionScope'
const { wsCache } = useCache()
export const clearCache = () => {
  invalidateAuthSession()
  window.dispatchEvent(new Event('de-permission-invalidated'))
  clearConfigRequestCaches()
  const keys = [
    'DataEaseKey',
    'TreeSort-backend',
    'app.desktop',
    'de-global-refresh',
    'open-backend',
    'panel-weight',
    'screen-weight',
    'user.exp',
    'user.language',
    'user.name',
    'user.oid',
    'user.time',
    'user.token',
    'user.uid',
    'user.systemAdmin',
    'user.orgAdmin',
    'user.proxyInfo'
  ]
  clearResourceImages()
  keys.forEach(key => {
    wsCache.delete(key)
  })
}
