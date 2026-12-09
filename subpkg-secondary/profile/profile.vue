<!--
  页面：个人资料（我的）
  路由：/subpkg-secondary/profile/profile（pages.json 注册，导航栏标题“个人资料”）
  职责：
    1) 展示并编辑账号资料：头像（点击上传）、用户名（只读，改用户名走「账号安全」入口）、绑定邮箱（脱敏展示）、注册时间；
    2) 账号安全：绑定/更换邮箱，修改用户名、修改密码（两者均需已绑定邮箱并输入绑定邮箱确认本人操作）；
    3) 只读展示训练统计：累计训练天数 / 累计训练总量（本地 storage 聚合）；
    4) 入口与操作：服务器连接状态检测并跳转服务器设置、退出登录；
    5) 双模式兼容：微信小程序云开发模式（cloudAuth）与本地 Spring Boot 后端模式（serverCommunity）并存，
       全部通过 _isCloudMode() 分支切换。
  数据流：
    本地服务器模式 → GET /api/user/profile 拉资料、POST /api/user/email 绑邮箱、
    PUT /api/user/username 改用户名、PUT /api/user/password 改密码、POST /api/user/avatar 传头像；
    云开发模式 → utils/cloudAuth.js 的 cloudUpdateProfile / cloudUploadAvatar。
    离线兜底：profile 缓存（utils/serverRequest.js: cacheProfile/getCachedProfile，24h）、
    头像 base64 本地缓存（downloadAndCacheAvatar）；训练统计直接扫本地 storage 的
    fitness_daydata_* 键聚合，不经过后端。
