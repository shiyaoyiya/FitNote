<!--
  页面：登录 / 注册页
  路由：/pages/login/login（pages.json 主包页面，未登录时由其他页面 redirectTo 进入；支持 ?mode=register 直接打开注册 Tab）
  职责：
    1. 双模式登录入口：微信小程序走云开发（wx.login + 云数据库 users 集合），其他端走 Spring Boot 账号密码
    2. 非微信环境自动探测本地后端连通性，不可达时给出"重新检测 / 改地址 / 演示模式"兜底面板
    3. 新用户首次微信登录时补全头像（chooseAvatar）与昵称（type="nickname"）
  数据流：
    - 微信云开发模式：cloudLogin() → 云 DB users 集合 where(_openid) 查/建用户 → 本地 storage 写 token（cloud_<openid>）+ login_mode=cloud
    - 本地服务器模式：POST /api/auth/user/register、POST /api/auth/user/login → setTokens() 写本地 storage
    - 登录成功后 uni.$emit('cloud-user-changed') 通知首页/个人中心刷新头像与昵称
-->
<template>
  <scroll-view class="container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode }">
    <view class="login-card">
      <!-- 顶部标识 -->
      <view class="logo-area">
        <view class="logo-circle">
          <view class="logo-icon"></view>
        </view>
        <text class="app-title">FitNote</text>
        <text class="app-subtitle">
          <!-- #ifdef MP-WEIXIN -->
          微信一键登录，数据云端同步
          <!-- #endif -->
          <!-- #ifndef MP-WEIXIN -->
          {{ localMode === 'checking' ? '检测服务器连通性…' :
             localMode === 'local' ? (authMode === 'login' ? '欢迎回来，登录以同步云端' :
               authMode === 'register' ? '注册账号开启云端备份' : '验证绑定邮箱，重置登录密码') :
             'Spring Boot 未连接，请启动服务器' }}
          <!-- #endif -->
        </text>
      </view>

      <!-- 检测中占位 -->
      <view v-if="localMode === 'checking'" class="checking-placeholder">
        <text class="checking-text">正在检测服务器连通性…</text>
      </view>

      <!-- ====== 微信环境：纯云函数微信登录（不走 HTTP 请求） ====== -->
      <!-- #ifdef MP-WEIXIN -->
      <template v-if="localMode !== 'checking'">
        <!-- 完善信息表单（首次登录时显示） -->
        <view v-if="showProfileForm" class="profile-form">
          <view class="form-item avatar-picker">
            <text class="form-label">头像</text>
            <button class="avatar-btn" open-type="chooseAvatar" @chooseavatar="onChooseAvatar">
              <image v-if="wxProfile.avatarTempPath" class="avatar-preview" :src="wxProfile.avatarTempPath" mode="aspectFill" />
              <view v-else class="avatar-placeholder">
                <text class="avatar-placeholder-text">点击选择</text>
              </view>
            </button>
          </view>
          <view class="form-item">
            <text class="form-label">昵称</text>
            <input class="form-input" type="nickname" v-model="wxProfile.nickname" placeholder="请输入昵称" maxlength="30" @blur="onNicknameBlur" />
          </view>
          <button class="btn-primary" @click="handleWxLoginConfirm" :disabled="authLoading">
            {{ authLoading ? '登录中…' : '确认并登录' }}
          </button>
        </view>

        <!-- 一键登录按钮 -->
        <button v-else class="btn-wx-login" @click="handleWxLogin" :disabled="authLoading">
          {{ authLoading ? '登录中…' : '微信一键登录' }}
        </button>
      </template>
      <!-- #endif -->

      <!-- ====== 非微信环境：用户名 + 密码 登录 / 注册 ====== -->
      <!-- #ifndef MP-WEIXIN -->
      <template v-if="localMode === 'local'">
        <!-- 找回密码：独立的第三步表单，从登录页「忘记密码」进入 -->
        <view v-if="authMode === 'forgot'" class="forgot-panel">
          <view class="forgot-title">找回密码</view>
          <view class="forgot-desc">
            {{ forgotStep === 1
              ? '输入要找回的用户名，下一步验证绑定邮箱'
              : '请输入该账号绑定的完整邮箱，并设置新密码' }}
          </view>

          <view class="form-item">
            <text class="form-label">用户名</text>
            <input
              class="form-input"
              v-model="forgotForm.username"
              placeholder="请输入要找回的用户名"
              maxlength="30"
              :disabled="forgotStep === 2"
            />
          </view>

          <template v-if="forgotStep === 2">
            <view class="form-item">
              <text class="form-label">绑定邮箱</text>
              <input
                class="form-input"
                v-model="forgotForm.email"
                type="text"
                :placeholder="'请输入完整邮箱，例如 ' + forgotEmailHint"
                maxlength="120"
              />
              <text class="form-tip">该账号绑定邮箱为 {{ forgotEmailHint }}，请补全后填写</text>
            </view>
            <view class="form-item">
              <text class="form-label">新密码</text>
              <view class="pwd-field">
                <input class="form-input pwd-input" v-model="forgotForm.newPassword" :password="!pwdVisible.forgotNew"
                  placeholder="6-30 位字符" maxlength="30" />
                <view class="pwd-eye" @click="togglePwd('forgotNew')">
                  <text>{{ pwdVisible.forgotNew ? '🙈' : '👁' }}</text>
                </view>
              </view>
            </view>
            <view class="form-item">
              <text class="form-label">确认新密码</text>
              <view class="pwd-field">
                <input class="form-input pwd-input" v-model="forgotForm.confirmPassword" :password="!pwdVisible.forgotConfirm"
                  placeholder="请再次输入新密码" maxlength="30" />
                <view class="pwd-eye" @click="togglePwd('forgotConfirm')">
                  <text>{{ pwdVisible.forgotConfirm ? '🙈' : '👁' }}</text>
                </view>
              </view>
            </view>
          </template>

          <button class="btn-primary" @click="handleForgot" :disabled="authLoading">
            {{ authLoading ? '处理中…' : (forgotStep === 1 ? '下一步' : '保存新密码') }}
          </button>

          <view class="back-row">
            <text class="back-link" @click="backToLogin">返回登录</text>
          </view>
        </view>

        <view v-else class="auth-form">
          <view class="auth-tabs">
            <view :class="['auth-tab', { active: authMode === 'login' }]" @click="switchMode('login')">登录</view>
            <view :class="['auth-tab', { active: authMode === 'register' }]" @click="switchMode('register')">注册</view>
          </view>

          <view class="form-item">
            <text class="form-label">用户名</text>
            <input class="form-input" v-model="authForm.username" placeholder="请输入用户名（3-30 字符）" maxlength="30" />
          </view>
          <view class="form-item">
            <text class="form-label">密码</text>
            <view class="pwd-field">
              <input class="form-input pwd-input" v-model="authForm.password" :password="!pwdVisible.password"
                placeholder="6-30 位字符" maxlength="30" />
              <view class="pwd-eye" @click="togglePwd('password')">
                <text>{{ pwdVisible.password ? '🙈' : '👁' }}</text>
              </view>
            </view>
          </view>
          <view v-if="authMode === 'register'" class="form-item">
            <text class="form-label">确认密码</text>
            <view class="pwd-field">
              <input class="form-input pwd-input" v-model="authForm.confirmPassword" :password="!pwdVisible.confirm"
                placeholder="请再次输入密码" maxlength="30" />
              <view class="pwd-eye" @click="togglePwd('confirm')">
                <text>{{ pwdVisible.confirm ? '🙈' : '👁' }}</text>
              </view>
            </view>
          </view>

          <button class="btn-primary" @click="handleAuth" :disabled="authLoading">
            {{ authLoading ? '处理中…' : (authMode === 'login' ? '登录' : '注册并登录') }}
          </button>

          <view v-if="authMode === 'login'" class="forgot-row">
            <text class="forgot-link" @click="switchMode('forgot')">忘记密码？</text>
          </view>
        </view>
      </template>
      <!-- #endif -->

      <!-- ====== 非微信环境：服务器不可达时的兜底面板（解决"连不上就改不了地址"死锁） ====== -->
      <!-- #ifndef MP-WEIXIN -->
      <view v-if="localMode === 'cloud'" class="server-offline-panel">
        <view class="server-offline-title">无法连接到服务器</view>
        <view class="server-offline-desc">
          正在尝试连接：{{ currentBaseUrl || '未配置' }}
        </view>
        <view class="server-offline-tip">
          请确认后端已启动，或修改为当前局域网内的服务器 IP 后重试。
        </view>
        <view class="server-offline-actions">
          <button class="btn-secondary" @click="retestConnection" :disabled="retesting">
            {{ retesting ? '检测中…' : '重新检测' }}
          </button>
          <button class="btn-outline" @click="goServerConfig">修改服务器地址</button>
        </view>
        <view class="server-offline-tip demo-tip">
          👇 网页演示环境无需后端，可直接体验
        </view>
        <button class="btn-demo" @click="enterDemo" :disabled="authLoading">
          体验演示模式
        </button>
      </view>
      <!-- #endif -->

      <view v-if="statusMessage" class="status-banner" :class="statusType">
        <text class="status-icon">{{ statusType === 'success' ? '✅' : '❌' }}</text>
        <text>{{ statusMessage }}</text>
      </view>

      <view class="back-row">
        <!-- #ifndef MP-WEIXIN -->
        <text class="back-link" @click="goServerConfig">服务器设置</text>
        <!-- #endif -->
        <text class="back-link" @click="handleBack">返回上一页</text>
      </view>
    </view>
  </scroll-view>
