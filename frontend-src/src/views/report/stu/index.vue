<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { studentCountDataApi, studentDegreeDataApi } from '@/api/report'

const counts = ref([])
const groups = ref([])
const maxCount = ref(1)
const total = ref(0)
onMounted(async () => {
  const result = await studentCountDataApi()
  if (result.code) {
    // 接口按相同顺序返回名称和人数
    const { clazzList, dataList } = result.data
    counts.value = clazzList.map((name, i) => ({ name, value: dataList[i] }))
    maxCount.value = Math.max(1, ...dataList)
  } else ElMessage.error(result.msg)
  const groupResult = await studentDegreeDataApi()
  if (groupResult.code) {
    groups.value = groupResult.data
    for (const item of groups.value) total.value += item.value
  } else ElMessage.error(groupResult.msg)
})
</script>
<template>
  <h1>学员统计</h1>
  <div class="charts">
    <section>
      <h2>
        班级人数
        <small>单位 · 人</small>
      </h2>
      <el-empty v-if="!counts.length" />
      <div class="bar" v-for="(item, i) in counts" :key="i">
        <div>
          {{ item.name || '未分配' }}
          <b>{{ item.value }} 人</b>
        </div>
        <el-progress :percentage="(item.value / maxCount) * 100" :show-text="false" :stroke-width="12" />
      </div>
    </section>
    <section>
      <h2>
        学历分布
        <small>共 {{ total }} 人</small>
      </h2>
      <el-empty v-if="!groups.length" />
      <div class="bar" v-for="item in groups" :key="item.name">
        <div>
          {{ item.name }}
          <b>{{ item.value }} 人</b>
        </div>
        <el-progress
          color="#329989"
          :percentage="total ? Math.round((item.value / total) * 100) : 0"
          :stroke-width="12"
        />
      </div>
    </section>
  </div>
</template>
