import { createHttp } from './client'

const http = createHttp(300000)

/** 上传作业图片并获取批改结果 */
export function reviewHomework({ provider, images, subject, grade, note }, config = {}) {
  const formData = new FormData()
  images.forEach((image) => formData.append('images', image))
  if (provider) formData.append('provider', provider)
  if (subject) formData.append('subject', subject)
  if (grade) formData.append('grade', grade)
  if (note) formData.append('note', note)

  return http.post('/review', formData, config).then((res) => res.data)
}
