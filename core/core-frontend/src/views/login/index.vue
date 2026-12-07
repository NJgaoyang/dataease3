<script lang="ts" setup>
import DataEase from '@/assets/svg/DataEase.svg'
import { ref, reactive, onMounted, computed } from 'vue'
import { useI18n } from '@/hooks/web/useI18n'
import { FormRules, FormInstance } from 'element-plus-secondary'
import { Icon } from '@/components/icon-custom'
import { loginApi } from '@/api/login'
import { CustomPassword } from '@/components/custom-password'
import { useAppearanceStoreWithOut } from '@/store/modules/appearance'
import { rsaEncryp, ensureDekey } from '@/utils/encryption'
import router from '@/router'
import { ElMessage } from 'element-plus-secondary'
import { logoutHandler } from '@/utils/logout'
import { cleanPlatformFlag } from '@/utils/utils'
import xss from 'xss'
import Handler from '@/views/component/login/Handler.vue'
import InvalidPwd from '@/views/component/login/InvalidPwd.vue'
import LoginBrand from './LoginBrand.vue'
const appearanceStore = useAppearanceStoreWithOut()
const { t } = useI18n()
const showFoot = ref(false)
const showSlogan = ref(true)
const loginLogoUrl = ref(null)
const loginImageUrl = ref(null)
// 网络抖动（如 HTTP/2 流中断）会让宣传图永久停在加载失败，重试两次自愈
const loginImageRetry = ref(0)
const loginImageSrc = computed(() => {
  const src = loginImageUrl.value
  if (!src) return null
  return loginImageRetry.value
    ? `${src}${src.includes('?') ? '&' : '?'}retry=${loginImageRetry.value}`
    : src
})
const retryLoginImage = () => {
  if (loginImageRetry.value < 2) {
    loginImageRetry.value++
  }
}
const slogan = ref(null)
const footContent = ref(null)
const loginErrorMsg = ref('')
const xpackLoginHandler = ref()
const showDempTips = ref(false)
const xpackInvalidPwd = ref()
const demoTips = computed(() => {
  if (!showDempTips.value) {
    return ''
  }
  return appearanceStore.getDemoTipsContent || ''
})
const state = reactive({
  loginForm: {
    username: '',
    password: ''
  },
  footContent: ''
})

const rules = reactive<FormRules>({
  username: [{ required: true, message: t('common.required'), trigger: 'blur' }],
  password: [{ required: true, message: t('common.required'), trigger: 'blur' }]
})

const getCurLocation = () => {
  let queryRedirectPath = '/workbranch/index'
  if (router.currentRoute.value.query.redirect) {
    queryRedirectPath = router.currentRoute.value.query.redirect as string
  }
  return queryRedirectPath
}
const enterHandler = e => {
  e.target.blur()
  e.stopPropagation()
  handleLogin()
}
const formRef = ref<FormInstance | undefined>()
const duringLogin = ref(true)
const handleLogin = () => {
  if (!formRef.value) return
  formRef.value.validate(async (valid: boolean) => {
    if (valid) {
      const name = state.loginForm.username.trim()
      const pwd = state.loginForm.password
      let param: { name: string; pwd: string; origin?: number }
      try {
        await ensureDekey()
        param = { name: rsaEncryp(name), pwd: rsaEncryp(pwd) }
      } catch {
        return
      }
      duringLogin.value = true
      cleanPlatformFlag()
      loginApi(param)
        .then(res => {
          // The always-mounted password gate handles the preliminary token
          // before either MFA or navigation to the application.
          xpackInvalidPwd.value.init(res.data)
        })
        .catch(() => {
          duringLogin.value = false
        })
    }
  })
}
const invalidPwdCb = cbParam => {
  const val = cbParam['status']
  duringLogin.value = !!val
  if (val) {
    const mfa = cbParam['mfa']
    if (mfa?.enabled) {
      xpackLoginHandler.value?.toMfa(mfa)
      duringLogin.value = false
      return
    }
    const queryRedirectPath = getCurLocation()
    router.push({ path: queryRedirectPath })
  }
}
const showLoginErrorMsg = () => {
  if (!loginErrorMsg.value) {
    return
  }
  if (loginErrorMsg.value.toLowerCase() === 'invalid token') {
    ElMessage.error(t('user.login_invalid_relogin'))
    return
  }
  if (loginErrorMsg.value.includes('pwd has been changed')) {
    ElMessage.error(t('user.password_changed_relogin'))
    return
  }
  if (loginErrorMsg.value.includes('token is empty')) {
    ElMessage.error('token为空！')
    return
  }
  if (loginErrorMsg.value.includes('token is Expired')) {
    ElMessage.error('登录信息已过期，请重新登录！')
    return
  }
  if (loginErrorMsg.value.includes('token is destroyed')) {
    ElMessage.error('登录信息已销毁，请重新登录！')
    return
  }
  if (loginErrorMsg.value.startsWith('user_disable')) {
    ElMessage.error('用户已被禁用，无法登录！')
    return
  }
  if (loginErrorMsg.value.startsWith('permission has been changed')) {
    ElMessage.error('默认组织已发生变更，请重新登录！')
    return
  }
  ElMessage.error(loginErrorMsg.value)
}

