// The standalone edition does not initiate or exchange external CAS credentials.
export const prepareCasLogin = async (): Promise<string> => {
  throw new Error('CAS login is disabled')
}
export const exchangeCasToken = async (_ticket: string, _state: string): Promise<any> => {
  throw new Error('CAS login is disabled')
}
