import request, { cachedGet } from '@/utils/request'

// 列表：短缓存 3 秒 + 并发去重（翻页/重复点击不会重复打后端）
export function getUserList(params) {
  return cachedGet('/admin/user/list', { params }, 3000)
}

export function getUserDetail(id) {
  return cachedGet(`/admin/user/${id}`, {}, 5000)
}

/** 用户画像页：训练统计图（30天累计容量趋势 + 部位饼图 + 4大核心指标） */
export function getUserTrainingStats(id) {
  return cachedGet(`/admin/user/${id}/training-stats`, {}, 10000)
}

/** 用户画像页：分页查该用户分享的模板（不区分审核状态） */
export function getUserShareTemplates(id, params) {
  return cachedGet(`/admin/user/${id}/share-templates`, { params }, 3000)
}

export function banUser(id) {
  return request({ url: `/admin/user/${id}/ban`, method: 'put' })
}

export function unbanUser(id) {
  return request({ url: `/admin/user/${id}/unban`, method: 'put' })
}

/** 删除用户（后端逻辑删除：sys_user.deleted=1，账号从列表与登录中消失，关联数据保留） */
export function deleteUser(id) {
  return request({ url: `/admin/user/${id}`, method: 'delete' })
}

export function getTodayNew() {
  return cachedGet('/admin/user/today-new', {}, 10000)
}
