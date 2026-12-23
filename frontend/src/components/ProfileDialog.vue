<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { updateProfile, changePassword } from '../api/auth'
import { authState, refreshMe } from '../store/auth'
import { regions, citiesOf, grades } from '../data/curriculum'

const visible = defineModel({ type: Boolean })

const profileForm = reactive({ displayName: '', grade: '', region: '', city: '' })
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirm: '' })
const savingProfile = ref(false)
const savingPassword = ref(false)

const cityOptions = computed(() => citiesOf(profileForm.region))

// 打开弹窗时用当前登录信息初始化表单
watch(visible, (open) => {
  if (!open) return
  const user = authState.user || {}
  Object.assign(profileForm, {
    displayName: user.displayName || '',
    grade: user.grade || '',
    region: user.region || '全国通用',
    city: user.city || ''
  })
  Object.assign(passwordForm, { oldPassword: '', newPassword: '', confirm: '' })
})

async function saveProfile() {
  if (!profileForm.displayName.trim()) {
    ElMessage.warning('请填写姓名')
    return
  }
  savingProfile.value = true
  try {
    await updateProfile({ ...profileForm })
    await refreshMe()
    ElMessage.success('资料已更新 ✅')
    visible.value = false
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    savingProfile.value = false
  }
}

async function savePassword() {
  if (passwordForm.newPassword.length < 6) {
    ElMessage.warning('新密码至少 6 位')
    return
  }
  if (passwordForm.newPassword !== passwordForm.confirm) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  savingPassword.value = true
  try {
    await changePassword(passwordForm.oldPassword, passwordForm.newPassword)
    ElMessage.success('密码修改成功，下次请使用新密码登录 🔐')
    visible.value = false
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    savingPassword.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="🙋 我的资料" width="480px">
    <el-tabs>
      <el-tab-pane label="基本资料">
        <el-form label-width="70px">
          <el-form-item label="账号">
            <el-input :model-value="authState.user?.username" disabled />
          </el-form-item>
          <el-form-item label="姓名">
            <el-input v-model="profileForm.displayName" placeholder="学生姓名" />
          </el-form-item>
          <el-form-item label="年级">
            <el-select v-model="profileForm.grade" clearable placeholder="选择年级">
              <el-option v-for="g in grades" :key="g" :label="g" :value="g" />
            </el-select>
          </el-form-item>
          <el-form-item label="地区">
            <el-select v-model="profileForm.region" placeholder="选择地区">
              <el-option v-for="r in regions" :key="r" :label="r" :value="r" />
            </el-select>
          </el-form-item>
          <el-form-item label="城市">
            <el-select v-model="profileForm.city" clearable placeholder="选择城市">
              <el-option v-for="c in cityOptions" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
        </el-form>
        <div class="dialog-footer">
          <el-button type="primary" :loading="savingProfile" @click="saveProfile">保存资料</el-button>
        </div>
      </el-tab-pane>
      <el-tab-pane label="修改密码">
        <el-form label-width="80px">
          <el-form-item label="原密码">
            <el-input v-model="passwordForm.oldPassword" type="password" show-password placeholder="当前密码" />
          </el-form-item>
          <el-form-item label="新密码">
            <el-input v-model="passwordForm.newPassword" type="password" show-password placeholder="至少 6 位" />
          </el-form-item>
          <el-form-item label="确认密码">
            <el-input v-model="passwordForm.confirm" type="password" show-password placeholder="再输入一次新密码" />
          </el-form-item>
        </el-form>
        <div class="dialog-footer">
          <el-button type="warning" :loading="savingPassword" @click="savePassword">修改密码</el-button>
        </div>
      </el-tab-pane>
    </el-tabs>
  </el-dialog>
</template>

<style scoped>
.dialog-footer {
  display: flex;
  justify-content: flex-end;
}
</style>
