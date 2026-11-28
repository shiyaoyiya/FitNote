<!--
 * ============================================================
 * 页面：服务器设置（本地后端地址配置 + 连通性测试）
 * 路由：/subpkg-secondary/serverConfig/serverConfig
 *       入口："我的"页 → 设置 → 服务器设置 navigateTo 进入
 * 职责：让用户在小程序内手动配置后端 Spring Boot 地址（IP+端口），
 *       切换 WiFi/手机热点时无需改代码重编译；支持自动检测可达性、
 *       测试连接、保存到本地、恢复默认。
 * 数据流：与 utils/serverConfig.js 联动 ——
 *        自定义地址存本地 storage 键 fitnote_custom_server_url，
 *        优先级：自定义地址 > H5 自动检测 > 代码内 ENV_MODE 静态配置；
 *        连通性测试调 utils/serverBackup.js 的 isLocalServerAvailable()；
 *        连接成功后 rememberCurrentBaseUrl() 记住当前地址，下次优先尝试。
 *        注意：本配置仅作用于"本地后端模式"，微信云开发备份走另一套链路。
 * ============================================================
 -->
<template>
  <scroll-view class="container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }">
    <view class="config-card">
      <view class="section-title">服务器地址</view>
      <view class="desc">默认自动检测并连接已保存的服务器地址；切换 WiFi / 手机热点时若连接失败，再手动修改 IP 即可。</view>

      <!-- 自动检测状态：onMounted 自动跑一次，可达则记住地址 -->
      <view class="auto-detect-row">
        <view class="auto-detect-status">
          <view v-if="autoChecking" class="status-spinner"></view>
          <text v-else-if="autoResult === 'ok'" class="status-icon">✅</text>
          <text v-else-if="autoResult === 'fail'" class="status-icon">❌</text>
          <text v-else class="status-icon">🔍</text>
          <text class="status-text" :class="{ ok: autoResult === 'ok', fail: autoResult === 'fail' }">
            {{ autoChecking ? '正在自动检测连接…' : (autoResult === 'ok' ? '已自动连接成功' : (autoResult === 'fail' ? '未检测到服务器，请确认后端已启动或手动配置' : '等待检测')) }}
          </text>
        </view>
        <button class="btn-auto" @click="autoDetect" :disabled="autoChecking">重新检测</button>
      </view>
      <view v-if="autoResult === 'ok'" class="auto-ok-tip">
        <text class="auto-ok-text">当前已记住连接地址：{{ currentBaseUrl }}</text>
      </view>

      <view class="input-group">
        <text class="input-label">服务器 IP 地址</text>
        <view class="input-row">
          <text class="protocol">http://</text>
          <input class="ip-input" :value="ipInput" @input="onIpInput" placeholder="例如 192.168.1.100" maxlength="30" />
        </view>
      </view>

      <view class="input-group">
        <text class="input-label">端口</text>
        <input class="port-input" :value="portInput" @input="onPortInput" placeholder="8088" type="number" maxlength="6" />
      </view>

      <view class="preview-row">
        <text class="preview-label">当前地址：</text>
        <text class="preview-url">{{ previewUrl }}</text>
      </view>

      <view class="status-row" v-if="testing">
        <view class="status-spinner"></view>
        <text class="status-text">正在测试连接...</text>
      </view>
      <view class="status-row" v-else-if="testResult !== null">
        <text class="status-icon">{{ testResult ? '✅' : '❌' }}</text>
        <text class="status-text" :class="{ ok: testResult, fail: !testResult }">
          {{ testResult ? '连接成功' : '连接失败，请检查 IP 和端口' }}
        </text>
      </view>

      <view class="btn-group">
        <button class="btn-test" @click="testConnection" :disabled="testing">测试连接</button>
        <button class="btn-save" @click="saveConfig" :disabled="saving">保存</button>
      </view>

      <view class="section-title" style="margin-top: 30px;">当前生效地址</view>
      <view class="info-row">
        <text class="info-label">SERVER_BASE_URL</text>
        <text class="info-value">{{ currentBaseUrl }}</text>
      </view>
      <view class="info-row">
        <text class="info-label">ENV_MODE</text>
        <text class="info-value">{{ serverEnv }}</text>
      </view>

      <button class="btn-reset" @click="resetConfig">恢复默认地址</button>

      <view class="tips">
        <text class="tips-title">提示</text>
        <text class="tips-item">· 查看电脑 IP：Windows 上按 Win+R，输入 cmd，运行 ipconfig，找到 IPv4 地址</text>
        <text class="tips-item">· 手机和电脑需连接同一个 WiFi（校园网/企业网可能有 AP 隔离，无法互通）</text>
        <text class="tips-item">· 如果 Windows 防火墙阻止了连接，请放行 8088 端口入站规则</text>
        <text class="tips-item">· 手机热点模式：电脑 IP 通常为 192.168.x.x，热点网关即为电脑 IP</text>
      </view>
    </view>
  </scroll-view>
</template>

