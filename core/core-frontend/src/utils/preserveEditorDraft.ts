import { captureAuthScope } from '@/utils/authSessionScope'
import { flushCanvasDraft, hasPendingCanvasDraft } from '@/utils/canvasDraftCache'

// Called before involuntary authentication navigation, or explicit security
// recovery. Do not reload if IndexedDB cannot persist the pending draft.
export const preserveEditorDraft = async (): Promise<boolean> => {
  try {
    const isCurrent = captureAuthScope()
    const { snapshotStoreWithOut } = await import('@/store/modules/data-visualization/snapshot')
    if (!isCurrent()) return false
    const snapshot = snapshotStoreWithOut()
    const pendingChanges = snapshot.snapshotCacheTimes
    if (!snapshot.checkpointDraft()) return false
    await flushCanvasDraft()
    return (
      !hasPendingCanvasDraft() &&
      (snapshot.snapshotCacheTimes === pendingChanges || snapshot.snapshotCacheTimes === 0) &&
      isCurrent()
    )
  } catch {
    return false
  }
}
