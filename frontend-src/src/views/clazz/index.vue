<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { queryPageApi, queryInfoApi, addApi, updateApi, deleteApi } from '@/api/clazz'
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
  dates.value = []
  query()
}

onMounted(async () => {
  search()
  const result = await queryAllApi()
  if (result.code) teachers.value = result.data
  else ElMessage.error(result.msg)
})

const teachers = ref([])
const subjects = ['Java', '前端', '大数据', 'Python', 'Go', '嵌入式']
const dates = ref([])
function changeDates(value) {
  filters.value.begin = value?.[0]
  filters.value.end = value?.[1]
}

// 新增和编辑共用表单
const dialogVisible = ref(false)
const formRef = ref()
const form = ref({})
const saving = ref(false)
const rules = {
  name: [{ required: true, message: '请输入班级名称', trigger: 'blur' }],
  room: [{ required: true, message: '请填写教室' }],
  beginDate: [{ required: true, message: '请填写开课日期' }],
  endDate: [{ required: true, message: '请填写结课日期' }],
  masterId: [{ required: true, message: '请填写班主任' }],
  subject: [{ required: true, message: '请填写学科' }],
}

function add() {
  form.value = {}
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
  if (form.value.endDate < form.value.beginDate) return ElMessage.warning('结课日期不能早于开课日期')
  saving.value = true
  try {
    const result = form.value.id ? await updateApi(form.value) : await addApi(form.value)
    if (!result.code) return ElMessage.error(result.msg)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    search()
  } finally {
    saving.value = false
  }
}

async function delById(row) {
  const confirmed = await ElMessageBox.confirm('确认删除班级「' + row.name + '」吗？', '删除确认', {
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
  <h1>班级管理</h1>
  <el-form inline class="filters" @submit.prevent="query">
    <el-form-item>
      <el-input v-model.trim="filters.name" clearable placeholder="班级名称" />
    </el-form-item>
    <el-form-item label="开课日期">
      <el-date-picker
        v-model="dates"
        type="daterange"
        value-format="YYYY-MM-DD"
        @change="changeDates"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
      />
    </el-form-item>
    <el-form-item>
      <el-button type="primary" native-type="submit">查询</el-button>
      <el-button @click="clear">重置</el-button>
    </el-form-item>
    <el-button class="add" type="primary" icon="Plus" @click="add">新增班级</el-button>
  </el-form>
  <el-table :data="rows" stripe>
    <el-table-column show-overflow-tooltip prop="name" label="班级名称" min-width="165" />
    <el-table-column show-overflow-tooltip prop="room" label="教室" min-width="110" />
    <el-table-column show-overflow-tooltip prop="masterName" label="班主任" min-width="110" />
    <el-table-column show-overflow-tooltip prop="beginDate" label="开课日期" min-width="125" />
    <el-table-column show-overflow-tooltip prop="endDate" label="结课日期" min-width="125" />
    <el-table-column show-overflow-tooltip prop="status" label="状态" min-width="110" />
    <el-table-column label="学科">
      <template #default="{ row }">{{ subjects[row.subject - 1] || '—' }}</template>
    </el-table-column>
    <el-table-column label="操作" fixed="right" width="125">
      <template #default="{ row }">
        <el-button link type="primary" @click="edit(row.id)">编辑</el-button>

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
    :title="(form.id ? '编辑' : '新增') + '班级'"
    width="550px"
  >
    <el-form ref="formRef" :rules="rules" :model="form" label-width="90px">
      <el-form-item label="班级名称" prop="name">
        <el-input v-model.trim="form.name" maxlength="100" />
      </el-form-item>
      <el-form-item label="教室" prop="room"><el-input v-model="form.room" /></el-form-item>
      <el-form-item label="开课日期" prop="beginDate">
        <el-date-picker v-model="form.beginDate" value-format="YYYY-MM-DD" />
      </el-form-item>
      <el-form-item label="结课日期" prop="endDate">
        <el-date-picker v-model="form.endDate" value-format="YYYY-MM-DD" />
      </el-form-item>
      <el-form-item label="班主任" prop="masterId">
        <el-select filterable v-model="form.masterId">
          <el-option v-for="item in teachers" :key="item.id" :value="item.id" :label="item.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="学科" prop="subject">
        <el-select v-model="form.subject">
          <el-option v-for="(item, i) in subjects" :key="item" :value="i + 1" :label="item" />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
