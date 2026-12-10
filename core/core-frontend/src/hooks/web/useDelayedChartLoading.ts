import { onBeforeUnmount, ref, watch, type Ref } from 'vue'

// The original loading ref remains the request lock and export completion state.
export const useDelayedChartLoading = (busy: Ref<boolean>, delay = 150) => {
  const visible = ref(false)
  let timer: ReturnType<typeof setTimeout> | undefined
  const clear = () => {
    clearTimeout(timer)
    timer = undefined
    visible.value = false
  }
  watch(
    busy,
    value => {
      clear()
      if (value) {
        timer = setTimeout(() => {
          if (busy.value) visible.value = true
        }, delay)
      }
    },
    { flush: 'sync' }
  )
  onBeforeUnmount(clear)
  return visible
}
