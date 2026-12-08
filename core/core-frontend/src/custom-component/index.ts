import type { App } from 'vue'
import CircleShape from './circle-shape/Component.vue'
import { defineAsyncComponent } from 'vue'

export const setupCustomComponent = (app: App) => {
  app.component('circle-shape', CircleShape)
  app.component(
    'circle-shape-attr',
    defineAsyncComponent(() => import('./circle-shape/Attr.vue'))
  )
}
