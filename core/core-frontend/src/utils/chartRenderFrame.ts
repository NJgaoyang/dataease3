type Job = { current: () => boolean; resolve: (ready: boolean) => void }
const pending: Job[] = []
let budget = 2
let scheduled = false
const drain = () => {
  scheduled = false
  budget = 2
  while (pending.length && budget > 0) {
    const job = pending.shift()!
    const ready = job.current()
    if (ready) budget--
    job.resolve(ready)
  }
  if (pending.length || budget < 2) schedule()
}
const schedule = () => {
  if (scheduled) return
  scheduled = true
  // Hidden tabs can throttle animation frames. Keep a bounded timer fallback.
  let fired = false
  const next = () => {
    if (fired) return
    fired = true
    drain()
  }
  if (
    typeof requestAnimationFrame === 'function' &&
    typeof document !== 'undefined' &&
    !document.hidden
  ) {
    requestAnimationFrame(next)
    setTimeout(next, 100)
  } else setTimeout(next, 16)
}
export const chartRenderFrame = (current: () => boolean): Promise<boolean> => {
  if (!current()) return Promise.resolve(false)
  for (let i = pending.length - 1; i >= 0; i--) {
    if (!pending[i].current()) pending.splice(i, 1)[0].resolve(false)
  }
  if (budget > 0 && pending.length === 0) {
    budget--
    schedule()
    return Promise.resolve(true)
  }
  return new Promise(resolve => {
    pending.push({ current, resolve })
    schedule()
  })
}
