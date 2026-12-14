import request from '@/utils/request'

export const empJobDataApi = () => request.get('/report/empJobData')
export const empGenderDataApi = () => request.get('/report/empGenderData')
export const studentCountDataApi = () => request.get('/report/studentCountData')
export const studentDegreeDataApi = () => request.get('/report/studentDegreeData')
export const courseEnrollmentDataApi = () => request.get('/report/courseEnrollmentData')
export const courseCapacityDataApi = () => request.get('/report/courseCapacityData')
export const popularCoursesApi = () => request.get('/report/popularCourses')
