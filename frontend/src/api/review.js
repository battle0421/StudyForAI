import { createHttp } from './client'

const http = createHttp(300000)

/** 上传作业图片并获取批改结果（结构化：items + 知识点关联 + 薄弱点汇总） */
export function reviewHomework({ provider, images, subject, grade, semester, note }, config = {}) {
  const formData = new FormData()
  images.forEach((image) => formData.append('images', image))
  if (provider) formData.append('provider', provider)
  if (subject) formData.append('subject', subject)
  if (grade) formData.append('grade', grade)
  if (semester) formData.append('semester', semester)
  if (note) formData.append('note', note)

  return http.post('/review', formData, config).then((res) => res.data)
}

/** 当前学生的最近批改历史 */
export function fetchReviewHistory(limit = 20) {
  return http.get('/review/history', { params: { limit } }).then((res) => res.data)
}

/** 批改记录详情（含题目明细与知识点关联） */
export function fetchReviewDetail(id) {
  return http.get(`/review/${id}`).then((res) => res.data)
}