-->
<template>
  <scroll-view class="container" scroll-y="true" :show-scrollbar="false"
    :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }">
    <view class="profile-card">
      <!-- 头像区 -->
      <view class="avatar-area" @click="handleChooseAvatar">
        <view class="avatar-circle">
          <image v-if="avatarDisplaySrc" class="avatar-img" :src="avatarDisplaySrc" mode="aspectFill" @error="onAvatarError" />
          <view v-else class="avatar-placeholder"></view>
        </view>
        <view class="avatar-edit-badge">
          <text class="badge-icon">📷</text>
        </view>
        <text class="avatar-hint">{{ avatarUploading ? '上传中…' : '点击更换头像' }}</text>
      </view>

      <!-- 账号信息：用户名（唯一展示名称）+ 绑定邮箱 -->
      <view class="section-title">账号信息</view>
      <view class="info-row">
        <text class="info-label">用户名</text>
        <text class="info-value">{{ profile.username || '-' }}</text>
      </view>
      <view class="info-row" @click="openBindEmail">
        <text class="info-label">绑定邮箱</text>
        <view class="info-value-row">
          <text class="info-value" :class="{ 'email-unbound': !profile.emailBound }">
            {{ profile.emailBound ? profile.emailMasked : '未绑定，点击绑定' }}
          </text>
          <text class="edit-arrow">›</text>
        </view>
      </view>
      <!-- 注册时间：仅本地服务端模式显示（云开发无此字段） -->
      <view class="info-row" v-if="!_isCloudMode()">
        <text class="info-label">注册时间</text>
        <text class="info-value">{{ formatDate(profile.registerTime) }}</text>
      </view>

      <!-- 账号安全：修改用户名 / 修改密码（均要求先绑定邮箱，并输入绑定邮箱确认本人操作） -->
      <template v-if="!_isCloudMode()">
        <view class="section-title">账号安全</view>
        <view class="info-row" @click="openChangeUsername">
          <text class="info-label">修改用户名</text>
          <view class="info-value-row">
            <text class="info-value">{{ profile.emailBound ? '需验证邮箱' : '需先绑定邮箱' }}</text>
            <text class="edit-arrow">›</text>
          </view>
        </view>
        <view class="info-row" @click="openChangePassword">
          <text class="info-label">修改密码</text>
          <view class="info-value-row">
            <text class="info-value">{{ profile.emailBound ? '需验证邮箱' : '需先绑定邮箱' }}</text>
            <text class="edit-arrow">›</text>
          </view>
        </view>
      </template>

      <!-- 训练统计（只读） -->
      <view class="section-title">训练统计</view>
      <view class="info-row">
        <text class="info-label">累计训练天数</text>
        <text class="info-value">{{ computedStats.totalTrainDays }} 天</text>
      </view>
      <view class="info-row">
        <text class="info-label">累计训练总量</text>
        <text class="info-value">{{ formatVolume(computedStats.totalVolumeKg) }} kg</text>
      </view>

      <view v-if="statusMessage" class="status-banner" :class="statusType">
        <text class="status-icon">{{ statusType === 'success' ? '✅' : '❌' }}</text>
        <text>{{ statusMessage }}</text>
      </view>

      <view class="info-row" style="margin-top: 20px;" @click="goToServerConfig">
        <text class="info-label">服务器设置</text>
        <view class="info-value-row">
          <text class="info-value" :class="{ 'status-online': serverStatus === 'online', 'status-offline': serverStatus === 'offline' }">
            {{ serverStatus === 'online' ? '已连接' : serverStatus === 'offline' ? '未连接' : '检测中…' }}
          </text>
          <text class="edit-arrow">›</text>
        </view>
      </view>

      <button class="btn-logout" @click="handleLogout" :disabled="loggingOut">
        {{ loggingOut ? '退出中…' : '退出登录' }}
      </button>
    </view>

    <!-- 弹层：绑定邮箱 / 修改用户名 / 修改密码（三选一，共用一个遮罩） -->
    <view v-if="modalType" class="modal-mask" @click="closeModal">
      <view class="modal-card" @click.stop>
        <view class="modal-title">{{ modalTitle }}</view>
        <view class="modal-desc">{{ modalDesc }}</view>

        <!-- 绑定邮箱 -->
        <template v-if="modalType === 'bindEmail'">
          <view class="form-item">
            <text class="form-label">邮箱</text>
            <input
              class="form-input"
              v-model="modalForm.email"
              placeholder="请输入邮箱，如 name@example.com"
              maxlength="120"
            />
          </view>
        </template>

        <!-- 修改用户名 -->
        <template v-if="modalType === 'username'">
          <view class="form-item">
            <text class="form-label">新用户名</text>
            <input class="form-input" v-model="modalForm.newUsername" placeholder="3-30 字符，支持中英文/数字/下划线" maxlength="30" />
          </view>
          <view class="form-item">
            <text class="form-label">绑定邮箱</text>
            <input
              class="form-input"
              v-model="modalForm.email"
              :placeholder="'请输入完整绑定邮箱：' + (profile.emailMasked || '')"
              maxlength="120"
            />
          </view>
        </template>

        <!-- 修改密码 -->
        <template v-if="modalType === 'password'">
          <view class="form-item">
            <text class="form-label">绑定邮箱</text>
            <input
              class="form-input"
              v-model="modalForm.email"
              :placeholder="'请输入完整绑定邮箱：' + (profile.emailMasked || '')"
              maxlength="120"
            />
          </view>
          <view class="form-item">
            <text class="form-label">新密码</text>
            <view class="pwd-field">
              <input class="form-input pwd-input" v-model="modalForm.newPassword" :password="!pwdVisible.newPassword"
                placeholder="6-30 位字符" maxlength="30" />
              <view class="pwd-eye" @click="togglePwd('newPassword')">
                <text>{{ pwdVisible.newPassword ? '🙈' : '👁' }}</text>
              </view>
            </view>
          </view>
          <view class="form-item">
            <text class="form-label">确认新密码</text>
            <view class="pwd-field">
              <input class="form-input pwd-input" v-model="modalForm.confirmPassword" :password="!pwdVisible.confirmPassword"
                placeholder="请再次输入新密码" maxlength="30" />
              <view class="pwd-eye" @click="togglePwd('confirmPassword')">
                <text>{{ pwdVisible.confirmPassword ? '🙈' : '👁' }}</text>
              </view>
            </view>
          </view>
        </template>

        <view class="modal-actions">
          <button class="modal-btn ghost" @click="closeModal">取消</button>
          <button class="modal-btn primary" :disabled="modalLoading" @click="submitModal">
            {{ modalLoading ? '提交中…' : '确认' }}
          </button>
        </view>
      </view>
    </view>
  </scroll-view>
</template>

