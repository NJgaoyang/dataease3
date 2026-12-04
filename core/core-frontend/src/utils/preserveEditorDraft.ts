import { flushCanvasDraft, hasPendingCanvasDraft } from '@/utils/canvasDraftCache'

// Called before involuntary authentication navigation, or explicit security
// recovery. Do not reload if IndexedDB cannot persist the pending draft.
export const preserveEditorDraft = async (): Promise<boolean> => {
  try {
    const { snapshotStoreWithOut } = await import('@/store/modules/data-visualization/snapshot')
    const snapshot = snapshotStoreWithOut()
    snapshot.snapshotCatchToStore()
    await flushCanvasDraft()
    return !hasPendingCanvasDraft()
  } catch {
    return false
  }
}
