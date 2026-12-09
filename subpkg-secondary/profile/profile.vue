<!--
  页面：个人资料（我的）
  路由：/subpkg-secondary/profile/profile（pages.json 注册，导航栏标题“个人资料”）
  职责：
    1) 展示并编辑账号资料：头像（点击上传）、用户名（只读，改用户名走「账号安全」入口）、绑定邮箱（脱敏展示）、注册时间；
    2) 账号安全：绑定/更换邮箱（换绑需先输入原绑定邮箱验证），修改用户名、修改密码（两者均需已绑定邮箱并输入绑定邮箱确认本人操作）；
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

    <!-- ============ 顶部身份区：渐变底 + 头像 + 用户名 + 状态胶囊 ============ -->
    <view class="hero">
      <view class="hero-glow"></view>
      <view class="hero-row">
        <view class="avatar-wrap" @click="handleChooseAvatar">
          <view class="avatar-ring">
            <image v-if="avatarSrc" class="avatar-img" :src="avatarSrc" mode="aspectFill" @error="onAvatarError" />
            <view v-else class="avatar-placeholder"></view>
          </view>
          <view class="avatar-badge">
            <text class="badge-icon">📷</text>
          </view>
        </view>

        <view class="hero-meta">
          <text class="hero-name">{{ profile.username || '未登录' }}</text>
          <view class="hero-chips">
            <view class="chip" :class="'chip-' + serverStatus">
              <view class="chip-dot"></view>
              <text>{{ serverStatus === 'online' ? '云端已连接' : serverStatus === 'offline' ? '服务器未连接' : '检测中…' }}</text>
            </view>
            <view class="chip" :class="profile.emailBound ? 'chip-ok' : 'chip-warn'">
              <text>{{ profile.emailBound ? '邮箱已绑定' : '邮箱未绑定' }}</text>
            </view>
          </view>
          <text class="hero-hint">{{ avatarUploading ? '头像上传中…' : '点击头像可更换' }}</text>
        </view>
      </view>
    </view>

    <view class="body">
      <!-- ============ 训练数据看板：两个大数字 ============ -->
      <view class="stat-grid">
        <view class="stat-tile">
          <view class="stat-top">
            <text class="stat-num">{{ stats.ready ? stats.totalTrainDays : '--' }}</text>
            <text class="stat-unit">天</text>
          </view>
          <text class="stat-label">累计训练天数</text>
        </view>
        <view class="stat-tile">
          <view class="stat-top">
            <text class="stat-num">{{ stats.ready ? formatVolume(stats.totalVolumeKg) : '--' }}</text>
            <text class="stat-unit">kg</text>
          </view>
          <text class="stat-label">累计训练总量</text>
        </view>
      </view>

      <!-- ============ 操作结果提示 ============ -->
      <view v-if="statusMessage" class="status-banner" :class="statusType">
        <text class="status-icon">{{ statusType === 'success' ? '✅' : '⚠️' }}</text>
        <text class="status-text">{{ statusMessage }}</text>
      </view>

      <!-- ============ 账号信息 ============ -->
      <view class="group">
        <text class="group-title">账号信息</text>
        <view class="card">
          <view class="cell">
            <view class="cell-icon">👤</view>
            <text class="cell-label">用户名</text>
            <text class="cell-value">{{ profile.username || '-' }}</text>
          </view>
          <view class="cell cell-tap" @click="openBindEmail">
            <view class="cell-icon">✉️</view>
            <text class="cell-label">绑定邮箱</text>
            <text class="cell-value" :class="{ 'value-accent': !profile.emailBound }">
              {{ profile.emailBound ? profile.emailMasked : '未绑定 · 去绑定' }}
            </text>
            <text class="cell-arrow">›</text>
          </view>
          <!-- 注册时间：仅本地服务端模式显示（云开发无此字段） -->
          <view class="cell" v-if="!_isCloudMode()">
            <view class="cell-icon">📅</view>
            <text class="cell-label">注册时间</text>
            <text class="cell-value">{{ formatDate(profile.registerTime) }}</text>
          </view>
        </view>
      </view>

      <!-- ============ 账号安全（均要求先绑定邮箱，并输入绑定邮箱确认本人操作） ============ -->
      <view class="group" v-if="!_isCloudMode()">
        <text class="group-title">账号安全</text>
        <view class="card">
          <view class="cell cell-tap" @click="openChangeUsername">
            <view class="cell-icon">✏️</view>
            <text class="cell-label">修改用户名</text>
            <text class="cell-value value-muted">{{ profile.emailBound ? '需验证邮箱' : '需先绑定邮箱' }}</text>
            <text class="cell-arrow">›</text>
          </view>
          <view class="cell cell-tap" @click="openChangePassword">
            <view class="cell-icon">🔒</view>
            <text class="cell-label">修改密码</text>
            <text class="cell-value value-muted">{{ profile.emailBound ? '需验证邮箱' : '需先绑定邮箱' }}</text>
            <text class="cell-arrow">›</text>
          </view>
        </view>
      </view>

      <!-- ============ 连接 ============ -->
      <view class="group">
        <text class="group-title">连接</text>
        <view class="card">
          <view class="cell cell-tap" @click="goToServerConfig">
            <view class="cell-icon">🌐</view>
            <text class="cell-label">服务器设置</text>
            <text class="cell-value"
              :class="serverStatus === 'online' ? 'value-ok' : serverStatus === 'offline' ? 'value-danger' : 'value-muted'">
              {{ serverStatus === 'online' ? '已连接' : serverStatus === 'offline' ? '未连接' : '检测中…' }}
            </text>
            <text class="cell-arrow">›</text>
          </view>
        </view>
      </view>

      <button class="btn-logout" @click="handleLogout" :disabled="loggingOut">
        {{ loggingOut ? '退出中…' : '退出登录' }}
      </button>
    </view>

    <!-- ============ 底部弹层：绑定邮箱 / 修改用户名 / 修改密码（三选一，共用一个遮罩） ============ -->
    <view v-if="modalType" class="sheet-mask" @click="closeModal">
      <view class="sheet" @click.stop>
        <view class="sheet-grabber"></view>
        <view class="sheet-title">{{ modalTitle }}</view>
        <view class="sheet-desc">{{ modalDesc }}</view>

        <!-- 绑定邮箱（已绑定则为换绑：必须先验证原邮箱） -->
        <template v-if="modalType === 'bindEmail'">
          <view class="form-item" v-if="profile.emailBound">
            <text class="form-label">当前绑定邮箱</text>
            <text class="form-static">{{ profile.emailMasked || '—' }}</text>
          </view>
          <view class="form-item" v-if="profile.emailBound">
            <text class="form-label">原邮箱</text>
            <input
              class="form-input"
              v-model="modalForm.oldEmail"
              :placeholder="'请输入完整的当前绑定邮箱：' + (profile.emailMasked || '')"
              maxlength="120"
            />
          </view>
          <view class="form-item">
            <text class="form-label">{{ profile.emailBound ? '新邮箱' : '邮箱' }}</text>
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

        <view class="sheet-actions">
          <button class="sheet-btn ghost" @click="closeModal">取消</button>
          <button class="sheet-btn primary" :disabled="modalLoading" @click="submitModal">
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
  import { useDayDataCacheStore } from '@/stores/dayDataCache.js'
  import { afterFirstPaint, runChunked } from '@/utils/pageLoad.js'
  import { getDayDataDates } from '@/utils/dayKeys.js'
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
        // 训练统计（本地聚合）：首屏先留空，等转场动画结束后分片计算（见 loadStats）。
        // 原来是个 computed，首帧渲染时同步扫 400+ 个 storage 键，点进去要等一秒多
        stats: {
          totalTrainDays: 0,
          totalVolumeKg: 0,
          ready: false,
        },
        dayDataCacheStore: null,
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
          oldEmail: '',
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
        // 头像显示地址：首帧只拼 URL（不读 base64 大对象），转场动画结束后再补本地缓存
        avatarSrc: '',
      }
    },
    computed: {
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
          if (this.profile.emailBound) {
            return '更换邮箱需先输入当前绑定的 ' + (this.profile.emailMasked || '') + ' 验证身份，验证通过后新邮箱立即生效。'
          }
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
      // 头像 URL 变化时重置错误兜底状态，并重新解析显示地址
      'form.avatarUrl'() {
        this.avatarFallback = ''
        this.avatarFallbackTried = false
        this.avatarSrc = this.buildAvatarSrc(true)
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
      // 首帧只拼头像 URL（零大对象读取），立刻出画面
      this.avatarSrc = this.buildAvatarSrc(false)
      this.dayDataCacheStore = useDayDataCacheStore()
      // 重活放到转场动画结束之后：头像 base64 缓存读取（可能几百 KB）+ 训练统计
      afterFirstPaint(() => {
        if (!this.avatarFallback) {
          this.avatarSrc = this.buildAvatarSrc(true)
        }
        this.loadStats()
      }, 350)
    },

    /** 离开页面：中止还在排队的统计任务 */
    onUnload() {
      if (this._statsTask) {
        this._statsTask.cancel()
        this._statsTask = null
      }
    },
    methods: {
      /**
       * 解析头像显示地址。
       * @param {boolean} useCache 是否读本地 base64 缓存（缓存对象可能有几百 KB，
       *                            同步读取很慢，所以首帧不读，转场结束后再补）
       * 优先级：失败兜底 base64 > 本地 base64 缓存 > 服务器 URL。
       * url 为空（服务器返回 null / 字段被清空）时也回退查本地缓存过的 URL。
       */
      buildAvatarSrc(useCache) {
        const url = this.form.avatarUrl || getCachedAvatarUrl() || ''
        if (!url) return ''
        if (this.avatarFallback) return this.avatarFallback
        if (useCache) {
          const cached = getCachedAvatarImage(url)
          if (cached) return cached
        }
        return resolveAvatarUrl(url)
      },

      /**
       * 训练统计：本地聚合（天数 = 有 templates 的训练日；总量 = Σ actionWeights）。
       * 走 dayDataCacheStore 内存缓存 + 共享键枚举缓存（首页后台预热已准备好），
       * 分片执行不阻塞界面；原来在 computed 里同步扫全部 storage 键，首帧要等一秒多。
       */
      loadStats() {
        if (this._statsTask) {
          this._statsTask.cancel()
          this._statsTask = null
        }
        let dates = []
        try {
          dates = getDayDataDates()
        } catch (e) {
          dates = []
        }
        let totalDays = 0
        let totalVolume = 0
        const DAYDATA_PREFIX = 'fitness_daydata_'
        this._statsTask = runChunked(dates, {
          chunkSize: 60,
          onItem: (dateStr) => {
            let data = {}
            try {
              data = this.dayDataCacheStore ?
                this.dayDataCacheStore.getDayData(dateStr) :
                (uni.getStorageSync(DAYDATA_PREFIX + dateStr) || {})
            } catch (e) {
              data = {}
            }
            const templates = data.templates || {}
            if (Object.keys(templates).length === 0) return
            totalDays += 1
            for (const tplName in templates) {
              const actionWeights = templates[tplName].actionWeights || {}
              for (const actionName in actionWeights) {
                totalVolume += actionWeights[actionName] || 0
              }
            }
          },
          onDone: () => {
            this.stats = {
              totalTrainDays: totalDays,
              totalVolumeKg: Math.round(totalVolume * 100) / 100,
              ready: true,
            }
            this._statsTask = null
          },
        })
      },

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
              this.avatarSrc = base64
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
        this.modalForm = { email: '', oldEmail: '', newUsername: '', newPassword: '', confirmPassword: '' }
        this.pwdVisible = { newPassword: false, confirmPassword: false }
        this.modalType = 'bindEmail'
        this.modalLoading = false
      },

      /** 打开修改用户名弹层；未绑定邮箱时不放行，先引导去绑定 */
      openChangeUsername() {
        if (!this.ensureEmailBound()) return
        this.modalForm = { email: '', oldEmail: '', newUsername: '', newPassword: '', confirmPassword: '' }
        this.pwdVisible = { newPassword: false, confirmPassword: false }
        this.modalType = 'username'
        this.modalLoading = false
      },

      /** 打开修改密码弹层；未绑定邮箱时不放行，先引导去绑定 */
      openChangePassword() {
        if (!this.ensureEmailBound()) return
        this.modalForm = { email: '', oldEmail: '', newUsername: '', newPassword: '', confirmPassword: '' }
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
          const isRebind = !!this.profile.emailBound
          const oldEmail = (this.modalForm.oldEmail || '').trim()
          if (isRebind) {
            if (!oldEmail) return uni.showToast({ title: '请输入原绑定邮箱', icon: 'none' })
            if (!EMAIL_RE.test(oldEmail)) return uni.showToast({ title: '原邮箱格式不正确', icon: 'none' })
            if (oldEmail.toLowerCase() === email.toLowerCase()) {
              return uni.showToast({ title: '新邮箱与当前邮箱相同', icon: 'none' })
            }
          }
          if (!email) return uni.showToast({ title: isRebind ? '请输入新邮箱' : '请输入邮箱', icon: 'none' })
          if (!EMAIL_RE.test(email)) return uni.showToast({ title: '邮箱格式不正确', icon: 'none' })
          this.modalLoading = true
          try {
            const vo = await bindEmail(email, isRebind ? oldEmail : '')
            this.applyProfile(vo)
            this.modalType = ''
            this.setStatus('success', isRebind ? '邮箱更换成功' : '邮箱绑定成功')
            uni.showToast({ title: isRebind ? '更换成功' : '绑定成功', icon: 'success' })
          } catch (e) {
            this.setStatus('error', e.message || (isRebind ? '更换失败' : '绑定失败'))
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
  /* scroll-view 必须有确定高度才能内部滚动 */
  .container {
    height: 100vh;
    background-color: var(--bg-primary);
    box-sizing: border-box;
  }

  .body {
    padding: 0 16px 48px;
  }

  /* ================= 顶部身份区 ================= */
  .hero {
    position: relative;
    padding: 28px 18px 26px;
    overflow: hidden;
  }

  .hero-glow {
    position: absolute;
    left: -30%;
    top: -60%;
    width: 160%;
    height: 220%;
    background: radial-gradient(60% 55% at 30% 40%, rgba(55, 155, 255, 0.26), rgba(55, 155, 255, 0) 70%);
    pointer-events: none;
  }

  .hero-row {
    position: relative;
    display: flex;
    align-items: center;
    gap: 16px;
  }

  .avatar-wrap {
    position: relative;
    flex-shrink: 0;
  }

  .avatar-ring {
    width: 84px;
    height: 84px;
    border-radius: 50%;
    padding: 3px;
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    box-shadow: 0 10px 24px rgba(55, 155, 255, 0.28);
    box-sizing: border-box;
    overflow: hidden;
  }

  .avatar-img {
    width: 100%;
    height: 100%;
    border-radius: 50%;
    display: block;
  }

  .avatar-placeholder {
    width: 100%;
    height: 100%;
    border-radius: 50%;
    background-color: var(--bg-secondary, #1e1e1e);
    -webkit-mask-image: url('@/static/profile.svg');
    mask-image: url('@/static/profile.svg');
    -webkit-mask-size: 46% 46%;
    mask-size: 46% 46%;
    -webkit-mask-repeat: no-repeat;
    mask-repeat: no-repeat;
    -webkit-mask-position: center;
    mask-position: center;
  }

  .avatar-badge {
    position: absolute;
    right: -2px;
    bottom: -2px;
    width: 28px;
    height: 28px;
    border-radius: 50%;
    background: var(--bg-secondary, #1e1e1e);
    border: 2px solid var(--primary, #379bff);
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 4px 10px rgba(0, 0, 0, 0.16);
  }

  .badge-icon {
    font-size: 13px;
    line-height: 1;
  }

  .hero-meta {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .hero-name {
    font-size: 21px;
    font-weight: 700;
    color: var(--text-primary);
    line-height: 1.25;
    word-break: break-all;
  }

  .hero-chips {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }

  .chip {
    display: flex;
    align-items: center;
    gap: 5px;
    height: 22px;
    padding: 0 9px;
    border-radius: 11px;
    font-size: 11px;
    background: var(--chip-bg, #3a3a3a);
    color: var(--chip-text, #cccccc);
  }

  .chip-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--text-muted);
  }

  .chip-online .chip-dot {
    background: var(--success, #2ed573);
  }

  .chip-offline .chip-dot {
    background: var(--danger, #ff5a5d);
  }

  .chip-ok {
    background: rgba(46, 213, 115, 0.14);
    color: var(--success, #2ed573);
  }

  .chip-warn {
    background: rgba(240, 173, 78, 0.16);
    color: var(--warning, #f0ad4e);
  }

  .hero-hint {
    font-size: 11.5px;
    color: var(--text-muted);
  }

  /* ================= 训练数据看板 ================= */
  .stat-grid {
    display: flex;
    gap: 12px;
    margin-top: -14px;
    position: relative;
  }

  .stat-tile {
    flex: 1;
    min-width: 0;
    background: var(--bg-secondary);
    border-radius: 18px;
    padding: 16px 16px 14px;
    box-shadow: 0 8px 22px var(--shadow-color, rgba(0, 0, 0, 0.08));
    box-sizing: border-box;
  }

  .stat-top {
    display: flex;
    align-items: baseline;
    gap: 4px;
  }

  .stat-num {
    font-size: 26px;
    font-weight: 700;
    color: var(--text-primary);
    line-height: 1.1;
  }

  .stat-unit {
    font-size: 12px;
    color: var(--text-muted);
  }

  .stat-label {
    display: block;
    margin-top: 6px;
    font-size: 12px;
    color: var(--text-secondary);
  }

  /* ================= 分组卡片 ================= */
  .group {
    margin-top: 22px;
  }

  .group-title {
    display: block;
    padding: 0 4px 8px;
    font-size: 12px;
    font-weight: 600;
    color: var(--text-muted);
    letter-spacing: 0.6px;
  }

  .card {
    background: var(--bg-secondary);
    border-radius: 18px;
    padding: 4px 14px;
    box-shadow: 0 6px 18px var(--shadow-color, rgba(0, 0, 0, 0.06));
  }

  .cell {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 13px 0;
    border-bottom: 1px solid var(--border-color);
  }

  .cell:last-child {
    border-bottom: none;
  }

  .cell-tap:active {
    opacity: 0.55;
  }

  .cell-icon {
    width: 28px;
    height: 28px;
    border-radius: 9px;
    background: var(--bg-tertiary);
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 14px;
    flex-shrink: 0;
  }

  .cell-label {
    font-size: 14px;
    color: var(--text-primary);
    flex-shrink: 0;
  }

  .cell-value {
    flex: 1;
    min-width: 0;
    text-align: right;
    font-size: 13.5px;
    color: var(--text-secondary);
    word-break: break-all;
  }

  .value-muted {
    color: var(--text-muted);
  }

  .value-accent {
    color: var(--primary, #379bff);
  }

  .value-ok {
    color: var(--success, #2ed573);
    font-weight: 600;
  }

  .value-danger {
    color: var(--danger, #ff5a5d);
    font-weight: 600;
  }

  .cell-arrow {
    font-size: 18px;
    line-height: 1;
    color: var(--text-muted);
    flex-shrink: 0;
  }

  /* ================= 操作结果提示 ================= */
  .status-banner {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px 14px;
    border-radius: 14px;
    font-size: 13px;
    margin-top: 16px;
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

  .status-text {
    flex: 1;
    line-height: 1.5;
  }

  /* ================= 退出登录 ================= */
  .btn-logout {
    width: 100%;
    margin-top: 26px;
    height: 48px;
    line-height: 48px;
    border-radius: 16px;
    background: var(--bg-secondary);
    color: var(--danger, #ff5a5d);
    font-size: 14.5px;
    font-weight: 600;
    border: none;
    box-shadow: 0 6px 18px var(--shadow-color, rgba(0, 0, 0, 0.06));
  }

  .btn-logout[disabled] {
    opacity: 0.6;
  }

  /* ================= 底部弹层 ================= */
  .sheet-mask {
    position: fixed;
    left: 0;
    top: 0;
    right: 0;
    bottom: 0;
    background: rgba(0, 0, 0, 0.5);
    display: flex;
    align-items: flex-end;
    z-index: 999;
  }

  .sheet {
    width: 100%;
    background: var(--bg-secondary);
    border-radius: 24px 24px 0 0;
    padding: 10px 20px 28px;
    box-sizing: border-box;
    box-shadow: 0 -8px 30px rgba(0, 0, 0, 0.2);
    animation: sheet-up 0.22s ease-out;
  }

  @keyframes sheet-up {
    from {
      transform: translateY(100%);
    }
    to {
      transform: translateY(0);
    }
  }

  .sheet-grabber {
    width: 40px;
    height: 4px;
    border-radius: 2px;
    background: var(--border-color);
    margin: 0 auto 14px;
  }

  .sheet-title {
    font-size: 17px;
    font-weight: 700;
    color: var(--text-primary);
  }

  .sheet-desc {
    margin-top: 6px;
    font-size: 12.5px;
    color: var(--text-muted);
    line-height: 1.6;
  }

  .form-item {
    margin-top: 14px;
  }

  .form-label {
    display: block;
    font-size: 12.5px;
    color: var(--text-secondary);
    margin-bottom: 6px;
  }

  .form-input {
    width: 100%;
    height: 46px;
    background: var(--bg-tertiary);
    border-radius: 12px;
    padding: 0 14px;
    font-size: 14px;
    color: var(--text-primary);
    box-sizing: border-box;
  }

  /* 只读展示行（如换绑邮箱时的"当前绑定邮箱"脱敏串） */
  .form-static {
    display: block;
    height: 46px;
    line-height: 46px;
    padding: 0 14px;
    border-radius: 12px;
    background: var(--bg-tertiary);
    font-size: 14px;
    color: var(--text-secondary);
    box-sizing: border-box;
  }

  .pwd-field {
    position: relative;
  }

  .pwd-input {
    padding-right: 44px;
  }

  .pwd-eye {
    position: absolute;
    right: 12px;
    top: 50%;
    transform: translateY(-50%);
    font-size: 16px;
    padding: 4px;
  }

  .sheet-actions {
    display: flex;
    gap: 12px;
    margin-top: 22px;
  }

  .sheet-btn {
    flex: 1;
    height: 46px;
    line-height: 46px;
    border-radius: 14px;
    font-size: 15px;
    font-weight: 600;
    border: none;
    margin: 0;
  }

  .sheet-btn.ghost {
    background: var(--bg-tertiary);
    color: var(--text-secondary);
  }

  .sheet-btn.primary {
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    color: #fff;
    box-shadow: 0 6px 16px rgba(55, 155, 255, 0.28);
  }

  .sheet-btn[disabled] {
    opacity: 0.6;
    box-shadow: none;
  }
</style>
