import { SERVER_BASE_URL, getServerBaseUrl } from '@/utils/serverConfig.js'

/**
 * uni.request 统一封装（小程序 / H5 / App 通用）
 * - 自动拼接 baseUrl
 * - 自动携带 JWT（accessToken）
 * - 401 时尝试用 refreshToken 刷新并重放原请求，失败则清登录态
 * - 响应按后端 Result<T> 统一解包：成功返回 data，失败 Promise.reject(msg)
 */

const TOKEN_KEYS = {
  ACCESS: 'fitnote_access_token',
  REFRESH: 'fitnote_refresh_token',
  USER: 'fitnote_user_info',
}
const AVATAR_CACHE_KEY = 'fitnote_avatar_cache'
const AVATAR_IMAGE_CACHE_KEY = 'fitnote_avatar_image_cache'
const PROFILE_CACHE_KEY = 'fitnote_profile_cache'

/** 单张 base64 头像缓存体积上限（data URL 字符串长度，约 600KB），超限不缓存，避免撑爆本地 storage */
const MAX_AVATAR_CACHE_BYTES = 600 * 1024

export function getAccessToken() {
  return uni.getStorageSync(TOKEN_KEYS.ACCESS) || ''
}
export function getRefreshToken() {
  return uni.getStorageSync(TOKEN_KEYS.REFRESH) || ''
}
export function setTokens({ accessToken, refreshToken, user }) {
  if (accessToken) uni.setStorageSync(TOKEN_KEYS.ACCESS, accessToken)
  if (refreshToken) uni.setStorageSync(TOKEN_KEYS.REFRESH, refreshToken)
  if (user) {
    // 只合并非 undefined/null 字段：避免字段缺失（JSON 中表现为 null）的服务端
    // 响应把本地已保存的昵称、头像等覆盖掉，导致头像“自动消失”。
    // 服务器明确返回空字符串（表示用户确实没有该字段）时仍会正常覆盖。
    const cur = uni.getStorageSync(TOKEN_KEYS.USER) || {}
    const cleanUser = {}
    Object.keys(user).forEach((k) => {
      const v = user[k]
      if (v !== undefined && v !== null) cleanUser[k] = v
    })
    const next = Object.assign({}, cur, cleanUser)
    uni.setStorageSync(TOKEN_KEYS.USER, next)
    if (cleanUser.avatarUrl) uni.setStorageSync(AVATAR_CACHE_KEY, cleanUser.avatarUrl)
  }
}
export function clearAuth() {
  uni.removeStorageSync(TOKEN_KEYS.ACCESS)
  uni.removeStorageSync(TOKEN_KEYS.REFRESH)
  uni.removeStorageSync(TOKEN_KEYS.USER)
  uni.removeStorageSync(AVATAR_CACHE_KEY)
  uni.removeStorageSync(AVATAR_IMAGE_CACHE_KEY)
}
export function clearTokens() {
  uni.removeStorageSync(TOKEN_KEYS.ACCESS)
  uni.removeStorageSync(TOKEN_KEYS.REFRESH)
}
export function getCurrentUser() {
  return uni.getStorageSync(TOKEN_KEYS.USER) || null
}

/**
 * 局部更新当前登录用户信息（合并写入），用于个人资料修改后刷新本地登录态。
 * @param {object} patch 需要覆盖的字段，如 { username, avatarUrl, emailMasked }
 * @returns {object} 更新后的 user
 */
export function updateCurrentUser(patch) {
  const cur = uni.getStorageSync(TOKEN_KEYS.USER) || {}
  const next = Object.assign({}, cur)
  // 跳过 undefined/null 字段：请求结果里缺失的字段不覆盖本地已有值（如头像）
  Object.keys(patch || {}).forEach((k) => {
    const v = patch[k]
    if (v !== undefined && v !== null) next[k] = v
  })
  uni.setStorageSync(TOKEN_KEYS.USER, next)
  if (patch && patch.avatarUrl) {
    uni.setStorageSync(AVATAR_CACHE_KEY, patch.avatarUrl)
  }
  return next
}
export function getCachedAvatarUrl() {
  return uni.getStorageSync(AVATAR_CACHE_KEY) || ''
}

