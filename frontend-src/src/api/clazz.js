import request from '@/utils/request'

export const queryPageApi = params => request.get('/clazzs', { params })
export const queryInfoApi = id => request.get('/clazzs/' + id)
export const addApi = data => request.post('/clazzs', data)
export const updateApi = data => request.put('/clazzs', data)
export const deleteApi = id => request.delete('/clazzs/' + id)
export const queryAllApi = () => request.get('/clazzs/list')
