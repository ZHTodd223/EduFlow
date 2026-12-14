<script setup>
import { ref, onMounted } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'

//当前登录员工
const loginName = ref('')
const router = useRouter()

//钩子函数
onMounted(() => {
  const loginUser = JSON.parse(localStorage.getItem('loginUser'))
  if (loginUser && loginUser.name) {
    loginName.value = loginUser.name
  }
})

//退出登录
const logout = () => {
  //弹出确认框
  ElMessageBox.confirm('您确认退出登录吗?', '提示', {
    confirmButtonText: '确认',
    cancelButtonText: '取消',
    type: 'warning',
  })
    .then(async () => {
      //确认
      ElMessage.success('退出成功')
      localStorage.removeItem('loginUser')
      //跳转页面-登录
      router.push('/login')
    })
    .catch(() => {
      //取消
      ElMessage.info('您已取消退出')
    })
}
</script>

<template>
  <div class="common-layout">
    <el-container>
      <!-- Header 区域 -->
      <el-header class="header">
        <router-link to="/index" class="brand">
          <img src="../../assets/logo.svg" />
          EduFlow
        </router-link>
        <span class="subtitle">教务与课程管理平台</span>
        <span class="right_tool">
          <a href="javascript:;" @click="logout">
            <el-icon><SwitchButton /></el-icon>
            退出登录 【{{ loginName }}】
          </a>
        </span>
      </el-header>

      <el-container>
        <!-- 左侧菜单 -->
        <el-aside width="200px" class="aside">
          <!-- 左侧菜单栏 -->
          <el-menu
            router
            :default-active="$route.path"
            :default-openeds="['/manage', '/system', '/report', '/courses']"
          >
            <!-- 首页菜单 -->
            <el-menu-item index="/index">
              <el-icon><Promotion /></el-icon>
              首页
            </el-menu-item>

            <!-- 班级管理菜单 -->
            <el-sub-menu index="/manage">
              <template #title>
                <el-icon><Menu /></el-icon>
                班级与学员
              </template>
              <el-menu-item index="/clazz">
                <el-icon><HomeFilled /></el-icon>
                班级管理
              </el-menu-item>
              <el-menu-item index="/stu">
                <el-icon><UserFilled /></el-icon>
                学员管理
              </el-menu-item>
            </el-sub-menu>

            <el-sub-menu index="/courses">
              <template #title>
                <el-icon><Reading /></el-icon>
                课程与报名
              </template>
              <el-menu-item index="/course">
                <el-icon><Notebook /></el-icon>
                课程管理
              </el-menu-item>
              <el-menu-item index="/enrollment">
                <el-icon><Tickets /></el-icon>
                报名管理
              </el-menu-item>
            </el-sub-menu>
            <!-- 系统信息管理 -->
            <el-sub-menu index="/system">
              <template #title>
                <el-icon><Tools /></el-icon>
                系统信息管理
              </template>
              <el-menu-item index="/dept">
                <el-icon><HelpFilled /></el-icon>
                部门管理
              </el-menu-item>
              <el-menu-item index="/emp">
                <el-icon><Avatar /></el-icon>
                员工管理
              </el-menu-item>
            </el-sub-menu>

            <!-- 数据统计管理 -->
            <el-sub-menu index="/report">
              <template #title>
                <el-icon><Histogram /></el-icon>
                数据统计管理
              </template>
              <el-menu-item index="/empReport">
                <el-icon><InfoFilled /></el-icon>
                员工信息统计
              </el-menu-item>
              <el-menu-item index="/stuReport">
                <el-icon><Share /></el-icon>
                学员信息统计
              </el-menu-item>
              <el-menu-item index="/courseReport">
                <el-icon><TrendCharts /></el-icon>
                课程统计
              </el-menu-item>
            </el-sub-menu>
            <el-menu-item index="/log">
              <el-icon><Document /></el-icon>
              操作日志
            </el-menu-item>
          </el-menu>
        </el-aside>

        <el-main>
          <div class="panel"><router-view /></div>
        </el-main>
      </el-container>
    </el-container>
  </div>
</template>
