<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { queryPageApi, queryInfoApi, addApi, updateApi, deleteApi, violationApi } from '@/api/stu'
import { queryAllApi } from '@/api/clazz'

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
  if (result.code) classes.value = result.data
  else ElMessage.error(result.msg)
})

const classes = ref([])
const degrees = ['初中', '高中', '大专', '本科', '硕士', '博士']
const genders = ['男', '女']

async function violation(row) {
  const value = await ElMessageBox.prompt('请输入本次扣分（正整数）', row.name + ' · 违纪处理', {
    inputPattern: /^[1-9]\d*$/,
    inputErrorMessage: '请输入正整数',
  }).catch(() => null)
  if (!value) return
  if (Number(value.value) + (row.violationScore || 0) > 32767)
    return ElMessage.warning('累计扣分超出范围')
  const result = await violationApi(row.id, value.value)
  if (!result.code) return ElMessage.error(result.msg)
  ElMessage.success('扣分成功')
  search()
}

// 新增和编辑共用表单
const dialogVisible = ref(false)
const formRef = ref()
const form = ref({})
const saving = ref(false)
const rules = {
  name: [{ required: true, message: '请输入学员姓名', trigger: 'blur' }],
  no: [{ required: true, message: '请填写学号' }],
  clazzId: [{ required: true, message: '请填写所属班级' }],
  gender: [{ required: true, message: '请填写性别' }],
}

function add() {
  form.value = { isCollege: 0 }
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
  const confirmed = await ElMessageBox.confirm('确认删除学员「' + row.name + '」吗？', '删除确认', {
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
  <h1>学员管理</h1>
  <el-form inline class="filters" @submit.prevent="query">
    <el-form-item>
      <el-input v-model.trim="filters.name" clearable placeholder="学员姓名" />
    </el-form-item>
    <el-form-item>
      <el-select v-model="filters.clazzId" placeholder="所属班级" filterable clearable>
        <el-option v-for="item in classes" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
    </el-form-item>
    <el-form-item>
      <el-select v-model="filters.degree" placeholder="最高学历" clearable>
        <el-option v-for="(item, i) in degrees" :key="item" :label="item" :value="i + 1" />
      </el-select>
    </el-form-item>
    <el-form-item>
      <el-button type="primary" native-type="submit">查询</el-button>
      <el-button @click="clear">重置</el-button>
    </el-form-item>
    <el-button class="add" type="primary" icon="Plus" @click="add">新增学员</el-button>
  </el-form>
  <el-table :data="rows" stripe>
    <el-table-column show-overflow-tooltip prop="name" label="姓名" min-width="110" />
    <el-table-column show-overflow-tooltip prop="no" label="学号" min-width="125" />
    <el-table-column show-overflow-tooltip prop="clazzName" label="所属班级" min-width="155" />
    <el-table-column label="性别">
      <template #default="{ row }">{{ genders[row.gender - 1] || '—' }}</template>
    </el-table-column>
    <el-table-column label="学历">
      <template #default="{ row }">{{ degrees[row.degree - 1] || '—' }}</template>
    </el-table-column>
    <el-table-column show-overflow-tooltip prop="violationCount" label="违纪次数" min-width="95" />
    <el-table-column show-overflow-tooltip prop="violationScore" label="累计扣分" min-width="95" />
    <el-table-column label="操作" fixed="right" width="205">
      <template #default="{ row }">
        <el-button link type="primary" @click="edit(row.id)">编辑</el-button>
        <el-button link type="primary" @click="violation(row)">违纪处理</el-button>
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
    :title="(form.id ? '编辑' : '新增') + '学员'"
    width="550px"
  >
    <el-form ref="formRef" :rules="rules" :model="form" label-width="90px">
      <el-form-item label="学员姓名" prop="name">
        <el-input v-model.trim="form.name" maxlength="100" />
      </el-form-item>
      <el-form-item label="学号" prop="no"><el-input v-model="form.no" /></el-form-item>
      <el-form-item label="所属班级" prop="clazzId">
        <el-select filterable v-model="form.clazzId">
          <el-option v-for="item in classes" :key="item.id" :value="item.id" :label="item.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="性别" prop="gender">
        <el-select v-model="form.gender">
          <el-option v-for="(item, i) in genders" :key="item" :value="i + 1" :label="item" />
        </el-select>
      </el-form-item>
      <el-form-item label="手机号" prop="phone"><el-input v-model="form.phone" /></el-form-item>
      <el-form-item label="身份证号" prop="idCard"><el-input v-model="form.idCard" /></el-form-item>
      <el-form-item label="联系地址" prop="address"><el-input v-model="form.address" /></el-form-item>
      <el-form-item label="学历" prop="degree">
        <el-select v-model="form.degree">
          <el-option v-for="(item, i) in degrees" :key="item" :value="i + 1" :label="item" />
        </el-select>
      </el-form-item>
      <el-form-item label="毕业日期" prop="graduationDate">
        <el-date-picker v-model="form.graduationDate" value-format="YYYY-MM-DD" />
      </el-form-item>
      <el-form-item label="来自院校">
        <el-radio-group v-model="form.isCollege">
          <el-radio :label="1">是</el-radio>
          <el-radio :label="0">否</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
