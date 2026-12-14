<script setup>
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { queryPageApi as queryCoursePageApi } from '@/api/course'
import { queryPageApi as queryStudentPageApi } from '@/api/stu'
import { addApi, deleteApi, queryStudentsApi, queryCoursesApi } from '@/api/enrollment'

const student = ref(null)
const course = ref(null)
const students = ref([])
const courses = ref([])
const busy = ref(false)
const statuses = ['草稿', '开放报名', '停止报名']

// 选择时分页查询，重名记录可通过学号或课程 ID 区分
const pickingCourse = ref(false)
const dialogVisible = ref(false)
const filters = ref({})
async function queryPageApi(params) {
  if (pickingCourse.value) return queryCoursePageApi(params)
  return queryStudentPageApi(params)
}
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
function openPicker(isCourse) {
  pickingCourse.value = isCourse
  filters.value = {}
  rows.value = []
  total.value = 0
  dialogVisible.value = true
  query()
}
async function select(row) {
  dialogVisible.value = false
  if (pickingCourse.value) {
    course.value = row
    students.value = []
    await loadStudents()
  } else {
    student.value = row
    courses.value = []
    await loadCourses()
  }
}
async function loadStudents() {
  const id = course.value.id
  const result = await queryStudentsApi(id)
  if (id !== course.value.id) return
  if (!result.code) return ElMessage.error(result.msg)
  students.value = result.data
}
async function loadCourses() {
  const id = student.value.id
  const result = await queryCoursesApi(id)
  if (id !== student.value.id) return
  if (!result.code) return ElMessage.error(result.msg)
  courses.value = result.data
}

// 退课使用报名记录 ID，操作完成后同步两侧列表
async function submit(record) {
  const message = record
    ? '确认退课？'
    : '确认将 ' + student.value.name + ' 报名到「' + course.value.name + '」？'
  const confirmed = await ElMessageBox.confirm(message, record ? '退课确认' : '报名确认').catch(
    () => false
  )
  if (!confirmed || busy.value) return
  busy.value = true
  try {
    const result = record
      ? await deleteApi(record.enrollmentId)
      : await addApi({ studentId: student.value.id, courseId: course.value.id })
    if (!result.code) return ElMessage.error(result.msg)
    ElMessage.success(record ? '退课成功' : '报名成功')
    if (course.value) await loadStudents()
    if (student.value) await loadCourses()
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <h1>报名管理</h1>
  <div class="selection">
    <el-button @click="openPicker(true)" icon="Reading">
      {{ course ? course.name + ' · ' + statuses[course.status] : '选择课程' }}
    </el-button>
    <el-button @click="openPicker(false)" icon="User">
      {{ student ? student.name + ' · ' + student.no : '选择学员' }}
    </el-button>
    <el-button
      type="primary"
      :disabled="!student || course?.status !== 1"
      :loading="busy"
      @click="submit()"
    >
      确认报名
    </el-button>
  </div>
  <p v-if="course && course.status !== 1">该课程尚未开放报名，可查询名单或退课。</p>
  <h2>
    课程报名学员
    <small v-if="course">{{ course.name }} · {{ students.length }} 人</small>
  </h2>
  <el-table stripe :data="students" :empty-text="course ? '暂无报名记录' : '请先选择课程'">
    <el-table-column prop="studentName" label="学员姓名" />
    <el-table-column prop="studentNo" label="学号" />
    <el-table-column prop="createTime" :formatter="row => row.createTime?.replace('T', ' ')" label="报名时间" min-width="180" />
    <el-table-column label="操作">
      <template #default="{ row }">
        <el-button link type="danger" :disabled="busy" @click="submit(row)">退课</el-button>
      </template>
    </el-table-column>
  </el-table>
  <h2>
    学员已报课程
    <small v-if="student">{{ student.name }} · {{ courses.length }} 门</small>
  </h2>
  <el-table stripe :data="courses" :empty-text="student ? '暂无已报课程' : '请先选择学员'">
    <el-table-column prop="courseName" label="课程名称" />
    <el-table-column label="课程状态">
      <template #default="{ row }">{{ statuses[row.status] }}</template>
    </el-table-column>
    <el-table-column prop="createTime" :formatter="row => row.createTime?.replace('T', ' ')" label="报名时间" min-width="180" />
    <el-table-column label="操作">
      <template #default="{ row }">
        <el-button link type="danger" :disabled="busy" @click="submit(row)">退课</el-button>
      </template>
    </el-table-column>
  </el-table>
  <el-dialog v-model="dialogVisible" width="720px" :title="pickingCourse ? '选择课程' : '选择学员'">
    <el-form inline @submit.prevent="query">
      <el-form-item>
        <el-input
          clearable
          v-model.trim="filters.name"
          :placeholder="pickingCourse ? '课程名称' : '学员姓名'"
        />
      </el-form-item>
      <el-button type="primary" native-type="submit">查询</el-button>
    </el-form>
    <el-table :data="rows" max-height="360">
      <el-table-column :prop="pickingCourse ? 'id' : 'no'" :label="pickingCourse ? '课程 ID' : '学号'" />
      <el-table-column prop="name" :label="pickingCourse ? '课程名称' : '学员姓名'" min-width="150" />
      <el-table-column v-if="pickingCourse" label="状态 / 人数" min-width="150">
        <template #default="{ row }">
          {{ statuses[row.status] }} · {{ row.enrolledCount }}/{{ row.capacity }}
        </template>
      </el-table-column>
      <el-table-column v-else prop="clazzName" label="班级" />
      <el-table-column label="操作">
        <template #default="{ row }">
          <el-button link type="primary" @click="select(row)">选择</el-button>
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
  </el-dialog>
</template>
