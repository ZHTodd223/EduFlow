import request from '@/utils/request'

export const queryPageApi = params => request.get('/log/page', { params })
