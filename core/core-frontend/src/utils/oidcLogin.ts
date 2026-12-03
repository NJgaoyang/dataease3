// The standalone edition does not initiate or exchange external OIDC credentials.
export const prepareOidcLogin = async (): Promise<string> => {
  throw new Error('OIDC login is disabled')
}
export const exchangeOidcToken = async (_code: string, _state: string): Promise<any> => {
  throw new Error('OIDC login is disabled')
}
