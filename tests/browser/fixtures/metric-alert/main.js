import { createApp } from 'vue'
import ElementPlus from 'element-plus-secondary'
import 'element-plus-secondary/dist/index.css'
import Alerts from '@/views/pages/metric-alert/index.vue'
createApp(Alerts).use(ElementPlus, { namespace: 'ed' }).mount('#app')
