// Compatibility type retained for the original community components.
export interface LoginCategory {
  oidc?: boolean
  cas?: boolean
  ldap?: boolean
  oauth2?: boolean
  saml2?: boolean
  qrcode?: boolean
  lark?: boolean
  dingtalk?: boolean
  wecom?: boolean
  larksuite?: boolean
}
export const loadClient = (_category: LoginCategory): boolean => false
