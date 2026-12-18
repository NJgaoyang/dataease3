import { useCache } from '@/hooks/web/useCache'
import { reportCheckpoints } from './reportRecovery'

export const pendingReport = reportCheckpoints(() => {
  const { wsCache } = useCache()
  const uid = wsCache.get('user.uid')
  const oid = wsCache.get('user.oid')
  return uid && oid ? JSON.stringify([String(uid), String(oid)]) : ''
})
