/**
 * 站内通知 - 主包侧轻量接口
 * ------------------------------------------------------
 * 首页右上角头像与个人弹窗（MoreMenu）的小红点要频繁读取未读数，
 * 这里单独抽一个主包可用的方法，避免主包页面反向引用分包里的 serverCommunity.js。
 *
 * 两类红点：
 *   - total        全部未读（模板驳回/下架、反馈回复、系统公告…）→ 我的通知、右上角头像
 *   - announcement 仅系统公告未读（type=4）→ 系统公告入口
 *
 * 微信小程序端受 https 域名白名单限制，只有用户显式配置了自定义服务器地址
 * （本地 / 局域网调试后端）时才去查询，避免每次轮询都发一个必然失败的请求。
 */
import { request } from '@/utils/serverRequest.js'
import { isLoggedIn } from '@/utils/serverBackup.js'
import { getCustomServerUrl } from '@/utils/serverConfig.js'

const ZERO = { total: 0, announcement: 0 }

/**
 * 未读汇总（一次请求拿两个数，避免轮询时打两次接口）
 * @returns {Promise<{total:number, announcement:number}>}
 */
export function fetchNoticeUnread() {
  if (!isLoggedIn()) return Promise.resolve({ ...ZERO })

  // #ifdef MP-WEIXIN
  if (!getCustomServerUrl()) return Promise.resolve({ ...ZERO })
  // #endif

  return request({
      url: '/api/notification/unread-count',
      method: 'GET',
      auth: true,
    })
    .then((res) => ({
      total: Number(res?.unread ?? 0),
      announcement: Number(res?.announcementUnread ?? 0),
    }))
    .catch(() => ({ ...ZERO }))
}

/**
 * 当前用户未读通知总数（含系统公告），兼容旧调用。
 * @returns {Promise<number>}
 */
export function fetchUnreadNotificationCount() {
  return fetchNoticeUnread().then((s) => s.total)
}
