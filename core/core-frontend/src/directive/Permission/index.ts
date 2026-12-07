import { shallowRef, watchEffect, type DirectiveBinding, type ObjectDirective } from 'vue'
import { interactiveStoreWithOut } from '@/store/modules/interactive'

const interactiveStore = interactiveStoreWithOut()
const flagArray = ['panel', 'screen', 'dataset', 'datasource']
const instances = new WeakMap<HTMLElement, { update: (value: unknown) => void; stop: () => void }>()

export const allowsPermission = (value: unknown, data): boolean =>
  Array.isArray(value) &&
  value.length > 0 &&
  value.every(flag => {
    const index = flagArray.indexOf(flag)
    const item = index < 0 ? undefined : data[index]
    return !!item?.menuAuth && !!item?.anyManage
  })

export const checkPermission: ObjectDirective<HTMLElement> = {
  mounted(el, binding: DirectiveBinding) {
    const value = shallowRef(binding.value)
    let original: { display: string; priority: string } | undefined
    const restore = () => {
      if (!original) return
      el.style.setProperty('display', original.display, original.priority)
      original = undefined
    }
    const stop = watchEffect(() => {
      if (allowsPermission(value.value, interactiveStore.getData)) {
        restore()
      } else {
        original ||= {
          display: el.style.getPropertyValue('display'),
          priority: el.style.getPropertyPriority('display')
        }
        el.style.setProperty('display', 'none', 'important')
      }
    })
    instances.set(el, {
      update: next => {
        value.value = next
      },
      stop: () => {
        stop()
        restore()
      }
    })
  },
  updated(el, binding) {
    instances.get(el)?.update(binding.value)
  },
  unmounted(el) {
    instances.get(el)?.stop()
    instances.delete(el)
  }
}
