<script setup>
import { ref } from 'vue'
import { loginApi } from '@/api/login'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'

const loginForm = ref({ username: '', password: '' })
const router = useRouter()

// 登录
const login = async () => {
  const result = await loginApi(loginForm.value)
  if (result.code) {
    //成功
    //1. 提示信息
    ElMessage.success('登录成功')
    //2. 存储当前登录员工信息
    localStorage.setItem('loginUser', JSON.stringify(result.data))
    //3. 跳转页面 - 首页
    router.push('/index')
  } else {
    //失败
    ElMessage.error(result.msg)
  }
}

// 重置
const clear = () => {
  loginForm.value = { username: '', password: '' }
}
</script>

<template>
  <div class="login">
    <el-form class="login-form" @submit.prevent="login">
      <div class="brand">
        <img src="../../assets/logo.svg" />
        EduFlow
      </div>
      <h1>教务与课程管理平台</h1>
      <el-form-item>
        <el-input
          size="large"
          prefix-icon="User"
          v-model.trim="loginForm.username"
          autocomplete="username"
          placeholder="请输入用户名"
        />
      </el-form-item>
      <el-form-item>
        <el-input
          size="large"
          prefix-icon="Lock"
          v-model="loginForm.password"
          type="password"
          show-password
          autocomplete="current-password"
          placeholder="请输入密码"
        />
      </el-form-item>
      <el-button size="large" type="primary" native-type="submit">登录</el-button>
      <el-button size="large" @click="clear">重置</el-button>
    </el-form>
  </div>
</template>
<style scoped>
.login {
  min-height: 100vh;
  display: grid;
  place-items: center;
  background: #eaf1fa;
}
.login-form {
  background: white;
  box-shadow: 0 16px 50px #284a7814;
  padding: 46px 44px;
  width: 340px;
  border-radius: 18px;
}
.brand {
  justify-content: center;
  font-size: 30px;
}
h1 {
  text-align: center;
  font-size: 19px;
  margin: 14px 0 34px;
  font-weight: 500;
}
.el-button--primary {
  width: 244px;
}
</style>
