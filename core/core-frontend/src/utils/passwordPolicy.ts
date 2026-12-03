import { computed, onMounted, ref } from 'vue'
import request from '@/config/axios'
import { useI18n } from '@/hooks/web/useI18n'
import { useAppStoreWithOut } from '@/store/modules/app'

interface PasswordPolicy {
  minLength: number
  maxLength: number
  maxBytes: number
}

/** The backend is authoritative; only non-sensitive constraints are exposed to the browser. */
export const usePasswordPolicy = () => {
  const { t } = useI18n()
  const app = useAppStoreWithOut()
  const policy = ref<PasswordPolicy | null>(null)

  const reload = async () => {
    if (!app.getCommunityEnterprise) return
    try {
      const res = await request.get({ url: '/community/password-policy', handleErrorLocally: true })
      const data = res?.data
      if (
        Number.isInteger(data?.minLength) &&
        Number.isInteger(data?.maxLength) &&
        Number.isInteger(data?.maxBytes) &&
        data.minLength <= data.maxLength &&
        data.minLength >= 8 &&
        data.maxLength <= 72 &&
        data.maxBytes === 72
      ) {
        policy.value = data
      }
    } catch {
      // Never make changing a password depend on loading the presentation hint.
      policy.value = null
    }
  }

  onMounted(reload)
  const message = computed(() =>
    policy.value
      ? t('user.community_password_policy', [
          policy.value.minLength,
          policy.value.maxLength,
          policy.value.maxBytes
        ])
      : t('user.community_password_policy_server')
  )
  const valid = (value: string) => {
    if (typeof value !== 'string' || !value || new TextEncoder().encode(value).length > 72)
      return false
    const p = policy.value
    if (!p) return true
    return (
      value.length >= p.minLength &&
      value.length <= p.maxLength &&
      new RegExp('\\p{L}', 'u').test(value) &&
      new RegExp('\\p{Nd}', 'u').test(value)
    )
  }
  return { message, valid, reload }
}
