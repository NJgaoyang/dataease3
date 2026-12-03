<template>
  <MfaStep v-if="showMfa" :mfa-data="mfaData" @close="closeMfa" />
</template>

<script lang="ts" setup>
import { ref } from 'vue'
import MfaStep from './MfaStep.vue'
import type { MfaData } from '@/api/login'
import { logoutApi } from '@/api/login'
import { useUserStoreWithOut } from '@/store/modules/user'

const userStore = useUserStoreWithOut()
const showMfa = ref(false)
const mfaData = ref<MfaData>({ enabled: false, ready: false, uid: '', origin: 0 })
const closeMfa = async () => {
  showMfa.value = false
  try {
    if (userStore.getToken) await logoutApi()
  } catch {
    // The pending token must be cleared even if logout fails.
  } finally {
    userStore.clear()
    userStore.$reset()
  }
}
const toMfa = (mfa: MfaData) => {
  mfaData.value = { ...mfa, origin: 0 }
  showMfa.value = true
}
defineExpose({ toMfa })
</script>
