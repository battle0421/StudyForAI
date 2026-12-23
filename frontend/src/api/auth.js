import { createHttp } from './client'

const http = createHttp(15000)

/** 登录：返回 {token, user} */
export function login(username, password) {
  return http.post('/auth/login', { username, password }).then((res) => res.data)
}

/** 获取当前登录用户 */
export function fetchMe() {
  return http.get('/auth/me').then((res) => res.data)
}

/** 修改本人资料 */
export function updateProfile(profile) {
  return http.put('/auth/me', profile).then((res) => res.data)
}

/** 本人修改密码 */
export function changePassword(oldPassword, newPassword) {
  return http.post('/auth/me/password', { oldPassword, newPassword }).then((res) => res.data)
}

// ---------- 学生管理（仅管理员） ----------
export function listStudents() {
  return http.get('/students').then((res) => res.data)
}

export function createStudent(student) {
  return http.post('/students', student).then((res) => res.data)
}

export function updateStudent(id, student) {
  return http.put(`/students/${id}`, student).then((res) => res.data)
}

export function deleteStudent(id) {
  return http.delete(`/students/${id}`).then((res) => res.data)
}

export function resetStudentPassword(id, newPassword) {
  return http.post(`/students/${id}/password`, { newPassword }).then((res) => res.data)
}
