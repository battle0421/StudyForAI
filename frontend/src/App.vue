<script setup>
import { computed, ref } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authState, isAdmin, clearSession } from './store/auth'
import ProfileDialog from './components/ProfileDialog.vue'

const route = useRoute()
const router = useRouter()
const profileVisible = ref(false)

const isLoginPage = computed(() => route.path === '/login')

// 后续功能上线后把 disabled 去掉并配置路由
const menus = computed(() => {
  const items = [
    { path: '/chat', label: 'AI 答疑', disabled: false },
    { path: '/knowledge', label: '知识树', disabled: false },
    { path: '/practice', label: '出题练习', disabled: true },
    { path: '/review', label: '作业批改', disabled: false },
    { path: '/plan', label: '学习计划', disabled: true }
  ]
  if (isAdmin.value) items.push({ path: '/students', label: '学生管理', disabled: false })
  return items
})

const userInitial = computed(() => {
  const name = authState.user?.displayName || authState.user?.username || '?'
  return name.charAt(0).toUpperCase()
})

function onUserCommand(command) {
  if (command === 'profile') {
    profileVisible.value = true
  } else if (command === 'logout') {
    clearSession()
    ElMessage.success('已退出登录，下次见 👋')
    router.push('/login')
  }
}
</script>

<template>
  <el-container class="layout">
    <el-header class="header">
      <div class="brand">
        <span class="logo">📚</span>
        <div>
          <h1>AI 学习小助手</h1>
          <p>陪孩子一起快乐学习</p>
        </div>
      </div>
      <el-menu
        v-if="!isLoginPage"
        mode="horizontal"
        :default-active="route.path"
        :ellipsis="false"
        router
        class="nav"
      >
        <el-menu-item
          v-for="m in menus"
          :key="m.path"
          :index="m.path"
          :disabled="m.disabled"
        >
          {{ m.label }}
          <el-tag v-if="m.disabled" size="small" type="info" class="soon">敬请期待</el-tag>
        </el-menu-item>
      </el-menu>
      <el-dropdown v-if="authState.user" trigger="click" @command="onUserCommand">
        <div class="user-area">
          <span class="user-avatar">{{ userInitial }}</span>
          <div class="user-meta">
            <span class="user-name">{{ authState.user.displayName || authState.user.username }}</span>
            <el-tag size="small" :type="isAdmin ? 'warning' : 'success'" effect="plain">
              {{ isAdmin ? '管理员' : '学生' }}
            </el-tag>
          </div>
        </div>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="profile">🙋 我的资料</el-dropdown-item>
            <el-dropdown-item command="logout" divided>🚪 退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </el-header>
    <el-main class="main" :class="{ wide: route.meta.wide, full: route.meta.full }">
      <RouterView />
    </el-main>
    <ProfileDialog v-model="profileVisible" />
  </el-container>
</template>

<style scoped>
.layout {
  min-height: 100vh;
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 72px;
  background: #fff;
  border-bottom: 2px solid #ffe3c2;
  padding: 0 24px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
}

.logo {
  font-size: 32px;
}

.brand h1 {
  margin: 0;
  font-size: 20px;
  color: var(--primary-dark);
}

.brand p {
  margin: 0;
  font-size: 12px;
  color: #b0a08f;
}

.nav {
  border-bottom: none;
}

.soon {
  margin-left: 6px;
}

.main {
  max-width: 960px;
  width: 100%;
  margin: 0 auto;
  padding: 20px;
}

.main.wide {
  max-width: 1500px;
}

.main.full {
  max-width: none;
  padding: 0;
}

.user-area {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  padding: 6px 10px;
  border-radius: 12px;
  transition: background 0.2s;
}

.user-area:hover {
  background: #fff4e2;
}

.user-avatar {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: linear-gradient(135deg, #f6a54c, #f0821e);
  color: #fff;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.user-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.user-name {
  font-size: 14px;
  font-weight: 600;
  color: #5b4632;
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>