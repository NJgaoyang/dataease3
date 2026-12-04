import { useCache } from '@/hooks/web/useCache'
import { flushCanvasDraft, hasPendingCanvasDraft } from '@/utils/canvasDraftCache'

// Called before involuntary authentication navigation, or explicit security
// recovery. Do not reload if IndexedDB cannot persist the pending draft.
export const preserveEditorDraft = async (): Promise<boolean> => {
  try {
    const { wsCache } = useCache()
    const identity = [wsCache.get('user.uid'), wsCache.get('user.oid'), wsCache.get('user.token')]
    const { snapshotStoreWithOut } = await import('@/store/modules/data-visualization/snapshot')
    const current = [wsCache.get('user.uid'), wsCache.get('user.oid'), wsCache.get('user.token')]
    if (identity.some((value, index) => value !== current[index])) return false
    const snapshot = snapshotStoreWithOut()
    snapshot.snapshotCatchToStore()
    await flushCanvasDraft()
    return (
      !hasPendingCanvasDraft() &&
      identity[0] === wsCache.get('user.uid') &&
      identity[1] === wsCache.get('user.oid')
    )
  } catch {
    return false
  }
}
