<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { queryPageApi } from '@/api/log'
const currentPage = ref(1)
const pageSize = ref(10)
const total = ref(0)
const rows = ref([])

async function search() {
  const result = await queryPageApi({ page: currentPage.value, pageSize: pageSize.value })
  if (!result.code) return ElMessage.error(result.msg)
  rows.value = result.data.rows
  total.value = result.data.total
  if (!rows.value.length && currentPage.value > 1) {
    currentPage.value = 1
    await search()
  }
}

function query() {
  currentPage.value = 1
  search()
}
onMounted(search)
</script>
<template>
  <h1>操作日志</h1>
  <el-table :data="rows" stripe>
    <el-table-column show-overflow-tooltip prop="operateTime" :formatter="row => row.operateTime?.replace('T', ' ')" label="操作时间" min-width="185" />
    <el-table-column show-overflow-tooltip prop="operateEmpId" label="操作人ID" min-width="100" />
    <el-table-column show-overflow-tooltip prop="className" label="操作类" min-width="220" />
    <el-table-column show-overflow-tooltip prop="methodName" label="方法" min-width="130" />
    <el-table-column show-overflow-tooltip prop="costTime" label="耗时（ms）" min-width="110" />
  </el-table>
  <el-pagination
    background
    v-model:current-page="currentPage"
    v-model:page-size="pageSize"
    :page-sizes="[5, 10, 20, 50]"
    :total="total"
    layout="total, sizes, prev, pager, next, jumper"
    @size-change="query"
    @current-change="search"
  />
</template>
