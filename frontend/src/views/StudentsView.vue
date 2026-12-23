<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listStudents, createStudent, updateStudent, deleteStudent, resetStudentPassword
} from '../api/auth'
import { regions, citiesOf, grades } from '../data/curriculum'

const loading = ref(false)
const students = ref([])

async function load() {
  loading.value = true
  try {
    students.value = await listStudents()
  } catch (error) {
    ElMessage.error('加载学生列表失败：' + error.message)
  } finally {
    loading.value = false
  }
}

onMounted(load)

// ---------- 新增 / 编辑弹窗 ----------
const dialogVisible = ref(false)
const editingId = ref(null) // null = 新增
const saving = ref(false)
const form = reactive({
  username: '',
  displayName: '',
  password: '',
  grade: '三年级',
  region: '全国通用',
  city: ''
})

const cityOptions = computed(() => citiesOf(form.region))

const dialogTitle = computed(() => (editingId.value ? '✏️ 编辑学生' : '➕ 新增学生'))

function openCreate() {
  editingId.value = null
  Object.assign(form, {
    username: '', displayName: '', password: '',
    grade: '三年级', region: '全国通用', city: cityOptions.value[0] || ''
  })
  dialogVisible.value = true
}

function openEdit(student) {
  editingId.value = student.id
  Object.assign(form, {
    username: student.username,
    displayName: student.displayName,
    password: '',
    grade: student.grade || '三年级',
    region: student.region || '全国通用',
    city: student.city || cityOptions.value[0] || ''
  })
  dialogVisible.value = true
}

async function save() {
  if (editingId.value === null && !/^[a-zA-Z0-9_]{3,32}$/.test(form.username.trim())) {
    ElMessage.warning('账号只能包含字母、数字、下划线，长度 3~32 位')
    return
  }
  if (!form.displayName.trim()) {
    ElMessage.warning('请填写学生姓名')
    return
  }
  if (editingId.value === null && form.password.length < 6) {
    ElMessage.warning('初始密码至少 6 位')
    return
  }
  saving.value = true
  try {
    if (editingId.value === null) {
      await createStudent({ ...form, username: form.username.trim() })
      ElMessage.success(`学生「${form.displayName}」创建成功 🎉`)
    } else {
      await updateStudent(editingId.value, { ...form, username: form.username })
      ElMessage.success('学生信息已更新')
    }
    dialogVisible.value = false
    load()
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    saving.value = false
  }
}

// ---------- 删除 / 重置密码 ----------
async function remove(student) {
  try {
    await ElMessageBox.confirm(
      `删除学生「${student.displayName || student.username}」后，其账号与全部知识树数据将被清除，确定删除吗？`,
      '⚠️ 删除学生',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await deleteStudent(student.id)
    ElMessage.success('学生已删除')
    load()
  } catch (error) {
    ElMessage.error(error.message)
  }
}

async function resetPassword(student) {
  try {
    const { value } = await ElMessageBox.prompt(
      `为学生「${student.displayName || student.username}」设置新密码（至少 6 位）：`,
      '🔑 重置密码',
      {
        confirmButtonText: '重置',
        cancelButtonText: '取消',
        inputType: 'password',
        inputPattern: /^.{6,}$/,
        inputErrorMessage: '密码至少 6 位'
      }
    )
    await resetStudentPassword(student.id, value)
    ElMessage.success('密码已重置')
  } catch (error) {
    if (error !== 'cancel' && error?.message) ElMessage.error(error.message)
  }
}
</script>

<template>
  <div class="students-page">
    <div class="page-head">
      <div>
        <h2>👨‍🎓 学生管理</h2>
        <p>每个学生拥有独立的登录账号和知识树数据</p>
      </div>
      <el-button type="primary" size="large" @click="openCreate">➕ 新增学生</el-button>
    </div>

    <el-table v-loading="loading" :data="students" stripe class="student-table">
      <el-table-column prop="username" label="账号" min-width="120" />
      <el-table-column prop="displayName" label="姓名" min-width="110" />
      <el-table-column prop="grade" label="年级" width="110">
        <template #default="{ row }">{{ row.grade || '-' }}</template>
      </el-table-column>
      <el-table-column label="地区" min-width="130">
        <template #default="{ row }">
          {{ [row.region, row.city].filter(Boolean).join(' · ') || '-' }}
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" width="150" />
      <el-table-column label="操作" width="220" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" type="warning" @click="resetPassword(row)">重置密码</el-button>
          <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <div class="empty-tip">还没有学生账号，点击右上角「新增学生」创建吧 🌱</div>
      </template>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="460px">
      <el-form label-width="80px">
        <el-form-item label="账号">
          <el-input
            v-model="form.username"
            :disabled="editingId !== null"
            placeholder="学号或英文账号，3~32 位字母/数字/下划线"
          />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="form.displayName" placeholder="学生姓名" />
        </el-form-item>
        <el-form-item :label="editingId === null ? '初始密码' : '新密码'">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            :placeholder="editingId === null ? '至少 6 位' : '留空表示不修改密码'"
          />
        </el-form-item>
        <el-form-item label="年级">
          <el-select v-model="form.grade" placeholder="选择年级">
            <el-option v-for="g in grades" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="地区">
          <el-select v-model="form.region" placeholder="选择地区">
            <el-option v-for="r in regions" :key="r" :label="r" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="城市">
          <el-select v-model="form.city" clearable placeholder="选择城市">
            <el-option v-for="c in cityOptions" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.students-page {
  background: #fff;
  border-radius: 16px;
  border: 2px solid #ffe3c2;
  padding: 24px;
}

.page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
}

.page-head h2 {
  margin: 0 0 4px;
  color: var(--primary-dark);
}

.page-head p {
  margin: 0;
  font-size: 13px;
  color: #b0a08f;
}

.student-table {
  border-radius: 12px;
}

.empty-tip {
  padding: 32px 0;
  color: #b8aa99;
}
</style>
