<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { courseEnrollmentDataApi, courseCapacityDataApi, popularCoursesApi } from '@/api/report'

const counts = ref([])
const capacity = ref([])
const popular = ref([])
const maxCount = ref(1)
onMounted(async () => {
  const result = await courseEnrollmentDataApi()
  if (result.code) {
    counts.value = result.data
    for (const item of counts.value) maxCount.value = Math.max(maxCount.value, item.enrolledCount)
  } else ElMessage.error(result.msg)
  const ranking = await popularCoursesApi()
  if (ranking.code) popular.value = ranking.data
  else ElMessage.error(ranking.msg)
  const usage = await courseCapacityDataApi()
  if (usage.code) capacity.value = usage.data
  else ElMessage.error(usage.msg)
})
</script>
<template>
  <h1>课程统计</h1>
  <div class="charts">
    <section>
      <h2>
        报名人数
        <small>按课程统计</small>
      </h2>
      <el-empty v-if="!counts.length" />
      <div class="bar" v-for="item in counts" :key="item.courseId">
        <div>
          {{ item.courseName }}
          <b>{{ item.enrolledCount }} 人</b>
        </div>
        <el-progress
          :percentage="(item.enrolledCount / maxCount) * 100"
          :show-text="false"
          :stroke-width="8"
        />
      </div>
    </section>
    <section>
      <h2>
        热门课程
        <small>TOP 5</small>
      </h2>
      <el-empty v-if="!popular.length" />
      <div class="rank" v-for="(item, i) in popular" :key="item.courseId">
        <strong>{{ i + 1 }}</strong>
        {{ item.courseName }}
        <b>{{ item.enrolledCount }} 人</b>
      </div>
    </section>
  </div>
  <h2>容量利用率</h2>
  <el-table :data="capacity" stripe>
    <el-table-column prop="courseName" label="课程名称" min-width="180" />
    <el-table-column prop="capacity" label="总容量" />
    <el-table-column prop="enrolledCount" label="已报名" />
    <el-table-column prop="remainingCount" label="剩余名额" />
    <el-table-column label="利用率" min-width="210">
      <template #default="{ row }">
        <el-progress
          :percentage="Math.min(100, row.utilizationRate)"
          :format="() => row.utilizationRate + '%'"
          color="#329989"
          :stroke-width="9"
        />
      </template>
    </el-table-column>
  </el-table>
</template>
