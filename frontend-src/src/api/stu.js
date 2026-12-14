import request from '@/utils/request'

export const queryPageApi = params => request.get('/students', { params })
export const queryInfoApi = id => request.get('/students/' + id)
export const addApi = data => request.post('/students', data)
export const updateApi = data => request.put('/students', data)
export const deleteApi = id => request.delete('/students/' + id)
export const violationApi = (id, score) => request.put('/students/violation/' + id + '/' + score)
