// Serialize operations that mutate one renderer. A failed operation must not
// poison later renders. Callers still own generation and unmount checks.
export const createSerialRenderQueue = () => {
  let tail = Promise.resolve()
  const run = <T>(operation: () => Promise<T>): Promise<T> => {
    const result = tail.then(operation)
    tail = result.then(
      () => undefined,
      () => undefined
    )
    return result
  }
  return { run }
}
