<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router_2'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useCache } from '@/hooks/web/useCache'
import { useI18n } from '@/hooks/web/useI18n'
import { cleanPlatformFlag } from '@/utils/utils'
import { externalLoginData, externalLoginDestination } from './external-login'
import {
  configureMiniProgramView,
  isMiniProgramView,
  isMiniProgramLogin
} from '@/utils/miniProgramNavigation'
import { useDesktopReportLayout } from '@/utils/mobileReportLayout'

const route = useRoute()
const user = useUserStoreWithOut()
const { wsCache } = useCache()
const { t } = useI18n()
const failed = ref(false)
const miniProgram = ref(isMiniProgramView())

onMounted(async () => {
  const ticket = route.query.ticket
  // Remove the credential from the address bar before performing any network request.
  window.history.replaceState(null, '', window.location.pathname + '#/authorization')
  if (typeof ticket !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(ticket)) {
    failed.value = true
    return
  }
  try {
    const previousToken = wsCache.get('user.token')
    const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
    if (wsCache.get('user.token') && !(await preserveEditorDraft())) throw new Error('draft')
    // Use a credential-free request, not the current user's Axios refresh/interceptors.
    const res = await fetch(import.meta.env.VITE_API_BASEPATH + '/tpa/wechat-mini-app/exchange', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        'X-DE-Error-Contract': '2'
      },
      credentials: 'omit',
      cache: 'no-store',
      redirect: 'error',
      body: JSON.stringify({ ticket })
    })
    const data = externalLoginData(await res.json(), res.ok, Date.now())
    if (previousToken !== wsCache.get('user.token')) throw new Error('session changed')
    // Do not reuse cached identity, dynamic routes or previous user's permission state.
    cleanPlatformFlag()
    user.clear()
    wsCache.delete('pwd-validity-period')
    wsCache.delete('custom_auth_logout_url')
    wsCache.delete('de-platform-client')
    user.setToken(data.token)
    user.setExp(data.exp)
    user.setTime(Date.now())
    // A fresh SPA instance loads the new identity and menu permissions through the normal guard.
    // The server-returned signed redirect can identify a mini program even when
    // the WebView presents a desktop UA or its native bridge is not ready.
    miniProgram.value = isMiniProgramLogin(data.redirectUrl)
    const currentMobile = window.location.pathname.endsWith('/mobile.html')
    const explicitReport = ['/index', '/panel/mobile'].includes(
      data.redirectUrl?.split('?')[0] || ''
    )
    const mobileTarget =
      currentMobile || miniProgram.value || explicitReport || !useDesktopReportLayout()
    configureMiniProgramView(data.redirectUrl, mobileTarget)
    const target = externalLoginDestination(data.redirectUrl, mobileTarget, miniProgram.value)
    const base = window.location.pathname.replace(/(?:index|mobile)\.html$/, '').replace(/\/$/, '')
    const page = mobileTarget ? base + '/mobile.html' : window.location.pathname
    window.history.replaceState(null, '', page + '#' + target)
    window.location.reload()
  } catch {
    failed.value = true
  }
})

const toLogin = () => {
  window.history.replaceState(null, '', window.location.pathname + '#/login')
  window.location.reload()
}
</script>

<template>
  <main class="authorization-page" role="status">
    <p>
      {{
        failed && miniProgram
          ? '免登录失败，请返回小程序重新进入。'
          : failed
          ? t('login.external_login_failed')
          : t('login.external_login_pending')
      }}
    </p>
    <el-button v-if="failed && !miniProgram" type="primary" @click="toLogin">{{
      t('login.btn')
    }}</el-button>
  </main>
</template>

<style scoped>
.authorization-page {
  display: flex;
  min-height: 100vh;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 16px;
}
</style>
