/**
 * 社区模块 API：系统公告 / 反馈与建议 / 站内通知 / 个人资料
 * ------------------------------------------------------
 * 说明：这些功能仅走本地 Spring Boot 接口，不支持云开发模式。
 */
import { request, uploadFile } from '@/utils/serverRequest.js'

// ===== 系统公告 =====

/**
 * 公告列表（公开，无需登录）
 * @param {object} opts { page, size, type: 1系统|2活动|3版本 }
 */
export function listAnnounces({ page = 1, size = 10, type = null } = {}) {
  return request({
    url: '/api/announce/list',
    method: 'GET',
    auth: false,
    data: { page, size, type },
  }).then((res) => ({
    total: res?.total ?? 0,
    list: res?.list || res?.records || [],
  }))
}

/** 公告详情 */
export function getAnnounceDetail(id) {
  return request({
    url: `/api/announce/${id}`,
    method: 'GET',
    auth: false,
  })
}

// ===== 反馈与建议 =====

/**
 * 提交反馈（需登录）
 * @param {object} dto { category: 1建议|2Bug|3数据|4其他, title, content, screenshotUrls }
 */
export function submitFeedback(dto) {
  return request({
    url: '/api/feedback/submit',
    method: 'POST',
    auth: true,
    data: dto,
  })
}

/** 我的反馈列表（需登录） */
export function listMyFeedback({ page = 1, size = 10 } = {}) {
  return request({
    url: '/api/feedback/mine',
    method: 'GET',
    auth: true,
    data: { page, size },
  }).then((res) => ({
    total: res?.total ?? 0,
    list: res?.list || res?.records || [],
  }))
}

// ===== 站内通知（模板驳回 / 下架 / 反馈处理结果等） =====

/**
 * 当前用户的通知列表（需登录）
 * @param {object} opts { page, size, isRead: 0未读|1已读|null全部 }
 */
export function listMyNotifications({ page = 1, size = 10, isRead = null } = {}) {
  // uni.request 对 null 的序列化各端不一致，这里直接不传，后端按"全部"处理
  const params = { page, size }
  if (isRead !== null && isRead !== undefined) params.isRead = isRead
  return request({
    url: '/api/notification/list',
    method: 'GET',
    auth: true,
    data: params,
  }).then((res) => ({
    total: res?.total ?? 0,
    list: res?.list || res?.records || [],
  }))
}

/** 标记单条通知为已读（需登录） */
export function markNotificationRead(id) {
  return request({
    url: `/api/notification/${id}/read`,
    method: 'PUT',
    auth: true,
  })
}

/** 全部通知标记已读（需登录） */
export function markAllNotificationsRead() {
  return request({
    url: '/api/notification/read-all',
    method: 'PUT',
    auth: true,
  })
}

/** 按通知类型批量已读（需登录）；type=4 即系统公告 */
export function markNotificationsReadByType(type) {
  return request({
    url: `/api/notification/read-type/${type}`,
    method: 'PUT',
    auth: true,
  })
}

/**
 * 用户打开「系统公告」页时调用：把公告类通知（type=4）全部置为已读，
 * 首页头像和「我的通知」的小红点随之熄灭。失败不阻塞公告浏览。
 */
export function markAnnouncementNotificationsRead() {
  return markNotificationsReadByType(4).catch(() => {})
}

/**
 * 当前用户未读通知数（需登录）
 * 「我的通知」不展示系统公告，所以这里只统计非公告未读（notificationUnread），
 * 避免顶部出现"未读 3 条"但列表里一条都没有。
 */
export function getUnreadNotificationCount() {
  return request({
    url: '/api/notification/unread-count',
    method: 'GET',
    auth: true,
  }).then((res) => Number(res?.notificationUnread ?? res?.unread ?? 0))
}

// ===== 个人资料 =====

/**
 * 获取当前登录用户的个人资料（需登录）
 * 返回字段：id, username, emailMasked, emailBound, avatarUrl, phone, gender, birthday,
 *           totalTrainDays, totalVolumeKg, registerTime
 */
export function getMyProfile() {
  return request({
    url: '/api/user/profile',
    method: 'GET',
    auth: true,
  })
}

/**
 * 修改当前登录用户的个人资料（需登录）
 * @param {object} patch { avatarUrl?, phone?, gender?, birthday? }
 */
export function updateMyProfile(patch) {
  return request({
    url: '/api/user/profile',
    method: 'PUT',
    auth: true,
    data: patch,
  })
}

/**
 * 绑定 / 更换邮箱（需登录）
 * 后端只回传脱敏邮箱（1*********@qq.com）
 * 已绑定过邮箱时属于换绑，必须同时传原绑定邮箱 oldEmail 验证身份。
 * @param {string} email 新邮箱（完整地址）
 * @param {string} [oldEmail] 原绑定邮箱（完整地址，换绑时必填）
 */
export function bindEmail(email, oldEmail) {
  const data = { email }
  if (oldEmail) data.oldEmail = oldEmail
  return request({
    url: '/api/user/email',
    method: 'POST',
    auth: true,
    data,
  })
}

/**
 * 修改用户名（需登录，且必须已绑定邮箱）
 * @param {object} dto { newUsername, email } email 为完整绑定邮箱
 */
export function changeUsername({ newUsername, email }) {
  return request({
    url: '/api/user/username',
    method: 'PUT',
    auth: true,
    data: { newUsername, email },
  })
}

/**
 * 修改密码（需登录，且必须已绑定邮箱）
 * @param {object} dto { email, newPassword, confirmPassword }
 */
export function changePassword({ email, newPassword, confirmPassword }) {
  return request({
    url: '/api/user/password',
    method: 'PUT',
    auth: true,
    data: { email, newPassword, confirmPassword },
  })
}

/**
 * 上传当前用户头像（multipart/form-data，需登录）
 * @param {string} filePath 本地临时图片路径
 * @returns {Promise<string>} 后端返回的头像相对路径 /avatars/xxx.png
 */
export function uploadMyAvatar(filePath) {
  return uploadFile({
    url: '/api/user/avatar',
    filePath,
    name: 'file',
    auth: true,
  })
}

export default {
  listAnnounces,
  getAnnounceDetail,
  submitFeedback,
  listMyFeedback,
  listMyNotifications,
  markNotificationRead,
  markAllNotificationsRead,
  markNotificationsReadByType,
  markAnnouncementNotificationsRead,
  getUnreadNotificationCount,
  getMyProfile,
  updateMyProfile,
  bindEmail,
  changeUsername,
  changePassword,
  uploadMyAvatar,
}
