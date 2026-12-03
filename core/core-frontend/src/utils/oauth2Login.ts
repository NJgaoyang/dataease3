// Compatibility exports only. No external OAuth2 redirects or token exchange.
export const prepareOauth2Login = async (): Promise<string> => {
  throw new Error('OAuth2 login is disabled')
}
export const oauth2CodeKey = (_state: string): string => 'code'
export const exchangeOauth2Token = async (_code: string, _state: string): Promise<any> => {
  throw new Error('OAuth2 login is disabled')
}
