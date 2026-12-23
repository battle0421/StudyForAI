<script setup>
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { login } from '../store/auth'

const router = useRouter()
const route = useRoute()

const form = reactive({ username: '', password: '' })
const loading = ref(false)

async function submit() {
  if (!form.username.trim() || !form.password) {
    ElMessage.warning('请输入账号和密码')
    return
  }
  loading.value = true
  try {
    const user = await login(form.username, form.password)
    ElMessage.success(`欢迎回来，${user.displayName || user.username} 🎉`)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : null
    router.replace(redirect || (user.role === 'ADMIN' ? '/students' : '/chat'))
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-brand">
        <span class="login-logo">📚</span>
        <h1>AI 学习小助手</h1>
        <p>陪孩子一起快乐学习</p>
      </div>
      <el-form @submit.prevent="submit">
        <el-form-item>
          <el-input
            v-model="form.username"
            size="large"
            placeholder="账号（管理员 / 学生学号）"
            clearable
            :prefix-icon="'👤'"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-form-item>
          <el-input
            v-model="form.password"
            type="password"
            size="large"
            placeholder="密码"
            show-password
            :prefix-icon="'🔒'"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          class="login-btn"
          :loading="loading"
          @click="submit"
        >
          {{ loading ? '登录中…' : '登 录' }}
        </el-button>
      </el-form>
      <p class="login-tip">学生账号由管理员创建；如有问题请联系老师或家长 😊</p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: calc(100vh - 72px);
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(160deg, #fff7ec 0%, #fdefe0 45%, #e8f3ff 100%);
}

.login-card {
  width: 400px;
  max-width: 92vw;
  background: #fff;
  border-radius: 20px;
  border: 2px solid #ffe3c2;
  box-shadow: 0 12px 40px rgba(240, 130, 30, 0.12);
  padding: 40px 36px 28px;
}

.login-brand {
  text-align: center;
  margin-bottom: 28px;
}

.login-logo {
  font-size: 48px;
}

.login-brand h1 {
  margin: 8px 0 4px;
  font-size: 24px;
  color: var(--primary-dark);
}

.login-brand p {
  margin: 0;
  color: #b0a08f;
  font-size: 13px;
}

.login-btn {
  width: 100%;
  margin-top: 4px;
  font-size: 16px;
  letter-spacing: 4px;
}

.login-tip {
  margin: 20px 0 0;
  text-align: center;
  font-size: 12px;
  color: #b8aa99;
}
</style>