</template>

<script>
  import { useDaySettingsStore } from '@/stores/daySettings.js'
  import {
    registerUser,
    loginUser,
    isLoggedIn,
    me,
    isLocalServerAvailable,
    forgotPasswordPrecheck,
    resetPassword,
  } from '@/utils/serverBackup.js'
  import { SERVER_ENV, getServerBaseUrl } from '@/utils/serverConfig.js'
  import { setTokens } from '@/utils/serverRequest.js'
  import { enterDemoMode } from '@/utils/demoMode.js'
  // #ifdef MP-WEIXIN
  import {
    cloudLogin,
    uploadAvatar,
    cloudUpdateProfile,
    isCloudLoginMode,
  } from '@/utils/cloudAuth.js'
  // #endif

  // HMR 兜底：若 registerUser 编译缓存版本未携带 confirmPassword，则改用直连请求
  // POST {baseUrl}/api/auth/user/register —— Spring Boot 注册接口
  async function registerUserFallback({ username, password, confirmPassword }) {
    return new Promise((resolve, reject) => {
      uni.request({
        url: getServerBaseUrl() + '/api/auth/user/register',
        method: 'POST',
        data: { username, password, confirmPassword },
        header: { 'Content-Type': 'application/json' },
        success: (res) => {
          const d = res && res.data ? res.data : null
          if (!d) return reject(new Error('注册接口无响应'))
          if (d.code === 0 || d.code === 200 || d.success === true) return resolve(d.data || null)
          let msg = d.msg || d.message || '注册失败'
          if (d.data && typeof d.data === 'object' && !Array.isArray(d.data)) {
            const arr = Object.values(d.data).filter(v => typeof v === 'string')
            if (arr.length) msg = arr.join('；')
          } else if (Array.isArray(d.data)) {
            const arr = d.data.map(x => (x && x.message) || (x && x.msg) || String(x)).filter(Boolean)
            if (arr.length) msg = arr.join('；')
          }
          reject(new Error(msg))
        },
        fail: (err) => reject(new Error((err && err.errMsg) || '网络错误')),
      })
    })
  }
  // HMR 兜底：loginUser 缓存版本若不兼容，走页内直连
  // POST {baseUrl}/api/auth/user/login —— Spring Boot 登录接口，返回 { token, expiresIn, user }
  async function loginUserDirect({ username, password }) {
    return new Promise((resolve, reject) => {
      uni.request({
        url: getServerBaseUrl() + '/api/auth/user/login',
        method: 'POST',
        data: { username, password },
        header: { 'Content-Type': 'application/json' },
        success: (res) => {
          const d = res && res.data ? res.data : null
          if (!d) return reject(new Error('登录接口无响应'))
          if (d.code === 0 || d.code === 200 || d.success === true) {
            const vo = d.data || {}
            // 后端 UserLoginVO: { token, expiresIn, user }
            if (vo && vo.token) {
              setTokens({ accessToken: vo.token, refreshToken: vo.token, user: vo.user })
            }
            return resolve(vo)
          }
          reject(new Error(d.msg || d.message || '登录失败'))
        },
        fail: (err) => reject(new Error((err && err.errMsg) || '网络错误')),
      })
    })
  }

  export default {
    data() {
      return {
        daySettingsStore: useDaySettingsStore(),
        // 当前是登录 Tab 还是注册 Tab（仅非微信账号密码模式使用）
        authMode: 'login',
        authLoading: false,
        // 用户名密码表单（非微信模式；用户名即登录账号）
        authForm: {
          username: '',
          password: '',
          confirmPassword: '',
        },
        // 找回密码：1=输入用户名 2=输入绑定邮箱+新密码
        forgotStep: 1,
        // 预检返回的脱敏邮箱，用作邮箱输入框 placeholder 提示
        forgotEmailHint: '',
        forgotForm: {
          username: '',
          email: '',
          newPassword: '',
          confirmPassword: '',
        },
        // 密码明暗切换开关（常驻小眼睛，切换输入框也不会重置）
        pwdVisible: {
          password: false,
          confirm: false,
          forgotNew: false,
          forgotConfirm: false,
        },
        statusType: '',
        statusMessage: '',
        // 路由模式：'checking' 探测中 | 'local' 本地后端可达(走账号密码) | 'cloud' 云开发/后端不可达
        localMode: 'checking',
        // 服务器不可达兜底面板
        currentBaseUrl: '',
        retesting: false,
        // 从服务器设置页返回时是否自动重测（运行时标志，非响应式）
        retestOnShow: false,
        // 微信登录完善信息表单（新用户首登）
        showProfileForm: false,
        wxProfile: {
          nickname: '',
          avatarTempPath: '', // chooseAvatar 返回的临时路径
        },
      }
    },
    async onLoad(options) {
      this.daySettingsStore.load()
      // 支持通过参数指定模式：/pages/login/login?mode=register
      if (options && options.mode === 'register') this.authMode = 'register'

      // 已登录则直接返回
      if (isLoggedIn()) {
        setTimeout(() => uni.navigateBack({ fail: () => uni.switchTab({ url: '/pages/index/index' }) }), 0)
        return
      }

      // #ifdef MP-WEIXIN
      // 微信小程序环境：纯云开发登录，不走 HTTP 请求，跳过服务器检测
      this.localMode = 'cloud'
      if (isCloudLoginMode() && isLoggedIn()) {
        setTimeout(() => uni.navigateBack({ fail: () => uni.switchTab({ url: '/pages/index/index' }) }), 0)
      }
      // #endif

      // #ifndef MP-WEIXIN
      // 非微信环境：自动探测本地后端（Spring Boot）连通性
      this.currentBaseUrl = getServerBaseUrl()
      try {
        // isLocalServerAvailable 内部会 ping /api/auth/... 健康检查，5s 内缓存
        const ok = await isLocalServerAvailable(true)
        // 可达 → local 模式显示账号密码表单；不可达 → cloud 模式显示兜底面板
        this.localMode = ok ? 'local' : 'cloud'
      } catch (e) {
        this.localMode = 'cloud'
      }
      this.currentBaseUrl = getServerBaseUrl()
      // #endif
    },
    // 从服务器设置页 navigateBack 回来时自动重测一次，避免用户改完 IP 还得手动点
    onShow() {
      // #ifndef MP-WEIXIN
      if (this.retestOnShow) {
        this.retestOnShow = false
        this.retestConnection()
      }
      // #endif
    },
    methods: {
      /** 密码小眼睛：切换明文/密文 */
      togglePwd(key) {
        if (!Object.prototype.hasOwnProperty.call(this.pwdVisible, key)) return
        this.pwdVisible[key] = !this.pwdVisible[key]
      },
      switchMode(m) {
        if (this.authLoading || this.authMode === m) return
        // 进入找回密码时重置为第一步；离开时清空临时输入
        if (m === 'forgot') {
          this.forgotStep = 1
          this.forgotEmailHint = ''
          this.forgotForm = { username: this.authForm.username.trim(), email: '', newPassword: '', confirmPassword: '' }
        } else {
          this.forgotStep = 1
          this.forgotEmailHint = ''
          this.forgotForm = { username: '', email: '', newPassword: '', confirmPassword: '' }
        }
        this.authMode = m
        this.statusMessage = ''
        this.statusType = ''
        // 切换模式时恢复密码为密文，避免上一次的明文状态带过去
        this.pwdVisible = { password: false, confirm: false, forgotNew: false, forgotConfirm: false }
      },
      /** 找回密码 → 返回登录（保留已输入的用户名） */
      backToLogin() {
        if (this.authLoading) return
        this.authForm.username = this.forgotForm.username || this.authForm.username
        this.authMode = 'login'
        this.forgotStep = 1
        this.forgotEmailHint = ''
        this.forgotForm = { username: '', email: '', newPassword: '', confirmPassword: '' }
        this.setStatus('', '')
      },
      /**
       * 找回密码两步流程：
       * 第一步 用户名 → 预检拿脱敏邮箱提示（未绑定邮箱则无法继续）
       * 第二步 完整邮箱 + 新密码 → 校验通过后保存，失败（邮箱不符/用户名不存在）不允许保存
       */
      async handleForgot() {
        if (this.authLoading) return
        const username = (this.forgotForm.username || '').trim()
        this.statusMessage = ''
        this.statusType = ''

        if (this.forgotStep === 1) {
          if (!username) return uni.showToast({ title: '请输入用户名', icon: 'none' })
          this.authLoading = true
          try {
            const hint = await forgotPasswordPrecheck(username)
            if (!hint || !hint.emailBound) {
              this.setStatus('error', '该账号未绑定邮箱，无法自助找回密码')
              return
            }
            this.forgotForm.username = hint.username || username
            this.forgotEmailHint = hint.maskedEmail || ''
            this.forgotStep = 2
            this.setStatus('success', '请补全绑定邮箱并设置新密码')
          } catch (e) {
            this.setStatus('error', e.message || '用户名不存在或查询失败')
          } finally {
            this.authLoading = false
          }
          return
        }

        // 第二步：校验输入
        const email = (this.forgotForm.email || '').trim()
        const newPassword = this.forgotForm.newPassword || ''
        const confirmPassword = this.forgotForm.confirmPassword || ''
        if (!email) return uni.showToast({ title: '请输入绑定邮箱', icon: 'none' })
        if (!/^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/.test(email)) {
          return uni.showToast({ title: '邮箱格式不正确', icon: 'none' })
        }
        if (newPassword.length < 6 || newPassword.length > 30) {
          return uni.showToast({ title: '新密码长度需 6-30 位', icon: 'none' })
        }
        if (newPassword !== confirmPassword) {
          return uni.showToast({ title: '两次输入的新密码不一致', icon: 'none' })
        }

        this.authLoading = true
        try {
          await resetPassword({ username, email, newPassword, confirmPassword })
          uni.showToast({ title: '新密码已保存', icon: 'success' })
          this.authForm.username = username
          this.authForm.password = ''
          this.authMode = 'login'
          this.pwdVisible = { password: false, confirm: false, forgotNew: false, forgotConfirm: false }
          this.forgotStep = 1
          this.forgotEmailHint = ''
          this.forgotForm = { username: '', email: '', newPassword: '', confirmPassword: '' }
          this.setStatus('success', '新密码已保存，请用新密码登录')
        } catch (e) {
          // 邮箱与绑定邮箱不一致 / 用户名不存在时后端直接拒绝保存
          this.setStatus('error', e.message || '保存失败')
        } finally {
          this.authLoading = false
        }
      },
      /**
       * 重新检测服务器连通性（登录页"重新检测"按钮）
       * 强制重测，避免命中 5 秒缓存
       */
      async retestConnection() {
        // #ifndef MP-WEIXIN
        this.retesting = true
        this.localMode = 'checking'
        this.setStatus('', '')
        try {
          const ok = await isLocalServerAvailable(true)
          this.localMode = ok ? 'local' : 'cloud'
          if (ok) this.setStatus('success', '服务器连接成功，请登录')
        } catch (e) {
          this.localMode = 'cloud'
        } finally {
          this.retesting = false
          this.currentBaseUrl = getServerBaseUrl()
        }
        // #endif
      },
      /**
       * 跳转服务器设置页（登录前即可配置，解决死锁）
       * 标记 onShow 返回时自动重测
       */
      goServerConfig() {
        this.retestOnShow = true
        uni.navigateTo({
          url: '/subpkg-secondary/serverConfig/serverConfig',
        })
      },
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
      handleBack() {
        uni.navigateBack({
          fail: () => uni.switchTab({ url: '/pages/index/index' }),
        })
      },
      /**
       * 进入演示模式（网页演示环境：后端不可达时，零依赖体验全部本地功能）
       */
      enterDemo() {
        if (this.authLoading) return
        enterDemoMode()
        this.setStatus('success', '已进入演示模式，正在进入应用…')
        setTimeout(() => {
          uni.reLaunch({
            url: '/pages/index/index',
          })
        }, 500)
      },

      // ============ 微信登录（纯云函数，无 HTTP 请求） ============
      // #ifdef MP-WEIXIN
      /**
       * 微信一键登录入口
       * 流程：cloudLogin() → wx.login + 云数据库查/建用户
       *   - 老用户：直接登录成功
       *   - 新用户：显示完善信息表单（选头像 + 输昵称）
       */
      async handleWxLogin() {
        this.authLoading = true
        this.setStatus('', '')
        try {
          const { user, isNew } = await cloudLogin()
          if (isNew) {
            this.showProfileForm = true
            this.wxProfile.nickname = ''
            this.setStatus('success', '登录成功，请完善个人信息')
          } else {
            this._onWxLoginSuccess(user)
          }
        } catch (e) {
          this.setStatus('error', '微信登录失败：' + (e.message || ''))
        } finally {
          this.authLoading = false
        }
      },

      /**
       * chooseAvatar 回调：拿到头像临时文件路径
       */
      onChooseAvatar(e) {
        if (e && e.detail && e.detail.avatarUrl) {
          this.wxProfile.avatarTempPath = e.detail.avatarUrl
        }
      },

      /**
       * nickname 输入框失焦回调
       * 微信小程序 type="nickname" 的 input 在 blur 时才会真正写入 value
       */
      onNicknameBlur(e) {
        if (e && e.detail && e.detail.value) {
          this.wxProfile.nickname = e.detail.value
        }
      },

      /**
       * 完善信息表单的确认按钮
       * 流程：上传头像到云存储 → 云数据库更新资料 → 登录完成
       */
      async handleWxLoginConfirm() {
        const nickname = (this.wxProfile.nickname || '').trim()
        if (!nickname) {
          return uni.showToast({ title: '请输入昵称', icon: 'none' })
        }
        this.authLoading = true
        this.setStatus('', '')
        try {
          let avatarUrl = ''
          if (this.wxProfile.avatarTempPath) {
            try {
              avatarUrl = await uploadAvatar(this.wxProfile.avatarTempPath)
            } catch (e) {
              console.warn('头像上传失败，继续登录流程', e)
            }
          }
          const updated = await cloudUpdateProfile({ nickname, avatarUrl })
          this._onWxLoginSuccess(updated)
        } catch (e) {
          this.setStatus('error', '资料更新失败：' + (e.message || ''))
        } finally {
          this.authLoading = false
        }
      },

      /**
       * 微信登录成功后的统一处理
       */
      _onWxLoginSuccess(user) {
        this.setStatus('success', '登录成功')
        uni.showToast({ title: '成功', icon: 'success' })
        uni.$emit && uni.$emit('cloud-user-changed', user)
        setTimeout(() => {
          uni.navigateBack({
            fail: () => uni.switchTab({ url: '/pages/index/index' }),
          })
        }, 600)
      },
      // #endif
      /**
       * 账号密码登录/注册主入口（非微信环境）
       * 流程：校验表单 → 注册模式先调 POST /api/auth/user/register（失败且报错"确认密码"相关则走 registerUserFallback 直连）
       *      → 统一调 POST /api/auth/user/login（loginUser 失败再走 loginUserDirect 直连兜底）
       *      → setTokens 写本地 storage → uni.$emit('cloud-user-changed') → 返回上一页
       */
      async handleAuth() {
        if (!this.authForm.username || !this.authForm.password) {
          return uni.showToast({ title: '请填写用户名和密码', icon: 'none' })
        }
        if (this.authMode === 'register') {
          if (!this.authForm.confirmPassword) {
            return uni.showToast({ title: '请填写确认密码', icon: 'none' })
          }
          if (this.authForm.password !== this.authForm.confirmPassword) {
            return uni.showToast({ title: '两次输入的密码不一致', icon: 'none' })
          }
          if (this.authForm.password.length < 6 || this.authForm.password.length > 30) {
            return uni.showToast({ title: '密码长度需 6-30 位', icon: 'none' })
          }
          if (this.authForm.username.length < 3 || this.authForm.username.length > 30) {
            return uni.showToast({ title: '用户名长度需 3-30 字符', icon: 'none' })
          }
        }
        this.authLoading = true
        this.setStatus('', '')
        try {
          if (this.authMode === 'register') {
            const regPayload = {
              username: this.authForm.username.trim(),
              password: this.authForm.password,
              confirmPassword: this.authForm.confirmPassword,
            }
            try {
              await registerUser(regPayload)
            } catch (regErr) {
              // 兼容旧编译缓存：若后端提示"确认密码必填/两次密码不一致"，说明打包产物里的 registerUser 还没带 confirmPassword，
              // 则直接走页内直连 registerUserFallback 重发一次
              const msg = (regErr && regErr.message) || ''
              if (msg.indexOf('确认密码必填') >= 0 || msg.indexOf('两次密码不一致') >= 0) {
                await registerUserFallback(regPayload)
              } else {
                throw regErr
              }
            }
          }
          const loginPayload = {
            username: this.authForm.username.trim(),
            password: this.authForm.password,
          }
          let vo
          try {
            vo = await loginUser(loginPayload)
          } catch (loginErr) {
            vo = await loginUserDirect(loginPayload)
          }
          // 校验持久化结果：后端响应未携带 token 字段时再兜底走一次直连
          if (!isLoggedIn()) {
            vo = await loginUserDirect(loginPayload)
          }
          this.setStatus('success', this.authMode === 'register' ? '注册并登录成功' : '登录成功')
          uni.showToast({ title: '成功', icon: 'success' })
          // 通知其他页面登录态已变化
          uni.$emit && uni.$emit('cloud-user-changed', me())
          setTimeout(() => {
            uni.navigateBack({
              fail: () => uni.switchTab({ url: '/pages/index/index' }),
            })
          }, 600)
        } catch (e) {
          this.setStatus('error', e.message || '操作失败')
        } finally {
          this.authLoading = false
        }
      },
    },
  }
