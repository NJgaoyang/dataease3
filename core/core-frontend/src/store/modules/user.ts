import { reloadPage } from '@/utils/pageReload'
import {
  captureAuthScope,
  invalidateAuthSession,
  updateAuthSessionIdentity,
  updateAuthSessionToken
} from '@/utils/authSessionScope'
import type { BootstrapUser } from '@/api/permissionBootstrap'
import { clearConfigRequestCaches } from '@/utils/configRequestCache'
import { clearResourceImages } from '@/utils/resourceImageCache'
import { clearBindings } from '@/utils/platformBinding'
import { defineStore } from 'pinia'
import { store } from '../index'
import { useCache } from '@/hooks/web/useCache'
import { useLocaleStoreWithOut } from './locale'
import { useLocale } from '@/hooks/web/useLocale'
import { getBrowserLanguages, resolveLocale } from '@/utils/locale'
import { requireSwitchLanguage } from '@/utils/languageSwitch'
const { wsCache } = useCache()
const { changeLocale } = useLocale()

interface UserState {
  token: string
  uid: string
  name: string
  oid: string
  language: string
  systemAdmin: boolean
  orgAdmin: boolean
  exp: number
  time: number
  proxyInfo: {
    proxy: boolean
    proxyOid: string | null
    proxySecret: string | null
  }
}

export const userStore = defineStore('user', {
  state: (): UserState => {
    return {
      token: null,
      uid: null,
      name: null,
      oid: null,
      language: 'zh-CN',
      systemAdmin: false,
      orgAdmin: false,
      exp: null,
      time: null,
      proxyInfo: {
        proxy: false,
        proxyOid: null,
        proxySecret: null
      }
    }
  },
  getters: {
    getToken(): string {
      return this.token
    },
    getUid(): string {
      return this.uid
    },
    getName(): string {
      return this.name
    },
    getOid(): string {
      return this.oid
    },
    getLanguage(): string {
      return this.language
    },
    getSystemAdmin(): boolean {
      return this.systemAdmin
    },
    getOrgAdmin(): boolean {
      return this.orgAdmin
    },
    getExp(): number {
      return this.exp
    },
    getTime(): number {
      return this.time
    },
    getProxyInfo(): { proxy: boolean; proxyOid: string | null; proxySecret: string | null } {
      return this.proxyInfo
    }
  },
  actions: {
    clearRoleFlags() {
      this.systemAdmin = false
      this.orgAdmin = false
      wsCache.delete('user.systemAdmin')
      wsCache.delete('user.orgAdmin')
    },
    async refreshRoleFlags(
      isCurrent: () => boolean,
      bootstrapUser?: { id: string; oid: string; systemAdmin: boolean; orgAdmin: boolean }
    ) {
      const data = bootstrapUser ?? (await (await import('@/api/user')).userInfo()).data
      if (!isCurrent()) return
      if (String(data?.id) !== String(this.uid) || String(data?.oid) !== String(this.oid)) {
        throw new Error('Permission identity changed')
      }
      this.systemAdmin = !!data.systemAdmin
      this.orgAdmin = !!data.orgAdmin
      wsCache.set('user.systemAdmin', this.systemAdmin)
      wsCache.set('user.orgAdmin', this.orgAdmin)
    },
    async setUser(bootstrapUser?: BootstrapUser): Promise<boolean> {
      const isCurrent = captureAuthScope()
      const profile = bootstrapUser ?? (await (await import('@/api/user')).userInfo()).data
      const data = { ...profile }
      const locale = useLocaleStoreWithOut()
      const localeMap = await locale.getLocaleMap
      if (!isCurrent()) return false
      data.language = resolveLocale(
        [data.language, wsCache.get('user.language'), ...getBrowserLanguages()],
        localeMap.map(item => item.lang)
      )
      data.token = wsCache.get('user.token')
      data.exp = wsCache.get('user.exp')
      data.time = wsCache.get('user.time')
      updateAuthSessionIdentity(wsCache.get('user.uid'), data.id)
      updateAuthSessionIdentity(wsCache.get('user.oid'), data.oid)
      this.systemAdmin = !!data.systemAdmin
      this.orgAdmin = !!data.orgAdmin
      wsCache.set('user.systemAdmin', this.systemAdmin)
      wsCache.set('user.orgAdmin', this.orgAdmin)
      const keys: string[] = ['token', 'uid', 'name', 'oid', 'exp', 'time']

      keys.forEach(key => {
        const dkey = key === 'uid' ? 'id' : key
        this[key] = data[dkey]
        wsCache.set('user.' + key, this[key])
      })
      const cachedProxyInfo = wsCache.get('user.proxyInfo')
      if (cachedProxyInfo) {
        this.proxyInfo = cachedProxyInfo
      }
      const previousLanguage = locale.getCurrentLocale?.lang
      // Initial identity hydration deliberately advances the session generation.
      // Capture again after the synchronous commit, not before it.
      const committedScope = captureAuthScope()
      await this.setLanguage(data.language)
      if (!committedScope()) return false
      if (previousLanguage !== this.language && !window.DataEaseBi) {
        reloadPage('locale-change')
      }
      return true
    },
    setToken(token: string, rotation = false) {
      if (!rotation && wsCache.get('user.token') !== token) {
        this.systemAdmin = false
        this.orgAdmin = false
        window.dispatchEvent(new Event('de-permission-invalidated'))
      }
      updateAuthSessionToken(wsCache.get('user.token'), token, rotation)
      wsCache.set('user.token', token)
      this.token = token
    },
    setExp(exp: number) {
      wsCache.set('user.exp', exp)
      this.exp = exp
    },
    setTime(time: number) {
      wsCache.set('user.time', time)
      this.time = time
    },
    setUid(uid: string) {
      updateAuthSessionIdentity(wsCache.get('user.uid'), uid)
      wsCache.set('user.uid', uid)
      this.uid = uid
    },
    setName(name: string) {
      wsCache.set('user.name', name)
      this.name = name
    },
    setOid(oid: string) {
      if (wsCache.get('user.oid') !== oid) {
        this.systemAdmin = false
        this.orgAdmin = false
        window.dispatchEvent(new Event('de-permission-invalidated'))
      }
      updateAuthSessionIdentity(wsCache.get('user.oid'), oid)
      wsCache.set('user.oid', oid)
      this.oid = oid
    },
    setProxyInfo(proxyInfo: {
      proxy: boolean
      proxyOid: string | null
      proxySecret: string | null
    }) {
      wsCache.set('user.proxyInfo', proxyInfo)
      this.proxyInfo = proxyInfo
    },
    async setLanguage(language: string) {
      const locale = useLocaleStoreWithOut()
      language = await requireSwitchLanguage(language)
      language = await changeLocale(language)
      wsCache.set('user.language', language)
      this.language = language
      locale.setLang(language)
    },
    clear() {
      invalidateAuthSession()
      window.dispatchEvent(new Event('de-permission-invalidated'))
      wsCache.set('panel-weight', {})
      wsCache.set('screen-weight', {})
      clearConfigRequestCaches()
      clearBindings()
      clearResourceImages()
      const keys: string[] = [
        'token',
        'uid',
        'name',
        'oid',
        'language',
        'systemAdmin',
        'orgAdmin',
        'exp',
        'time',
        'proxyInfo'
      ]
      keys.forEach(key => wsCache.delete('user.' + key))
      this.$reset()
    }
  }
})

export const useUserStoreWithOut = () => {
  return userStore(store)
}