const loadArrearance = () => {
  showDempTips.value = appearanceStore.getShowDemoTips
  if (appearanceStore.getBg) {
    loginImageUrl.value = appearanceStore.getBg
  }
  if (appearanceStore.getLogin) {
    loginLogoUrl.value = appearanceStore.getLogin
  }
  if (appearanceStore.getShowSlogan) {
    showSlogan.value = appearanceStore.getShowSlogan === 'true'
  }
  if (appearanceStore.getSlogan) {
    slogan.value = appearanceStore.getSlogan
  }
  if (appearanceStore.getFoot) {
    showFoot.value = appearanceStore.getFoot === 'true'
    if (showFoot.value) {
      const content = appearanceStore.getFootContent
      const myXss = new xss['FilterXSS']({
        css: {
          whiteList: {
            'background-color': true,
            'text-align': true,
            color: true,
            'text-decoration': true,
            'margin-top': true,
            'margin-bottom': true,
            'line-height': true,
            'box-sizing': true,
            'padding-top': true,
            'padding-bottom': true,
            'font-size': true
          }
        },
        whiteList: {
          ...xss['whiteList'],
          p: ['style'],
          span: ['style']
        }
      })
      footContent.value = myXss.process(content)
    }
  }
}
onMounted(async () => {
  loadArrearance()
  duringLogin.value = false
  if (localStorage.getItem('DE-GATEWAY-FLAG')) {
    const msg = localStorage.getItem('DE-GATEWAY-FLAG')
    loginErrorMsg.value = decodeURIComponent(msg)
    showLoginErrorMsg()
    localStorage.removeItem('DE-GATEWAY-FLAG')
    logoutHandler(true)
  }
  await ensureDekey().catch(() => undefined)
})
</script>