</script>

<style scoped>
  .container {
    min-height: 100vh;
    background-color: var(--bg-primary);
    padding: 40px 24px 60px;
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

  .login-card {
    background: var(--bg-secondary);
    border-radius: 24px;
    padding: 28px 22px 24px;
    box-shadow: 0 10px 30px rgba(0, 0, 0, 0.04);
  }

  .logo-area {
    display: flex;
    flex-direction: column;
    align-items: center;
    margin-bottom: 22px;
  }

  .logo-circle {
    width: 64px;
    height: 64px;
    border-radius: 50%;
    background: linear-gradient(135deg, var(--primary, #379bff), var(--primary-deep, #0048ff));
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 6px 16px rgba(55, 155, 255, 0.3);
    margin-bottom: 12px;
  }

  .logo-icon {
    width: 34px;
    height: 34px;
    background-color: #ffffff;
    -webkit-mask-image: url('@/static/profile.svg');
    mask-image: url('@/static/profile.svg');
    -webkit-mask-size: 100% 100%;
    mask-size: 100% 100%;
    -webkit-mask-repeat: no-repeat;
    mask-repeat: no-repeat;
  }

  .app-title {
    font-size: 22px;
    font-weight: 700;
    color: var(--text-primary);
    line-height: 1.2;
  }

  .app-subtitle {
    font-size: 13px;
    color: var(--text-muted);
    margin-top: 6px;
    text-align: center;
  }

  .auth-tabs {
    display: flex;
    background: var(--bg-tertiary);
    border-radius: 10px;
    padding: 3px;
    margin-bottom: 18px;
  }

  .auth-tab {
    flex: 1;
    text-align: center;
    padding: 9px 0;
    border-radius: 8px;
    font-size: 14px;
    color: var(--text-muted);
    transition: all 0.2s;
  }

  .auth-tab.active {
    background: var(--bg-secondary);
    color: var(--text-primary);
    font-weight: 600;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.06);
  }

  .form-item {
    margin-bottom: 14px;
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

  .form-tip {
    display: block;
    margin-top: 6px;
    font-size: 12px;
    color: var(--text-muted);
    line-height: 1.5;
  }

  /* 忘记密码：登录页内的独立表单 */
  .forgot-panel {
    margin-top: 6px;
  }

  .forgot-title {
    font-size: 16px;
    font-weight: 600;
    color: var(--text-primary);
    margin-bottom: 4px;
  }

  .forgot-desc {
    font-size: 12.5px;
    color: var(--text-muted);
    line-height: 1.5;
    margin-bottom: 14px;
  }

  .forgot-row {
    display: flex;
    justify-content: flex-end;
    margin-top: 12px;
  }

  .forgot-link {
    font-size: 13px;
    color: var(--primary, #379bff);
  }

  .forgot-link:active {
    opacity: 0.6;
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
    margin-top: 6px;
    box-shadow: 0 6px 16px rgba(55, 155, 255, 0.25);
  }

  .btn-primary[disabled] {
    opacity: 0.6;
    box-shadow: none;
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

  .back-link {
    text-align: center;
    color: var(--text-muted);
    font-size: 13px;
    padding: 6px 0;
  }

  .back-link:active {
    opacity: 0.6;
  }

  .back-row {
    display: flex;
    justify-content: center;
    gap: 24px;
    margin-top: 18px;
  }

  /* ============ 服务器不可达兜底面板 ============ */
  .server-offline-panel {
    background: rgba(255, 90, 93, 0.08);
    border: 1px dashed rgba(255, 90, 93, 0.35);
    border-radius: 14px;
    padding: 16px 14px;
    margin-top: 6px;
  }

  .server-offline-title {
    font-size: 15px;
    font-weight: 600;
    color: var(--danger, #ff5a5d);
    margin-bottom: 6px;
  }

  .server-offline-desc {
    font-size: 12px;
    color: var(--text-secondary);
    word-break: break-all;
    line-height: 1.5;
  }

  .server-offline-tip {
    font-size: 12px;
    color: var(--text-muted);
    margin-top: 6px;
    line-height: 1.5;
  }

  .server-offline-tip.demo-tip {
    margin-top: 14px;
    text-align: center;
    color: var(--success, #2ed573);
    font-weight: 500;
  }

  .btn-demo {
    width: 100%;
    margin-top: 10px;
    background: linear-gradient(135deg, var(--success, #2ed573), #1fa855);
    color: #fff;
    border: none;
    border-radius: 14px;
    height: 48px;
    line-height: 48px;
    font-size: 15px;
    font-weight: 600;
    box-shadow: 0 6px 16px rgba(46, 213, 115, 0.25);
  }

  .btn-demo[disabled] {
    opacity: 0.6;
    box-shadow: none;
  }

  .server-offline-actions {
    display: flex;
    gap: 10px;
    margin-top: 14px;
  }

  .btn-secondary,
  .btn-outline {
    flex: 1;
    height: 42px;
    line-height: 42px;
    border-radius: 21px;
    font-size: 14px;
    margin: 0;
    border: none;
  }

  .btn-secondary {
    background: var(--bg-tertiary);
    color: var(--text-primary);
  }

  .btn-outline {
    background: transparent;
    color: var(--primary, #379bff);
    border: 1px solid var(--primary, #379bff);
  }

  .btn-secondary[disabled],
  .btn-outline[disabled] {
    opacity: 0.6;
  }

  /* ============ 微信环境内部切换样式 ============ */
  .auth-tabs-inner {
    display: flex;
    background: var(--bg-tertiary);
    border-radius: 10px;
    padding: 3px;
    margin-bottom: 18px;
  }

  .auth-tab-inner {
    flex: 1;
    text-align: center;
    padding: 9px 0;
    border-radius: 8px;
    font-size: 14px;
    color: var(--text-muted);
    transition: all 0.2s;
  }

  .auth-tab-inner.active {
    background: var(--bg-secondary);
    color: var(--text-primary);
    font-weight: 600;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.06);
  }

  /* ============ 云开发模式样式 ============ */
  .btn-wx-login {
    width: 100%;
    background: #07c160;
    color: #fff;
    border: none;
    border-radius: 14px;
    height: 50px;
    line-height: 50px;
    font-size: 15px;
    font-weight: 600;
    box-shadow: 0 6px 16px rgba(7, 193, 96, 0.25);
  }

  .btn-wx-login[disabled] {
    opacity: 0.6;
    box-shadow: none;
  }

  .checking-placeholder {
    display: flex;
    align-items: center;
    justify-content: center;
    height: 120px;
  }

  .checking-text {
    font-size: 14px;
    color: var(--text-muted);
  }

  /* 完善信息表单 */
  .profile-form {
    margin-top: 8px;
  }

  .avatar-picker {
    display: flex;
    flex-direction: column;
    align-items: center;
  }

  .avatar-btn {
    width: 80px;
    height: 80px;
    padding: 0;
    margin: 8px 0 0;
    border-radius: 50%;
    background: var(--bg-tertiary);
    border: 2px dashed var(--text-muted);
    display: flex;
    align-items: center;
    justify-content: center;
    overflow: hidden;
    line-height: normal;
  }

  .avatar-btn::after {
    border: none;
  }

  .avatar-preview {
    width: 76px;
    height: 76px;
    border-radius: 50%;
  }

  .avatar-placeholder {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 100%;
    height: 100%;
  }

  .avatar-placeholder-text {
    font-size: 12px;
    color: var(--text-muted);
  }
</style>
