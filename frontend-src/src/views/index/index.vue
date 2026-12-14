<script setup>
import { ref, onMounted } from 'vue'
import { queryPageApi as queryClasses } from '@/api/clazz'
import { queryPageApi as queryStudents } from '@/api/stu'
import { queryPageApi as queryCourses } from '@/api/course'
import { popularCoursesApi } from '@/api/report'
import { ElMessage } from 'element-plus'

const cards = ref([
  { name: '班级总数', path: '/clazz', icon: 'School', total: '—' },
  { name: '在册学员', path: '/stu', icon: 'User', total: '—' },
  { name: '全部课程', path: '/course', icon: 'Reading', total: '—' },
  { name: '开放报名', path: '/enrollment', icon: 'Tickets', total: '—' },
])
const popular = ref([])
onMounted(async () => {
  const params = { page: 1, pageSize: 1 }
  const results = await Promise.all([
    queryClasses(params),
    queryStudents(params),
    queryCourses(params),
    queryCourses({ ...params, status: 1 }),
  ])
  results.forEach((result, i) => {
    if (result.code) cards.value[i].total = result.data.total
    else ElMessage.error(result.msg)
  })
  const result = await popularCoursesApi()
  if (result.code) popular.value = result.data
  else ElMessage.error(result.msg)
})
</script>
<template>
  <h1>教务概览</h1>
  <div class="cards">
    <router-link v-for="item in cards" :key="item.path" :to="item.path">
      <el-icon><component :is="item.icon" /></el-icon>
      <div>
        {{ item.name }}
        <strong>{{ item.total }}</strong>
      </div>
    </router-link>
  </div>
  <div class="charts">
    <section>
      <h2>
        热门课程
        <small>按报名人数排序</small>
      </h2>
      <el-empty v-if="!popular.length" />
      <div class="rank" v-for="(item, i) in popular" :key="item.courseId">
        <strong>{{ i + 1 }}</strong>
        {{ item.courseName }}
        <b>{{ item.enrolledCount }} 人</b>
      </div>
    </section>
    <section>
      <h2>常用入口</h2>
      <router-link
        class="rank"
        v-for="item in [
          { name: '班级管理', path: '/clazz' },
          { name: '学员管理', path: '/stu' },
          { name: '课程管理', path: '/course' },
          { name: '报名管理', path: '/enrollment' },
          { name: '课程统计', path: '/courseReport' },
        ]"
        :key="item.path"
        :to="item.path"
      >
        {{ item.name }}
        <b>→</b>
      </router-link>
    </section>
  </div>
</template>