<template>
  <main class="login-background" v-loading="duringLogin">
    <div class="login-container">
      <section class="login-image-content">
        <el-image
          v-if="loginImageSrc"
          class="login-image"
          fit="cover"
          :src="loginImageSrc"
          @error="retryLoginImage"
        >
          <template #error><LoginBrand /></template>
        </el-image>
        <LoginBrand v-else />
      </section>
      <section class="login-form-content">
        <div class="login-form-center">
          <div class="login-logo">
            <img
              v-if="loginLogoUrl"
              :src="loginLogoUrl"
              :alt="appearanceStore.getName || 'DataEase'"
            />
            <Icon v-else className="login-logo-icon" name="DataEase">
              <DataEase class="login-logo-icon" />
            </Icon>
          </div>
          <h1 class="login-system-name">{{ appearanceStore.getName || 'DataEase' }}</h1>
          <p v-if="showSlogan" class="login-welcome">
            {{ slogan || t('system.available_to_everyone') }}
          </p>
          <el-form
            ref="formRef"
            :model="state.loginForm"
            :rules="rules"
            size="default"
            @submit.prevent
          >
            <el-form-item class="login-input-module" prop="username">
              <el-input
                v-model="state.loginForm.username"
                :placeholder="`${t('common.account')}/${t('commons.email')}`"
                :aria-label="t('common.account')"
                autocomplete="username"
                autofocus
                @keypress.enter.stop="enterHandler"
              >
                <template #prefix>
                  <svg
                    class="input-icon"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.6"
                    aria-hidden="true"
                  >
                    <circle cx="12" cy="8" r="3.5" />
                    <path d="M4.5 21v-2a7.5 7.5 0 0 1 15 0v2" />
                  </svg>
                </template>
              </el-input>
            </el-form-item>
            <el-form-item class="login-input-module" prop="password">
              <CustomPassword
                v-model="state.loginForm.password"
                :placeholder="t('common.pwd')"
                :aria-label="t('common.pwd')"
                type="password"
                show-password
                autocomplete="current-password"
                @keypress.enter.stop="enterHandler"
              />
            </el-form-item>
            <el-button
              type="primary"
              class="submit"
              :disabled="duringLogin"
              :loading="duringLogin"
              @click="handleLogin"
            >
              {{ t('login.btn') }}
            </el-button>
            <p class="admin-tip">{{ t('login.admin_contact') }}</p>
            <p v-if="showDempTips" class="demo-tips">{{ demoTips }}</p>
          </el-form>
          <Handler ref="xpackLoginHandler" />
          <InvalidPwd ref="xpackInvalidPwd" @call-back="invalidPwdCb" />
        </div>
        <div v-if="showFoot" class="dynamic-login-foot" v-dompurify-html="footContent" />
      </section>
    </div>
  </main>
</template>

<style lang="less" scoped>
.login-background {
  min-height: 100vh;
  background: #f8fafc;
  color: #1e293b;
}
.login-container {
  min-height: 100vh;
  display: flex;
}
.login-image-content {
  flex: 1;
  min-width: 0;
  display: flex;
  overflow: hidden;
  .login-image {
    width: 100%;
    height: 100%;
    min-height: 100vh;
  }
}
.login-form-content {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 24px;
  padding: clamp(24px, 4vw, 72px);
}
.login-form-center {
  box-sizing: border-box;
  width: 100%;
  max-width: 510px;
  padding: clamp(28px, 3vw, 54px);
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 28px;
  box-shadow: 0 25px 50px -18px rgba(15, 23, 42, 0.24);
}
.login-logo {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16px;
  img,
  .login-logo-icon {
    width: auto;
    max-width: 100%;
    max-height: 64px;
  }
}
.login-system-name {
  font-size: clamp(24px, 2vw, 34px);
  font-weight: 700;
  text-align: center;
  overflow-wrap: anywhere;
  margin: 0 0 12px;
}
.login-welcome {
  color: #64748b;
  font-size: 14px;
  text-align: center;
  line-height: 1.6;
  margin: 0 0 24px;
}
.login-input-module {
  margin-bottom: 24px;
  :deep(.ed-input) {
    height: 52px;
    font-size: 15px;
  }
  :deep(.ed-input__wrapper) {
    padding: 0 15px;
    background: #f8fafc;
    border-radius: 12px;
    box-shadow: 0 0 0 1px #e2e8f0 inset;
  }
  :deep(.ed-input__wrapper.is-focus) {
    background: #fff;
    box-shadow: 0 0 0 1px var(--ed-color-primary, #3370ff) inset;
  }
}
.input-icon {
  width: 19px;
  height: 19px;
  color: #64748b;
}
.submit {
  width: 100%;
  height: 52px;
  font-size: 16px;
  font-weight: 600;
  border-radius: 12px;
}
.admin-tip,
.demo-tips {
  margin: 16px 0 0;
  font-size: 13px;
  line-height: 1.6;
  text-align: center;
  color: #64748b;
}
.demo-tips {
  color: #b45309;
}
.dynamic-login-foot {
  max-width: 100%;
  text-align: center;
  overflow-wrap: anywhere;
}
@media (max-width: 1024px) {
  .login-image-content {
    display: none;
  }
  .login-form-content {
    padding: 24px;
  }
}
@media (max-width: 480px) {
  .login-form-content {
    padding: 16px;
  }
  .login-form-center {
    padding: 28px 20px;
    border-radius: 20px;
  }
}
</style>