<script>
  import { useDaySettingsStore } from '@/stores/daySettings.js'
  import { useUserProfileStore } from '@/stores/userProfile.js'
  import {
    isLoggedIn,
    me,
    logoutUser,
    isLocalServerAvailable,
  } from '@/utils/serverBackup.js'
  import {
    getMyProfile,
    uploadMyAvatar,
    bindEmail,
    changeUsername,
    changePassword,
  } from '@/subpkg-secondary/utils/serverCommunity.js'
  import {
    updateCurrentUser,
    resolveAvatarUrl,
    cacheProfile,
    getCachedProfile,
    getCachedAvatarUrl,
    getCachedAvatarImage,
    removeCachedAvatarImage,
    downloadAndCacheAvatar,
  } from '@/utils/serverRequest.js'
  import { rememberCurrentBaseUrl } from '@/utils/serverConfig.js'
  // #ifdef MP-WEIXIN
  import {
    isCloudLoginMode,
    uploadAvatar as cloudUploadAvatar,
    cloudUpdateProfile,
    cloudLogout,
  } from '@/utils/cloudAuth.js'
  // #endif

  export default {
    components: {},
    data() {
      const today = new Date()
      const pad = (n) => n.toString().padStart(2, '0')
      return {
        daySettingsStore: useDaySettingsStore(),
        // 后端/云返回的完整用户资料（展示用户名、邮箱、注册时间等字段）
        profile: {},
        // 可编辑表单镜像：目前只有头像（头像上传后立即写库，无需点保存）
        form: {
          avatarUrl: '',
        },
        todayStr: `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`,
        // 各操作进行中标记（按钮 loading/防重复提交）
        avatarUploading: false,
        loggingOut: false,
        // 敏感操作弹层：'' | 'bindEmail' | 'username' | 'password'
        modalType: '',
        modalLoading: false,
        modalForm: {
          email: '',
          newUsername: '',
          newPassword: '',
          confirmPassword: '',
        },
        // 密码框明文/密文开关（常驻小眼睛，切输入框也不重置）
        pwdVisible: {
          newPassword: false,
          confirmPassword: false,
        },
        // 顶部状态横幅（成功/失败提示，3.5s 自动消失）
        statusType: '',
        statusMessage: '',
        // 服务器连接状态：'checking' | 'online' | 'offline'
        serverStatus: 'checking',
        // 头像加载失败后的本地 base64 兜底
        avatarFallback: '',
        avatarFallbackTried: false,
      }
    },
    computed: {
      /**
       * 头像显示地址：优先本地 base64 缓存（离线/服务器地址变化时仍能显示），
       * 其次原 URL；加载失败时通过 onAvatarError 下载并缓存 base64 兜底。
       * 注意：url 为空（服务器返回 null / 字段被清空）时也回退查本地缓存过的
       * URL 与 base64，避免数据库头像字段丢失时连本地兜底都被挡住。
       */
      avatarDisplaySrc() {
        const url = this.form.avatarUrl || getCachedAvatarUrl() || ''
        if (!url) return ''
        if (this.avatarFallback) return this.avatarFallback
        const cached = getCachedAvatarImage(url)
        if (cached) return cached
        return resolveAvatarUrl(url)
      },
      /**
       * 训练统计：直接从本地 storage 中 fitness_daydata_* 键聚合
       * 无论云开发还是本地服务器模式，训练数据都存在本地，
       * 按天扫描 templates.actionWeights 计算累计天数和总量
       */
      computedStats() {
        try {
          const DAYDATA_PREFIX = 'fitness_daydata_'
          const info = uni.getStorageInfoSync()
          const allKeys = info.keys || []
          let totalDays = 0
          let totalVolume = 0
          allKeys.forEach((key) => {
            if (!key.startsWith(DAYDATA_PREFIX)) return
            const data = uni.getStorageSync(key) || {}
            const templates = data.templates || {}
            if (Object.keys(templates).length === 0) return
            totalDays += 1
            for (const tplName in templates) {
              const tpl = templates[tplName]
              const actionWeights = tpl.actionWeights || {}
              for (const actionName in actionWeights) {
                totalVolume += actionWeights[actionName] || 0
              }
            }
          })
          return {
            totalTrainDays: totalDays,
            totalVolumeKg: Math.round(totalVolume * 100) / 100,
          }
        } catch (e) {
          return { totalTrainDays: 0, totalVolumeKg: 0 }
        }
      },
      /** 弹层标题 */
      modalTitle() {
        if (this.modalType === 'bindEmail') return this.profile.emailBound ? '更换绑定邮箱' : '绑定邮箱'
        if (this.modalType === 'username') return '修改用户名'
        if (this.modalType === 'password') return '修改密码'
        return ''
      },
      /** 弹层说明：绑定邮箱 / 敏感操作的身份校验规则 */
      modalDesc() {
        if (this.modalType === 'bindEmail') {
          return '邮箱用于找回密码和修改用户名/密码时的身份验证，请填写常用邮箱。'
        }
        if (this.modalType === 'username') {
          return '请补全当前绑定的邮箱 ' + (this.profile.emailMasked || '') + '，验证通过后用户名立即生效。'
        }
        if (this.modalType === 'password') {
          return '请补全当前绑定的邮箱 ' + (this.profile.emailMasked || '') + '，验证通过后设置新密码。'
        }
        return ''
      },
    },
    watch: {
      // 头像 URL 变化时重置错误兜底状态
      'form.avatarUrl'() {
        this.avatarFallback = ''
        this.avatarFallbackTried = false
      },
    },
    // onLoad：初始化主题 → 校验登录态（未登录 redirectTo 登录页）→ 探测服务器状态 → 拉资料
    onLoad() {
      this.daySettingsStore.load()
      useUserProfileStore().load()
      // 未登录直接跳登录
      if (!isLoggedIn()) {
        uni.redirectTo({
          url: '/pages/login/login',
          fail: () => uni.showToast({ title: '请先登录', icon: 'none' }),
        })
        return
      }
      this.checkServerStatus()
      this.loadProfile()
    },
    methods: {
      /** 是否云开发登录模式（仅 MP-WEIXIN 会返回 true） */
      _isCloudMode() {
        // #ifdef MP-WEIXIN
        try { return isCloudLoginMode() } catch (e) { return false }
        // #endif
        return false
      },
      /** 自动检测服务器连接状态（本地服务器模式），并记住成功地址 */
      async checkServerStatus() {
        if (this._isCloudMode()) {
          this.serverStatus = 'online'
          return
        }
        try {
          const ok = await isLocalServerAvailable(true)
          this.serverStatus = ok ? 'online' : 'offline'
          if (ok) rememberCurrentBaseUrl()
        } catch (e) {
          this.serverStatus = 'offline'
        }
      },
      /**
       * 加载用户资料：双模式分支。
       * 云开发模式 → 本地登录态 me() 即权威；
       * 本地服务器模式 → 先渲染本地缓存/登录态避免空白，再异步 GET /api/user/profile 刷新，
       * 失败时按“401 登录失效”与“网络不可达”区分提示。
       */
      async loadProfile() {
        // ===== 云开发模式：本地登录态即权威数据 =====
        if (this._isCloudMode()) {
          const local = isLoggedIn() ? me() : null
          const vo = local ? {
            id: local.id,
            username: local.openid ? ('wx_' + (local.openid).slice(-6)) : (local.username || '云用户'),
            avatarUrl: local.avatarUrl || '',
            totalTrainDays: local.totalTrainDays ?? 0,
            totalVolumeKg: local.totalVolumeKg ?? 0,
            registerTime: local.createTime || local.registerTime || '',
          } : null
          this.profile = vo || {}
          this.form.avatarUrl = vo?.avatarUrl || ''
          // 预下载头像为 base64 缓存，供离线/云存储不可达时兜底显示
          if (vo?.avatarUrl) {
            downloadAndCacheAvatar(vo.avatarUrl).catch(() => {})
          }
          return
        }

        // ===== 本地服务器模式 =====
        // 1) 先用本地登录态/缓存立即渲染，避免网络慢/不可达时整页显示“-”
        const localUser = isLoggedIn() ? me() : null
        const cached = getCachedProfile()
        const initialVo = cached || (localUser ? {
          id: localUser.id,
          username: localUser.username || '',
          avatarUrl: localUser.avatarUrl || '',
          emailMasked: localUser.emailMasked || '',
          emailBound: !!localUser.emailBound,
          totalTrainDays: localUser.totalTrainDays ?? 0,
          totalVolumeKg: localUser.totalVolumeKg ?? 0,
          registerTime: localUser.createTime || localUser.registerTime || '',
        } : null)
        if (initialVo) {
          this.profile = initialVo
          this.form.avatarUrl = initialVo.avatarUrl || ''
        }

        // 2) 异步拉取服务器最新资料（GET /api/user/profile，需登录）
        try {
          const vo = await getMyProfile()
          this.profile = vo || {}
          this.form.avatarUrl = vo?.avatarUrl || ''
          // 写离线缓存（24h），服务器不可达时也能显示账号信息
          cacheProfile(vo)
          // 预下载头像为 base64 缓存，供离线/服务器地址变化时兜底显示
          if (vo?.avatarUrl) {
            downloadAndCacheAvatar(vo.avatarUrl).catch(() => {})
          }
          // 同步本地登录态（后端最新用户名/头像/邮箱；缺失字段不会覆盖本地）
          const next = updateCurrentUser({
            username: vo?.username,
            avatarUrl: vo?.avatarUrl,
            emailMasked: vo?.emailMasked,
            emailBound: vo?.emailBound,
            totalTrainDays: vo?.totalTrainDays,
            totalVolumeKg: vo?.totalVolumeKg,
            registerTime: vo?.registerTime,
          })
          uni.$emit && uni.$emit('cloud-user-changed', next)
        } catch (e) {
          // 区分失败类型：只有“网络不可达”才是真正的服务器未连接；
          // 登录态失效（401/Token 过期）不代表服务器未连接，提示需可操作。
          const msg = (e && e.message) || ''
          if (/unauthorized|未登录|未授权|token|登录已过期|认证失败|FORBIDDEN/i.test(msg)) {
            this.setStatus('error', '登录状态已失效，请退出后重新登录')
          } else if (/request:fail|timeout|超时|refused|connection|网络|NETWORK/i.test(msg)) {
            // 服务器不可达：保留第 1 步渲染的本地数据，仅提示数据来源
            this.setStatus('error', '服务器未连接，当前显示本地缓存数据')
          } else {
            this.setStatus('error', msg || '服务器未连接，当前显示本地缓存数据')
          }
        }
      },
      /** 头像 URL 解析薄封装（拼接服务器地址前缀，逻辑在 utils/serverRequest.js） */
      resolveAvatarUrl(url) {
        return resolveAvatarUrl(url)
      },
      /** 头像图片加载失败：尝试用本地 base64 缓存兜底显示 */
      onAvatarError() {
        if (this.avatarFallbackTried) return
        this.avatarFallbackTried = true
        const url = this.form.avatarUrl || getCachedAvatarUrl() || ''
        if (!url) return
        downloadAndCacheAvatar(url)
          .then((base64) => {
            if (base64 && base64 !== url) {
              this.avatarFallback = base64
            } else {
              // 下载也失败：该 URL 已失效（如服务器头像文件丢失），
              // 清理失效的 base64 条目避免反复重试，并提示用户重新上传
              removeCachedAvatarImage(url)
              this.setStatus('error', '头像加载失败，请点击头像重新上传')
            }
          })
          .catch(() => {
            removeCachedAvatarImage(url)
            this.setStatus('error', '头像加载失败，请点击头像重新上传')
          })
      },
      /**
       * 更换头像：选图 → 微信端 1:1 裁剪 → 按模式上传：
       * 云开发走 cloudUploadAvatar（云存储 fileID），本地后端走 POST /api/user/avatar（multipart），
       * 成功后同步本地登录态、预缓存头像 base64、广播 cloud-user-changed/avatar-changed 事件。
       */
      async handleChooseAvatar() {
        if (this.avatarUploading) return
        try {
          const res = await new Promise((resolve, reject) => {
            uni.chooseImage({
              count: 1,
              sizeType: ['compressed'],
              sourceType: ['album', 'camera'],
              success: (r) => resolve(r),
              fail: (err) => reject(err),
            })
          })
          let tempPath = (res.tempFilePaths && res.tempFilePaths[0]) || (res.tempFiles && res.tempFiles[0].path)
          if (!tempPath) return

          // 1:1 裁剪（微信小程序）
          // #ifdef MP-WEIXIN
          if (typeof wx !== 'undefined' && typeof wx.cropImage === 'function') {
            try {
              const cropRes = await new Promise((resolve, reject) => {
                wx.cropImage({
                  src: tempPath,
                  cropStyle: '1:1',
                  success: (r) => resolve(r),
                  fail: (e) => reject(e),
                })
              })
              if (cropRes && cropRes.tempFilePath) {
                tempPath = cropRes.tempFilePath
              }
            } catch (e) {
              // 用户取消裁剪或 API 不可用，使用原图
            }
          }
          // #endif

          this.avatarUploading = true
          this.setStatus('', '')

          let url = ''
          if (this._isCloudMode()) {
            // #ifdef MP-WEIXIN
            const fileID = await cloudUploadAvatar(tempPath)
            await cloudUpdateProfile({ avatarUrl: fileID })
            url = fileID
            // #endif
          } else {
            // POST /api/user/avatar：multipart 上传头像，返回后端头像相对路径
            url = await uploadMyAvatar(tempPath)
          }

          // 立即更新表单，预览（后端已写库）
          this.form.avatarUrl = url
          // 同步本地登录态
          const next = updateCurrentUser({ avatarUrl: url })
          // 异步下载图片并缓存为 base64，供离线/服务器地址变化时兜底显示
          downloadAndCacheAvatar(url).catch(() => {})
          // 通知其他页面（如首页）刷新头像
          uni.$emit && uni.$emit('cloud-user-changed', next)
          uni.$emit && uni.$emit('avatar-changed', url)
          uni.showToast({ title: '头像已更新', icon: 'success' })
        } catch (e) {
          const msg = (e && e.message) || ''
          if (msg.indexOf('cancel') >= 0 || msg.indexOf('chooseImage') >= 0) return
          this.setStatus('error', msg || '头像上传失败')
        } finally {
          this.avatarUploading = false
        }
      },
      // ===================== 账号安全：绑定邮箱 / 修改用户名 / 修改密码 =====================

      /** 打开绑定邮箱弹层（已绑定则视为换绑） */
      openBindEmail() {
        if (this._isCloudMode()) {
          uni.showToast({ title: '当前登录方式暂不支持邮箱绑定', icon: 'none' })
          return
        }
        this.modalForm = { email: '', newUsername: '', newPassword: '', confirmPassword: '' }
        this.pwdVisible = { newPassword: false, confirmPassword: false }
        this.modalType = 'bindEmail'
        this.modalLoading = false
      },

      /** 打开修改用户名弹层；未绑定邮箱时不放行，先引导去绑定 */
      openChangeUsername() {
        if (!this.ensureEmailBound()) return
        this.modalForm = { email: '', newUsername: '', newPassword: '', confirmPassword: '' }
        this.pwdVisible = { newPassword: false, confirmPassword: false }
        this.modalType = 'username'
        this.modalLoading = false
      },

      /** 打开修改密码弹层；未绑定邮箱时不放行，先引导去绑定 */
      openChangePassword() {
        if (!this.ensureEmailBound()) return
        this.modalForm = { email: '', newUsername: '', newPassword: '', confirmPassword: '' }
        this.pwdVisible = { newPassword: false, confirmPassword: false }
        this.modalType = 'password'
        this.modalLoading = false
      },

      /** 敏感操作的前置条件：必须已绑定邮箱 */
      ensureEmailBound() {
        if (this.profile.emailBound) return true
        uni.showModal({
          title: '请先绑定邮箱',
          content: '修改用户名和密码需要先绑定邮箱，绑定后才能验证本人身份。现在去绑定？',
          confirmText: '去绑定',
          cancelText: '稍后',
          success: (res) => {
            if (res.confirm) this.openBindEmail()
          },
        })
        return false
      },

      closeModal() {
        if (this.modalLoading) return
        this.modalType = ''
      },

      /** 密码小眼睛：切换指定密码框的明文/密文 */
      togglePwd(key) {
        if (!Object.prototype.hasOwnProperty.call(this.pwdVisible, key)) return
        this.pwdVisible[key] = !this.pwdVisible[key]
      },

      /** 统一提交入口：按当前弹层类型走对应接口 */
      async submitModal() {
        if (this.modalLoading) return
        const email = (this.modalForm.email || '').trim()
        const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/

        // 1) 绑定邮箱：只校验格式，成功后后端只回传脱敏串
        if (this.modalType === 'bindEmail') {
          if (!email) return uni.showToast({ title: '请输入邮箱', icon: 'none' })
          if (!EMAIL_RE.test(email)) return uni.showToast({ title: '邮箱格式不正确', icon: 'none' })
          this.modalLoading = true
          try {
            const vo = await bindEmail(email)
            this.applyProfile(vo)
            this.modalType = ''
            this.setStatus('success', '邮箱绑定成功')
            uni.showToast({ title: '绑定成功', icon: 'success' })
          } catch (e) {
            this.setStatus('error', e.message || '绑定失败')
          } finally {
            this.modalLoading = false
          }
          return
        }

        // 2) 修改用户名 / 修改密码：必须带完整绑定邮箱
        if (!email) return uni.showToast({ title: '请输入绑定邮箱', icon: 'none' })
        if (!EMAIL_RE.test(email)) return uni.showToast({ title: '邮箱格式不正确', icon: 'none' })

        if (this.modalType === 'username') {
          const newUsername = (this.modalForm.newUsername || '').trim()
          if (newUsername.length < 3 || newUsername.length > 30) {
            return uni.showToast({ title: '用户名长度需 3-30 字符', icon: 'none' })
          }
          this.modalLoading = true
          try {
            const vo = await changeUsername({ newUsername, email })
            this.applyProfile(vo)
            this.modalType = ''
            this.setStatus('success', '用户名已更新，下次登录请使用新用户名')
            uni.showToast({ title: '用户名已更新', icon: 'success' })
          } catch (e) {
            this.setStatus('error', e.message || '修改失败')
          } finally {
            this.modalLoading = false
          }
          return
        }

        if (this.modalType === 'password') {
          const newPassword = this.modalForm.newPassword || ''
          const confirmPassword = this.modalForm.confirmPassword || ''
          if (newPassword.length < 6 || newPassword.length > 30) {
            return uni.showToast({ title: '新密码长度需 6-30 位', icon: 'none' })
          }
          if (newPassword !== confirmPassword) {
            return uni.showToast({ title: '两次输入的新密码不一致', icon: 'none' })
          }
          this.modalLoading = true
          try {
            await changePassword({ email, newPassword, confirmPassword })
            this.modalType = ''
            this.setStatus('success', '密码已修改，请牢记新密码')
            uni.showToast({ title: '密码已修改', icon: 'success' })
          } catch (e) {
            this.setStatus('error', e.message || '修改失败')
          } finally {
            this.modalLoading = false
          }
        }
      },

      /** 把后端返回的资料写回页面、离线缓存与本地登录态 */
      applyProfile(vo) {
        if (!vo) return
        this.profile = vo
        if (vo.avatarUrl) this.form.avatarUrl = vo.avatarUrl
        cacheProfile(vo)
        const next = updateCurrentUser({
          username: vo.username,
          avatarUrl: vo.avatarUrl,
          emailMasked: vo.emailMasked,
          emailBound: vo.emailBound,
          totalTrainDays: vo.totalTrainDays,
          totalVolumeKg: vo.totalVolumeKg,
        })
        uni.$emit && uni.$emit('cloud-user-changed', next)
      },
      /**
       * 退出登录：弹窗确认 → 按模式清理登录态（云开发 cloudLogout / 本地后端 logoutUser）
       * → 广播用户清空 → 返回上一页（失败时回首页）。
       */
      async handleLogout() {
        uni.showModal({
          title: '退出登录',
          content: '确定要退出当前云端账号吗？',
          confirmText: '退出',
          success: (res) => {
            if (!res.confirm) return
            this.loggingOut = true
            // 根据登录模式选择退出清理方式
            if (this._isCloudMode()) {
              // #ifdef MP-WEIXIN
              try { cloudLogout() } catch (e) { /* ignore */ }
              // #endif
            } else {
              logoutUser()
            }
            uni.$emit && uni.$emit('cloud-user-changed', null)
            setTimeout(() => {
              this.loggingOut = false
              uni.showToast({ title: '已退出登录', icon: 'success' })
              setTimeout(() => {
                uni.navigateBack({
                  fail: () => uni.switchTab({ url: '/pages/index/index' }),
                })
              }, 400)
            }, 200)
          },
        })
      },
      // 设置顶部状态横幅（type: '' 清空 / 'success' / 'error'），3.5s 后自动消失避免常驻遮挡
      setStatus(type, message) {
        this.statusType = type
        this.statusMessage = message
        if (message) {
          setTimeout(() => {
            if (this.statusMessage === message) {
              this.statusType = ''
              this.statusMessage = ''
            }
          }, 3500)
        }
      },
      // 注册时间格式化：后端时间戳/ISO 串 → “yyyy-MM-dd HH:mm”，空值显示 “-”
      formatDate(t) {
        if (!t) return '-'
        const s = String(t).replace('T', ' ')
        return s.substring(0, 16)
      },
      // 训练总量格式化：整数不带小数，非整数保留 1 位（kg）
      formatVolume(v) {
        if (v == null) return '0'
        const n = Number(v)
        if (Number.isNaN(n)) return '0'
        return Number.isInteger(n) ? String(n) : n.toFixed(1)
      },
      // 跳转服务器设置页（配置后端地址/检测连通性）
      goToServerConfig() {
        uni.navigateTo({
          url: '/subpkg-secondary/serverConfig/serverConfig',
        })
      },
    },
  }