/**
 * 缓存头像图片为base64（用于离线显示）
 * @param {string} url 头像URL
 * @param {string} base64 头像图片的base64数据
 */
export function cacheAvatarImage(url, base64) {
  try {
    if (!url || !base64) return
    // 超过体积上限不缓存：图片仍可正常显示，只是不做离线兜底，
    // 防止大 base64 撑爆本地 storage 导致整体写入失败、缓存被静默清空
    if (base64.length > MAX_AVATAR_CACHE_BYTES) return
    const cache = uni.getStorageSync(AVATAR_IMAGE_CACHE_KEY) || {}
    cache[url] = {
      data: base64,
      timestamp: Date.now(),
    }
    // 限制缓存数量，最多保留5个头像（按时间 LRU 淘汰最旧；
    // 头像重新上传后 URL 变化，旧 key 自然被挤出）
    const keys = Object.keys(cache)
    if (keys.length > 5) {
      keys.sort((a, b) => cache[a].timestamp - cache[b].timestamp)
      const toRemove = keys.slice(0, keys.length - 5)
      toRemove.forEach(k => delete cache[k])
    }
    uni.setStorageSync(AVATAR_IMAGE_CACHE_KEY, cache)
  } catch (e) {
    console.warn('缓存头像图片失败:', e)
  }
}

/**
 * 获取缓存的头像图片base64
 * @param {string} url 头像URL
 * @returns {string|null} base64数据或null
 */
export function getCachedAvatarImage(url) {
  try {
    const cache = uni.getStorageSync(AVATAR_IMAGE_CACHE_KEY) || {}
    const entry = cache[url]
    if (!entry || !entry.data) return null
    // 头像缓存不再按时间过期：头像本身很少变更，只要数量不超上限（LRU 淘汰）就保留，
    // 保证离线 / 服务器文件丢失时本地 base64 始终可兜底显示
    return entry.data
  } catch (e) {
    return null
  }
}

/**
 * 删除单条头像 base64 缓存（图片加载失败后清理失效条目，避免反复重试）
 * @param {string} url 头像URL
 */
export function removeCachedAvatarImage(url) {
  try {
    if (!url) return
    const cache = uni.getStorageSync(AVATAR_IMAGE_CACHE_KEY) || {}
    if (cache[url]) {
      delete cache[url]
      uni.setStorageSync(AVATAR_IMAGE_CACHE_KEY, cache)
    }
  } catch (e) {
    console.warn('删除头像缓存失败:', e)
  }
}

/**
 * 下载头像到临时文件（兼容微信云存储 cloud:// 文件ID）
 * - cloud:// 必须用 wx.cloud.downloadFile（uni.downloadFile 不支持 cloud 协议）
 * - 其余 URL 用 uni.downloadFile
 * @param {string} url
 * @returns {Promise<string>} 临时文件路径
 */
async function _downloadAvatarTempPath(url) {
  // #ifdef MP-WEIXIN
  if (/^cloud:\/\//i.test(url) && wx.cloud && typeof wx.cloud.downloadFile === 'function') {
    return new Promise((resolve, reject) => {
      wx.cloud.downloadFile({
        fileID: url,
        success: (res) => {
          if (res && res.tempFilePath) resolve(res.tempFilePath)
          else reject(new Error('CLOUD_DOWNLOAD_EMPTY'))
        },
        fail: (err) => reject(new Error((err && err.errMsg) || 'CLOUD_DOWNLOAD_FAIL')),
      })
    })
  }
  // #endif
  return new Promise((resolve, reject) => {
    uni.downloadFile({
      url: resolveAvatarUrl(url),
      success: (res) => {
        if (res.statusCode === 200) resolve(res.tempFilePath)
        else reject(new Error('DOWNLOAD_' + res.statusCode))
      },
      fail: (err) => reject(new Error(err.errMsg || 'DOWNLOAD_FAIL')),
    })
  })
}

