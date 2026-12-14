import request from '@/utils/request'

export const queryPageApi = params => request.get('/courses', { params })
export const queryInfoApi = id => request.get('/courses/' + id)
export const addApi = data => request.post('/courses', data)
export const updateApi = (id, data) => request.put('/courses/' + id, data)
export const deleteApi = id => request.delete('/courses/' + id)
export const updateStatusApi = (id, status) => request.patch('/courses/' + id + '/status', { status })