</script>

<style scoped>
  /* scroll-view 必须有确定高度才能内部滚动；
     之前只有 min-height，内容变高后页面被撑出屏外且无法滚动 */
  .container {
    height: 100vh;
    background-color: var(--bg-primary);
    padding: 30px 22px 60px;
    box-sizing: border-box;
  }

  .container.dark {
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .container.light {
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .profile-card {
    background: var(--bg-secondary);
    border-radius: 24px;
    padding: 24px 20px 28px;
    box-shadow: 0 10px 30px rgba(0, 0, 0, 0.04);
  }

  /* 头像区 */
  .avatar-area {
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 8px 0 18px;
    border-bottom: 1px solid var(--border-color);
    margin-bottom: 10px;
  }
  .avatar-circle {
    position: relative;
    width: 88px;
    height: 88px;
    border-radius: 50%;
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 6px 18px rgba(55, 155, 255, 0.3);
    overflow: hidden;
  }
  .avatar-img {
    width: 100%;
    height: 100%;
    border-radius: 50%;
  }
  .avatar-placeholder {
    width: 50px;
    height: 50px;
    background-color: #ffffff;
    -webkit-mask-image: url('@/static/profile.svg');
    mask-image: url('@/static/profile.svg');
    -webkit-mask-size: 100% 100%;
    mask-size: 100% 100%;
    -webkit-mask-repeat: no-repeat;
    mask-repeat: no-repeat;
  }
  .avatar-edit-badge {
    margin-top: -22px;
    margin-left: 70px;
    width: 30px;
    height: 30px;
    border-radius: 50%;
    background: var(--bg-secondary);
    border: 2px solid var(--primary, #379bff);
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.12);
  }
  .badge-icon {
    font-size: 15px;
    line-height: 1;
  }
  .avatar-hint {
    margin-top: 12px;
    font-size: 12px;
    color: var(--text-muted);
  }

  .section-title {
    padding: 16px 4px 8px;
    font-size: 12px;
    font-weight: 600;
    color: var(--text-muted);
    letter-spacing: 0.5px;
  }

  .info-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 11px 4px;
    border-bottom: 1px solid var(--border-color);
  }
  .info-label {
    font-size: 14px;
    color: var(--text-secondary);
    flex-shrink: 0;
  }
  .info-value {
    font-size: 14px;
    color: var(--text-primary);
    text-align: right;
    flex: 1;
    min-width: 0;
    word-break: break-all;
  }
  .info-value-row {
    display: flex;
    align-items: center;
    justify-content: flex-end;
    gap: 6px;
    flex: 1;
    min-width: 0;
  }
  .edit-arrow {
    font-size: 18px;
    color: var(--text-muted);
    line-height: 1;
  }
  .status-online {
    color: var(--success, #2ed573);
    font-weight: 600;
  }
  .status-offline {
    color: var(--danger, #ff5a5d);
    font-weight: 600;
  }
  .edit-row {
    background: var(--bg-tertiary);
    border-radius: 8px;
    padding: 6px 12px;
    margin: 4px -4px;
  }
  .edit-input-wrap {
    display: flex;
    align-items: center;
    gap: 8px;
    flex: 1;
    justify-content: flex-end;
  }
  .edit-input {
    flex: 1;
    height: 38px;
    font-size: 14px;
    color: var(--text-primary);
    text-align: right;
    max-width: 180px;
  }
  .edit-done {
    font-size: 14px;
    color: var(--primary, #379bff);
    font-weight: 600;
    flex-shrink: 0;
  }

  /* 表单 */
  .form-item {
    margin-top: 14px;
  }
  .form-label {
    display: block;
    font-size: 13px;
    color: var(--text-secondary);
    margin-bottom: 6px;
  }
  .form-input {
    height: 46px;
    background: var(--bg-tertiary);
    border-radius: 12px;
    padding: 0 14px;
    font-size: 14px;
    color: var(--text-primary);
    box-sizing: border-box;
  }
  .picker-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }
  .picker-text {
    font-size: 14px;
    color: var(--text-primary);
  }
  .picker-text.placeholder {
    color: var(--text-muted);
  }
  .picker-arrow {
    font-size: 22px;
    color: var(--text-muted);
    line-height: 1;
  }

  .btn-primary {
    width: 100%;
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    color: #fff;
    border: none;
    border-radius: 14px;
    height: 50px;
    line-height: 50px;
    font-size: 15px;
    font-weight: 600;
    margin-top: 22px;
    box-shadow: 0 6px 16px rgba(55, 155, 255, 0.25);
  }
  .btn-primary[disabled] {
    opacity: 0.6;
    box-shadow: none;
  }

  .btn-logout {
    width: 100%;
    background: transparent;
    color: var(--danger, #ff5a5d);
    border: 1px solid var(--border-color);
    border-radius: 14px;
    height: 46px;
    line-height: 46px;
    font-size: 14px;
    margin-top: 14px;
  }
  .btn-logout[disabled] {
    opacity: 0.6;
  }

  .status-banner {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px;
    border-radius: 12px;
    font-size: 13px;
    margin-top: 14px;
  }
  .status-banner.success {
    background: rgba(46, 213, 115, 0.12);
    color: var(--success, #2ed573);
  }
  .status-banner.error {
    background: rgba(255, 90, 93, 0.12);
    color: var(--danger, #ff5a5d);
  }
  .status-icon {
    font-size: 14px;
  }

  /* ---------- 未绑定邮箱的提示色 ---------- */
  .email-unbound {
    color: var(--primary, #379bff);
  }

  /* ---------- 敏感操作弹层 ---------- */
  .modal-mask {
    position: fixed;
    left: 0;
    top: 0;
    right: 0;
    bottom: 0;
    background: rgba(0, 0, 0, 0.45);
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 999;
    padding: 0 24px;
    box-sizing: border-box;
  }

  .modal-card {
    width: 100%;
    max-width: 420px;
    background: var(--bg-secondary);
    border-radius: 20px;
    padding: 22px 20px 18px;
    box-sizing: border-box;
    box-shadow: 0 12px 36px rgba(0, 0, 0, 0.18);
  }

  .modal-title {
    font-size: 16px;
    font-weight: 600;
    color: var(--text-primary);
  }

  .modal-desc {
    margin-top: 6px;
    font-size: 12.5px;
    color: var(--text-muted);
    line-height: 1.6;
  }

  /* 密码框 + 常驻小眼睛 */
  .pwd-field {
    position: relative;
  }

  .pwd-input {
    padding-right: 44px;
  }

  .pwd-eye {
    position: absolute;
    right: 4px;
    top: 0;
    height: 100%;
    width: 40px;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 16px;
    color: var(--text-muted);
  }

  .pwd-eye:active {
    opacity: 0.6;
  }

  .modal-actions {
    display: flex;
    gap: 10px;
    margin-top: 18px;
  }

  .modal-btn {
    flex: 1;
    height: 44px;
    line-height: 44px;
    border-radius: 12px;
    font-size: 14px;
    border: none;
    margin: 0;
  }

  .modal-btn.ghost {
    background: var(--bg-tertiary);
    color: var(--text-secondary);
  }

  .modal-btn.primary {
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    color: #fff;
    font-weight: 600;
  }

  .modal-btn[disabled] {
    opacity: 0.6;
  }
</style>