/**
 * 根据头像 URL 后缀推断图片 MIME 类型（用于拼 data URL）
 * @param {string} url
 * @returns {string}
 */
function guessImageMime(url) {
  const s = String(url || '').toLowerCase()
  if (/\.(jpe?g|jfif)(\?|$)/.test(s)) return 'image/jpeg'
  if (/\.gif(\?|$)/.test(s)) return 'image/gif'
  if (/\.webp(\?|$)/.test(s)) return 'image/webp'
  if (/\.svg(\?|$)/.test(s)) return 'image/svg+xml'
  return 'image/png'
}

/**
 * 下载头像图片并缓存为base64（用于离线显示）
 * @param {string} url 头像URL
 * @returns {Promise<string>} base64数据
 */
export async function downloadAndCacheAvatar(url) {
  if (!url) return ''
  
  // 先检查缓存
  const cached = getCachedAvatarImage(url)
  if (cached) return cached
  
  try {
    // 如果是base64直接返回
    if (/^data:image\//i.test(url)) {
      cacheAvatarImage(url, url)
      return url
    }
    
    // 转换为base64（data URL），各端读取方式不同
    let base64
    let tempPath = ''
    // #ifdef H5
    // H5 端没有文件系统 API（uni.getFileSystemManager 不存在），
    // 也无法读取 uni.downloadFile 返回的 blob 临时路径，
    // 改为 fetch 本地 blob + FileReader 读取为 data URL（含正确 MIME）。
    tempPath = await _downloadAvatarTempPath(url)
    const blobResp = await fetch(tempPath)
    if (!blobResp.ok) throw new Error('DOWNLOAD_' + blobResp.status)
    const blob = await blobResp.blob()
    base64 = await new Promise((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(reader.result)
      reader.onerror = () => reject(new Error('FILE_READ_FAIL'))
      reader.readAsDataURL(blob)
    })
    // #endif
    // #ifdef MP-WEIXIN
    // 微信小程序：cloud:// 走 wx.cloud.downloadFile，普通 URL 走 uni.downloadFile，
    // 再用文件系统 API 读取为 base64
    tempPath = await _downloadAvatarTempPath(url)
    base64 = await new Promise((resolve, reject) => {
      const fs = wx.getFileSystemManager()
      fs.readFile({
        filePath: tempPath,
        encoding: 'base64',
        success: (r) => resolve('data:image/png;base64,' + r.data),
        fail: reject,
      })
    })
    // #endif
    // #ifndef H5 || MP-WEIXIN
    // App 端：不依赖文件系统 API 与下载临时文件（各版本兼容性更稳），
    // 直接用 uni.request 以二进制下载并转 base64
    base64 = await new Promise((resolve, reject) => {
      uni.request({
        url: resolveAvatarUrl(url),
        responseType: 'arraybuffer',
        success: (r) => {
          if (r.statusCode !== 200) return reject(new Error('DOWNLOAD_' + r.statusCode))
          resolve('data:' + guessImageMime(url) + ';base64,' + uni.arrayBufferToBase64(r.data))
        },
        fail: (err) => reject(new Error(err.errMsg || 'DOWNLOAD_FAIL')),
      })
    })
    // #endif
    
    // 缓存
    cacheAvatarImage(url, base64)
    return base64
  } catch (e) {
    console.warn('下载头像图片失败:', url, e && (e.message || e), e)
    return ''
  }
}

/**
 * 缓存个人资料数据（用于离线显示）
 * @param {object} profile 个人资料对象
 */
export function cacheProfile(profile) {
  try {
    if (!profile) return
    uni.setStorageSync(PROFILE_CACHE_KEY, {
      data: profile,
      timestamp: Date.now(),
    })
  } catch (e) {
    console.warn('缓存个人资料失败:', e)
  }
}

/**
 * 获取缓存的个人资料数据
 * @returns {object|null} 个人资料对象或null
 */
