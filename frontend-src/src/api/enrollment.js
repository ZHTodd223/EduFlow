import request from '@/utils/request'

export const addApi = data => request.post('/enrollments', data)
export const deleteApi = id => request.delete('/enrollments/' + id)
export const queryStudentsApi = id => request.get('/courses/' + id + '/students')
export const queryCoursesApi = id => request.get('/students/' + id + '/courses')
