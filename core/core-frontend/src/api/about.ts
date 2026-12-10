import request from '@/config/axios'

export const buildVersionApi = () => request.get({ url: '/license/version' })