export function getCachedProfile() {
  try {
    const cache = uni.getStorageSync(PROFILE_CACHE_KEY)
    if (!cache) return null
    // 缓存有效期24小时
    if (Date.now() - cache.timestamp > 24 * 60 * 60 * 1000) {
      uni.removeStorageSync(PROFILE_CACHE_KEY)
      return null
    }
    return cache.data
  } catch (e) {
    return null
  }
}

function buildUrl(url) {
  if (/^https?:\/\//i.test(url)) return url
  const base = getServerBaseUrl().replace(/\/$/, '')
  const path = url.startsWith('/') ? url : `/${url}`
  return `${base}${path}`
}

let isRefreshing = false
let pendingQueue = []

async function refreshTokenIfNeeded() {
  if (isRefreshing) {
    return new Promise((resolve, reject) => {
      pendingQueue.push({ resolve, reject })
    })
  }
  isRefreshing = true
  try {
    const rt = getRefreshToken()
    if (!rt) throw new Error('NO_REFRESH_TOKEN')
    const res = await uni.request({
      url: buildUrl('/api/auth/refresh'),
      method: 'POST',
      header: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${rt}`,
      },
    })
    const body = res.data || {}
    if (body.code !== 200 || !body.data) {
      throw new Error(body.message || 'REFRESH_FAILED')
    }
    // 后端 TokenRefreshVO：{ token, expiresIn }（无独立 refreshToken，复用同一 token）
    const newToken = body.data.token || body.data.accessToken
    if (!newToken) throw new Error('REFRESH_NO_TOKEN')
    setTokens({ accessToken: newToken, refreshToken: newToken })
    pendingQueue.forEach(q => q.resolve(newToken))
    pendingQueue = []
    return newToken
  } catch (e) {
    pendingQueue.forEach(q => q.reject(e))
    pendingQueue = []
    // 仅清除 token，保留用户信息（头像、昵称等），避免刷新令牌失败导致头像消失
    if (e.message !== 'NO_REFRESH_TOKEN') {
      clearTokens()
    }
    throw e
  } finally {
    isRefreshing = false
  }
}

/**
 * 通用请求方法
 * @param {object} opts
 * @param {string} opts.url
 * @param {'GET'|'POST'|'PUT'|'DELETE'} [opts.method='GET']
 * @param {object} [opts.data]
 * @param {object} [opts.header]
 * @param {boolean} [opts.auth=true] 是否携带 token
 * @param {number} [opts.timeout=30000]
 */
export function request({
  url,
  method = 'GET',
  data,
  header = {},
  auth = true,
  timeout = 30000,
}) {
  const doRequest = (accessToken) => {
    const headers = {
      'Content-Type': 'application/json',
      ...header,
    }
    if (auth && accessToken) {
      headers.Authorization = `Bearer ${accessToken}`
    }
    return new Promise((resolve, reject) => {
      uni.request({
        url: buildUrl(url),
        method,
        data,
        header: headers,
        timeout,
        success: async (res) => {
          const body = res.data || {}
          // Result<T> 结构：{ code, message, data }
          if (body && typeof body === 'object' && 'code' in body) {
            if (body.code === 200) {
              resolve(body.data)
            } else if (body.code === 401) {
              // token 过期或未授权：尝试刷新一次再重放
              if (auth && !url.includes('/api/auth/refresh')) {
                try {
                  const newAt = await refreshTokenIfNeeded()
                  const retryRes = await request({ url, method, data, header, auth, timeout, _skipRefresh: true })
                  return resolve(retryRes)
                } catch (e) {
                  return reject(new Error(body.message || 'UNAUTHORIZED'))
                }
              }
              reject(new Error(body.message || 'UNAUTHORIZED'))
            } else if (body.code === 403) {
              reject(new Error(body.message || 'FORBIDDEN'))
            } else {
              reject(new Error(body.message || 'REQUEST_FAIL'))
            }
          } else {
            // 兼容非 Result 结构
            resolve(body)
          }
        },
        fail: (err) => {
          reject(new Error(err.errMsg || 'NETWORK_ERROR'))
        },
      })
    })
  }

  if (!auth) return doRequest('')

  const at = getAccessToken()
  if (at) return doRequest(at)
  // 无 accessToken，先尝试刷新
  return refreshTokenIfNeeded().then(newAt => doRequest(newAt)).catch((e) => {
    // 刷新失败，直接拒绝（不发送无 token 请求）
    throw new Error('UNAUTHORIZED')
  })
}

/**
 * 上传文件到 Spring Boot 后端（multipart/form-data）
 * @param {object} opts
 * @param {string} opts.url
 * @param {string} opts.filePath 本地文件路径（临时文件）
 * @param {string} [opts.name='file'] form-data 字段名
 * @param {object} [opts.formData] 额外表单字段
 * @param {boolean} [opts.auth=true]
 */
export function uploadFile({
  url,
  filePath,
  name = 'file',
  formData = {},
  auth = true,
}) {
  return new Promise((resolve, reject) => {
    const header = {}
    if (auth) {
      const at = getAccessToken()
      if (at) header.Authorization = `Bearer ${at}`
    }
    uni.uploadFile({
      url: buildUrl(url),
      filePath,
      name,
      formData,
      header,
      success: (res) => {
        let body
        try {
          body = typeof res.data === 'string' ? JSON.parse(res.data) : res.data
        } catch (e) {
          return reject(new Error('UPLOAD_RESPONSE_INVALID'))
        }
        if (body && body.code === 200) {
          resolve(body.data)
        } else {
          reject(new Error(body?.message || 'UPLOAD_FAIL'))
        }
      },
      fail: (err) => reject(new Error(err.errMsg || 'UPLOAD_NETWORK_ERROR')),
    })
  })
}

/**
 * 下载文件（返回 tempFilePath）
 */
export function downloadFile({ url, auth = true }) {
  return new Promise((resolve, reject) => {
    const header = {}
    if (auth) {
      const at = getAccessToken()
      if (at) header.Authorization = `Bearer ${at}`
    }
    uni.downloadFile({
      url: buildUrl(url),
      header,
      success: (res) => {
        if (res.statusCode === 200) resolve(res.tempFilePath)
        else reject(new Error('DOWNLOAD_' + res.statusCode))
      },
      fail: (err) => reject(new Error(err.errMsg || 'DOWNLOAD_NETWORK_ERROR')),
    })
  })
}

/**
 * 统一解析头像 URL（多端兼容）
 * ------------------------------------------------------
 * 支持的输入类型：
 *   1. 相对路径 /avatars/xxx.png → 拼 SERVER_BASE_URL（服务器本地模式）
 *   2. http://xxx / https://xxx → 直接返回
 *   3. cloud://xxx（微信云存储 fileID）→ 直接返回（小程序 <image> 原生支持）
 *   4. wxfile://xxx（小程序本地临时文件）→ 直接返回
 *   5. /static/xxx（项目内静态资源）→ 直接返回（uni-app 静态路径规范）
 *   6. data:image/xxx;base64,... → 直接返回
 * @param {string} url
 * @returns {string}
 */
export function resolveAvatarUrl(url) {
  if (!url) return ''
  const s = String(url).trim()
  if (!s) return ''
  // 绝对协议/内联资源：直接放行
  if (/^(https?:\/\/|cloud:\/\/|wxfile:\/\/|data:image\/)/i.test(s)) return s
  // uni-app 静态资源路径（/static/xxx 或 /@/static/xxx）直接放行
  if (/^\/(@\/)?static\//i.test(s)) return s
  // 其余作为相对路径，拼 SERVER_BASE_URL
  const base = getServerBaseUrl().replace(/\/$/, '')
  const path = s.startsWith('/') ? s : '/' + s
  return base + path
}

export default {
  request,
  uploadFile,
  downloadFile,
  getAccessToken,
  getRefreshToken,
  setTokens,
  clearAuth,
  clearTokens,
  getCurrentUser,
  updateCurrentUser,
  getCachedAvatarUrl,
  getCachedAvatarImage,
  removeCachedAvatarImage,
  resolveAvatarUrl,
  SERVER_BASE_URL,
}
