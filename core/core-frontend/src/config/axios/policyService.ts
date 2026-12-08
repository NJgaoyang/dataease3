import type { AxiosInstanceWithLoading } from './service'

// Register only after the authenticated client and its interceptors have been initialized.
let policyService: AxiosInstanceWithLoading | undefined

export const registerPolicyService = (service: AxiosInstanceWithLoading) => {
  policyService = service
}

export const getPolicyService = async (): Promise<AxiosInstanceWithLoading> => {
  if (!policyService) throw new Error('Authenticated policy request service is not initialized')
  return policyService
}