<script>
  import { useDaySettingsStore } from '@/stores/daySettings.js'
  import { getCustomServerUrl, setCustomServerUrl, getServerBaseUrl, SERVER_ENV, rememberCurrentBaseUrl } from '@/utils/serverConfig.js'
  import { isLocalServerAvailable } from '@/utils/serverBackup.js'

  export default {
    data() {
      return {
        daySettingsStore: useDaySettingsStore(),
        // IP / 端口输入框内容（协议前缀 http:// 固定，端口默认 8088）
        ipInput: '',
        portInput: '8088',
        testing: false,        // "测试连接"按钮 loading
        testResult: null,      // 测试结果：true 成功 / false 失败 / null 未测
        saving: false,
        // 自动检测状态
        autoChecking: false,
        autoResult: null, // 'ok' | 'fail' | null
        currentBaseUrl: getServerBaseUrl(), // 当前生效的完整 base URL（响应式展示）
        serverEnv: SERVER_ENV, // 当前编译环境模式 local/lan/prod
      }
    },
    computed: {
      /** 预览地址：实时拼出 http://{ip}:{port}，随输入变化 */
      previewUrl() {
        const ip = this.ipInput.trim()
        const port = this.portInput.trim() || '8088'
        if (!ip) return '(未配置)'
        return `http://${ip}:${port}`
      },
    },
    /** 首次挂载：回显已保存的自定义地址，并自动跑一次连通性检测 */
    mounted() {
      this.loadCurrentConfig()
      this.autoDetect()
    },
    methods: {
      /** 从 serverConfig.js 读已保存的自定义地址，反解出 IP 和端口回填到输入框 */
      loadCurrentConfig() {
        const customUrl = getCustomServerUrl()
        if (customUrl) {
          // 形如 http://192.168.1.100:8088 → 拆出 host 和 port
          const match = customUrl.match(/^https?:\/\/([^:]+):(\d+)/)
          if (match) {
            this.ipInput = match[1]
            this.portInput = match[2]
          } else {
            // 无端口的情况，去掉协议前缀当作 IP
            this.ipInput = customUrl.replace(/^https?:\/\//, '')
          }
        } else {
          this.currentBaseUrl = getServerBaseUrl()
        }
      },
      /**
       * 自动检测当前生效地址是否可达：
       * 可达 → 自动记住该地址（下次优先尝试），无需用户手动配置；
       * 不可达 → 提示用户确认后端已启动，或手动输入新的 IP。
       */
      async autoDetect() {
        this.autoChecking = true
        this.autoResult = null
        try {
          // isLocalServerAvailable(showLoading=true) 实际发一次探测请求判断后端在线
          const ok = await isLocalServerAvailable(true)
          this.autoResult = ok ? 'ok' : 'fail'
          if (ok) {
            // 小程序/App 端无法像 H5 一样自动推导地址，记住最近一次可达地址
            rememberCurrentBaseUrl()
            this.currentBaseUrl = getServerBaseUrl()
          }
        } catch (e) {
          this.autoResult = 'fail'
        } finally {
          this.autoChecking = false
        }
      },
      onIpInput(e) {
        this.ipInput = e.detail.value
        this.testResult = null
      },
      onPortInput(e) {
        this.portInput = e.detail.value
        this.testResult = null
      },
      /** 用输入框内容拼出完整 http://ip:port 地址 */
      buildUrl() {
        const ip = this.ipInput.trim()
        if (!ip) return ''
        const port = this.portInput.trim() || '8088'
        return `http://${ip}:${port}`
      },
      /**
       * 测试连接：先把输入地址临时写入自定义地址 storage（立即生效），
       * 再调 isLocalServerAvailable 探测，展示成功/失败结果。
       */
      async testConnection() {
        const url = this.buildUrl()
        if (!url) {
          uni.showToast({ title: '请输入服务器 IP', icon: 'none' })
          return
        }
        this.testing = true
        this.testResult = null
        try {
          setCustomServerUrl(url)
          const available = await isLocalServerAvailable(true)
          this.testResult = available
        } catch (e) {
          this.testResult = false
        } finally {
          this.testing = false
        }
      },
      /** 保存：把当前输入地址持久化到 fitnote_custom_server_url，后续所有请求自动走该地址 */
      saveConfig() {
        const url = this.buildUrl()
        if (!url) {
          uni.showToast({ title: '请输入服务器 IP', icon: 'none' })
          return
        }
        this.saving = true
        setCustomServerUrl(url)
        this.currentBaseUrl = getServerBaseUrl()
        uni.showToast({ title: '保存成功', icon: 'success' })
        this.saving = false
      },
      /** 恢复默认：清空自定义地址，回退到代码内 ENV_MODE 静态配置 */
      resetConfig() {
        uni.showModal({
          title: '恢复默认',
          content: '将清除自定义服务器地址，恢复使用代码中的默认配置。确定吗？',
          success: (res) => {
            if (res.confirm) {
              setCustomServerUrl('')
              this.ipInput = ''
              this.portInput = '8088'
              this.testResult = null
              uni.showToast({ title: '已恢复默认', icon: 'success' })
            }
          },
        })
      },
    },
  }
</script>

<style scoped>
  .container {
    min-height: 100vh;
    background-color: var(--bg-primary);
  }

  .config-card {
    padding: 20px 16px 40px;
    max-width: 480px;
    margin: 0 auto;
  }

  .section-title {
    font-size: 16px;
    font-weight: 700;
    color: var(--text-primary);
    margin-bottom: 8px;
  }

  .desc {
    font-size: 13px;
    color: var(--text-secondary);
    margin-bottom: 20px;
    line-height: 1.5;
  }

  .input-group {
    margin-bottom: 16px;
  }

  .input-label {
    display: block;
    font-size: 14px;
    color: var(--text-secondary);
    margin-bottom: 8px;
  }

  .input-row {
    display: flex;
    align-items: center;
    background: var(--bg-tertiary);
    border-radius: 12px;
    padding: 0 12px;
    height: 48px;
  }

  .protocol {
    font-size: 14px;
    color: var(--text-secondary);
    flex-shrink: 0;
  }

  .ip-input {
    flex: 1;
    font-size: 16px;
    color: var(--text-primary);
    height: 48px;
  }

  .port-input {
    width: 100%;
    height: 48px;
    background: var(--bg-tertiary);
    border-radius: 12px;
    padding: 0 12px;
    font-size: 16px;
    color: var(--text-primary);
    box-sizing: border-box;
  }

  .preview-row {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 16px;
    flex-wrap: wrap;
  }

  .preview-label {
    font-size: 13px;
    color: var(--text-secondary);
    flex-shrink: 0;
  }

  .preview-url {
    font-size: 14px;
    color: var(--primary);
    font-weight: 600;
    word-break: break-all;
  }

  .status-row {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 16px;
  }

  .auto-detect-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    background: var(--bg-tertiary);
    border-radius: 12px;
    padding: 12px 14px;
    margin-bottom: 8px;
  }

  .auto-detect-status {
    display: flex;
    align-items: center;
    gap: 8px;
    flex: 1;
    min-width: 0;
  }

  .btn-auto {
    flex-shrink: 0;
    height: 34px;
    line-height: 34px;
    padding: 0 16px;
    border-radius: 17px;
    font-size: 13px;
    background: var(--primary);
    color: #fff;
    border: none;
    margin: 0;
  }

  .btn-auto[disabled] {
    opacity: 0.6;
  }

  .auto-ok-tip {
    background: rgba(46, 213, 115, 0.1);
    border-radius: 10px;
    padding: 9px 14px;
    margin-bottom: 16px;
  }

  .auto-ok-text {
    font-size: 12px;
    color: var(--success, #2ed573);
    word-break: break-all;
  }

  .status-spinner {
    width: 18px;
    height: 18px;
    border: 2px solid var(--border-color);
    border-top-color: var(--primary);
    border-radius: 50%;
    animation: spin 0.8s linear infinite;
  }

  @keyframes spin {
    to { transform: rotate(360deg); }
  }

  .status-icon {
    font-size: 18px;
  }

  .status-text {
    font-size: 14px;
    color: var(--text-secondary);
  }

  .status-text.ok { color: #4caf50; }
  .status-text.fail { color: #f44336; }

  .btn-group {
    display: flex;
    gap: 12px;
    margin-bottom: 8px;
  }

  .btn-test, .btn-save {
    flex: 1;
    height: 44px;
    border-radius: 22px;
    font-size: 15px;
    font-weight: 600;
    display: flex;
    align-items: center;
    justify-content: center;
    border: none;
  }

  .btn-test {
    background: var(--bg-tertiary);
    color: var(--text-primary);
  }

  .btn-save {
    background: var(--primary);
    color: #fff;
  }

  .btn-test:active, .btn-save:active {
    opacity: 0.8;
  }

  .info-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 12px 0;
    border-bottom: 1px solid var(--border-color);
  }

  .info-label {
    font-size: 13px;
    color: var(--text-secondary);
    flex-shrink: 0;
  }

  .info-value {
    font-size: 13px;
    color: var(--text-primary);
    text-align: right;
    word-break: break-all;
  }

  .btn-reset {
    width: 100%;
    height: 44px;
    border-radius: 22px;
    background: var(--bg-tertiary);
    color: var(--text-secondary);
    font-size: 14px;
    margin-top: 16px;
    border: none;
  }

  .btn-reset:active {
    opacity: 0.8;
  }

  .tips {
    margin-top: 24px;
    padding: 16px;
    background: var(--bg-tertiary);
    border-radius: 12px;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  .tips-title {
    font-size: 14px;
    font-weight: 600;
    color: var(--text-primary);
    margin-bottom: 4px;
  }

  .tips-item {
    font-size: 12px;
    color: var(--text-secondary);
    line-height: 1.6;
  }
</style>
