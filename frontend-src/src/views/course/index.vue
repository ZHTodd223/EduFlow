<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { queryPageApi, queryInfoApi, addApi, updateApi, deleteApi, updateStatusApi } from '@/api/course'
import { queryAllApi } from '@/api/emp'

const filters = ref({})
const currentPage = ref(1)
const pageSize = ref(10)
const total = ref(0)
const rows = ref([])

async function search() {
  const result = await queryPageApi({
    ...filters.value,
    page: currentPage.value,
    pageSize: pageSize.value,
  })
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

function clear() {
  filters.value = {}

  query()
}

onMounted(async () => {
  search()
  const result = await queryAllApi()
  if (result.code) teachers.value = result.data
  else ElMessage.error(result.msg)
})

const teachers = ref([])
const statuses = ['草稿', '开放报名', '停止报名']
function teacherName(id) {
  return teachers.value.find((item) => item.id === id)?.name || '未指定'
}
async function changeStatus(row, status) {
  const confirmed = await ElMessageBox.confirm(
    '将「' + row.name + '」设为' + statuses[status] + '？',
    '更改状态'
  ).catch(() => false)
  if (!confirmed) return
  const result = await updateStatusApi(row.id, status)
  if (!result.code) return ElMessage.error(result.msg)
  ElMessage.success('状态已更新')
  search()
}

// 新增和编辑共用表单
const dialogVisible = ref(false)
const formRef = ref()
const form = ref({})
const saving = ref(false)
const rules = {
  name: [{ required: true, message: '请输入课程名称', trigger: 'blur' }],
  capacity: [{ required: true, message: '请填写容量' }],
}

function add() {
  form.value = { capacity: 30 }
  dialogVisible.value = true
}

async function edit(id) {
  const result = await queryInfoApi(id)
  if (!result.code || !result.data) return ElMessage.error(result.msg || '记录不存在')
  form.value = result.data
  dialogVisible.value = true
}

async function save() {
  if (saving.value || !(await formRef.value.validate().catch(() => false))) return

  saving.value = true
  try {
    // 状态由独立接口更新，新建课程默认为草稿
    const { id, name, description, capacity, teacherId } = form.value
    const data = { name, description, capacity, teacherId: teacherId || null }
    const result = id ? await updateApi(id, data) : await addApi(data)
    if (!result.code) return ElMessage.error(result.msg)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    search()
  } finally {
    saving.value = false
  }
}

async function delById(row) {
  const confirmed = await ElMessageBox.confirm('确认删除课程「' + row.name + '」吗？', '删除确认', {
    type: 'warning',
  }).catch(() => false)
  if (!confirmed) return
  const result = await deleteApi(row.id)
  if (!result.code) return ElMessage.error(result.msg)
  ElMessage.success('删除成功')
  search()
}
</script>
<template>
  <h1>课程管理</h1>
  <el-form inline class="filters" @submit.prevent="query">
    <el-form-item>
      <el-input v-model.trim="filters.name" clearable placeholder="课程名称" />
    </el-form-item>
    <el-form-item>
      <el-select v-model="filters.status" placeholder="报名状态" clearable>
        <el-option v-for="(item, i) in statuses" :key="i" :label="item" :value="i" />
      </el-select>
    </el-form-item>
    <el-form-item>
      <el-select v-model="filters.teacherId" placeholder="讲师" filterable clearable>
        <el-option v-for="item in teachers" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
    </el-form-item>
    <el-form-item>
      <el-button type="primary" native-type="submit">查询</el-button>
      <el-button @click="clear">重置</el-button>
    </el-form-item>
    <el-button class="add" type="primary" icon="Plus" @click="add">新增课程</el-button>
  </el-form>
  <el-table :data="rows" stripe>
    <el-table-column show-overflow-tooltip prop="name" label="课程名称" min-width="185" />
    <el-table-column label="讲师" min-width="120">
      <template #default="{ row }">{{ teacherName(row.teacherId) }}</template>
    </el-table-column>
    <el-table-column label="报名人数 / 容量" width="150">
      <template #default="{ row }">{{ row.enrolledCount }} / {{ row.capacity }}</template>
    </el-table-column>
    <el-table-column label="报名状态" width="125">
      <template #default="{ row }">
        <el-tag :type="['info', 'success', 'warning'][row.status]">{{ statuses[row.status] }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column show-overflow-tooltip prop="description" label="课程简介" min-width="155" />
    <el-table-column label="操作" fixed="right" width="205">
      <template #default="{ row }">
        <el-button link type="primary" @click="edit(row.id)">编辑</el-button>
        <el-dropdown @command="changeStatus(row, $event)" trigger="click">
          <el-button link type="primary">切换状态</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                v-for="(item, i) in statuses"
                :key="i"
                :command="i"
                :disabled="i === row.status"
              >
                {{ item }}
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button link type="danger" @click="delById(row)">删除</el-button>
      </template>
    </el-table-column>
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
  <el-dialog
    destroy-on-close
    v-model="dialogVisible"
    :title="(form.id ? '编辑' : '新增') + '课程'"
    width="550px"
  >
    <el-form ref="formRef" :rules="rules" :model="form" label-width="90px">
      <el-form-item label="课程名称" prop="name">
        <el-input v-model.trim="form.name" maxlength="100" />
      </el-form-item>
      <el-form-item label="讲师" prop="teacherId">
        <el-select filterable clearable v-model="form.teacherId">
          <el-option v-for="item in teachers" :key="item.id" :value="item.id" :label="item.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="容量" prop="capacity">
        <el-input-number
          v-model="form.capacity"
          :precision="0"
          :min="Math.max(1, form.enrolledCount || 0)"
          :max="form.id ? 2147483647 : 10000"
        />
      </el-form-item>
      <el-form-item label="课程简介">
        <el-input v-model="form.description" type="textarea" :rows="4" maxlength="500" show-word-limit />
      </el-form-item>
      <el-form-item v-if="!form.id">新课程保存为草稿，切换为开放报名后即可报名。</el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
