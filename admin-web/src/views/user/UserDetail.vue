<!--
 * ============================================================
 * 页面：用户画像详情（UserDetail）
 * 路由：/user/detail?id=xxx（隐藏路由，不在菜单中显示；
 *       从"用户管理"列表点用户行跳转进入，权限 user:list）
 * 职责：单个用户的 360° 档案页——
 *       ① 基础资料（头像/登录方式/注册与活跃时间，可封禁/解封）；
 *       ② 4 大核心指标卡 + 近30天累计容量趋势折线图 + 部位容量分布饼图；
 *       ③ 底部 3 个 Tab 分页列表：该用户的备份历史 / 分享模板 / 反馈历史。
 * 数据流：
 *   GET /admin/user/{id}                 用户基础资料
 *   GET /admin/user/{id}/training-stats  训练统计（趋势/部位分布/4指标）
 *   GET /admin/user/{id}/share-templates 该用户分享的模板分页
 *   GET /admin/backup/list?userId=xxx   该用户的备份分页
 *   GET /admin/feedback/page?userId=xxx  该用户的反馈分页
 *   PUT /admin/user/{id}/ban | /unban    封禁 / 解封
 *   GET /admin/backup/{id}/download      下载备份（blob，必须带 token）
 *   GET /admin/backup/{id}/preview       备份详情预览（与备份列表共用 BackupPreviewDialog 组件）
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <!-- 用户档案头：头像 + 用户名 + 关键元信息 + 状态与封禁操作，合成一张卡，不再单独占一整行页头 -->
    <el-card shadow="never" v-loading="loading.profile" class="profile-card">
      <div class="profile-header">
        <div class="avatar">
          <img v-if="resolveAvatarUrl(user?.avatarUrl)" :src="resolveAvatarUrl(user?.avatarUrl)" alt="" />
          <span v-else>{{ (user?.username || '?').slice(0, 1) }}</span>
        </div>

        <div class="profile-info">
          <div class="nickname-row">
            <h2 class="nickname">{{ user?.username || '用户 #' + userId }}</h2>
            <span class="dot" :class="user?.status === 1 ? 'ok' : 'no'">
              <i></i>{{ user?.status === 1 ? '正常' : '已封禁' }}
            </span>
            <span class="uid">ID {{ user?.id || userId }}</span>
          </div>

          <div class="meta-line">
            <span class="meta-item"><b>用户名</b>{{ user?.username || '-' }}</span>
            <span class="meta-item"><b>邮箱</b>{{ user?.emailBound ? user?.emailMasked : '未绑定' }}</span>
            <span class="meta-item"><b>登录方式</b>{{ loginTypeText(user?.loginType) }}</span>
            <span class="meta-item"><b>注册</b>{{ formatTime(user?.registerTime) }}</span>
            <span class="meta-item"><b>最后登录</b>{{ formatTime(user?.lastLoginTime) }}</span>
            <span class="meta-item"><b>最后活跃</b>{{ formatTime(user?.lastActiveTime) }}</span>
          </div>

          <div v-if="user?.openid" class="openid">OpenID {{ user.openid }}</div>
        </div>

        <div class="profile-actions">
          <el-button
            type="danger"
            plain
            v-hasPerm="'user:status'"
            :loading="loading.ban"
            @click="handleDelete"
          >删除用户</el-button>
        </div>
      </div>
    </el-card>

    <!-- 4 大核心指标：去掉彩色图标块，只留数字与标签，和 Dashboard 保持一致 -->
    <div class="stat-grid">
      <div v-for="c in coreStatCards" :key="c.key" class="stat-card">
        <div class="stat-value">{{ c.formatted }}</div>
        <div class="stat-label">{{ c.label }}</div>
      </div>
    </div>

    <!-- 2 张图 -->
    <div class="chart-grid">
      <el-card shadow="never" v-loading="loading.stats" class="chart-card">
        <template #header>
          <div class="card-title">
            近 30 天累计容量趋势（kg）
            <span class="card-sub">按备份内逐日训练量累加，起点为 30 天前的累计值</span>
          </div>
        </template>
        <div ref="lineRef" class="chart-box"></div>
      </el-card>
      <el-card shadow="never" v-loading="loading.stats" class="chart-card">
        <template #header>
          <div class="card-title">
            部位容量分布
            <span class="card-sub">最新备份解析，关键字匹配胸/背/腿/肩/臂/核心</span>
          </div>
        </template>
        <div ref="pieRef" class="chart-box"></div>
      </el-card>
    </div>

    <!-- 3 个分页列表：分段切换 + 两行式列表行 -->
    <el-card shadow="never" class="list-card">
      <div class="tabs-bar">
        <div class="seg">
          <button
            v-for="t in tabOptions"
            :key="t.name"
            type="button"
            class="seg-btn"
            :class="{ on: activeTab === t.name }"
            @click="switchTab(t.name)"
          >{{ t.label }}</button>
        </div>
      </div>

      <!-- 备份历史 -->
      <div v-if="activeTab === 'backup'" v-loading="loading.backup" class="list-body">
        <div v-if="!backupList.length && !loading.backup" class="empty">暂无备份记录</div>
        <div
          v-for="row in backupList"
          :key="row.id"
          class="row clickable"
          @click="openBackupPreview(row)"
        >
          <div class="who-text">
            <div class="t1">{{ row.fileName || '—' }}</div>
            <div class="t2">
              #{{ row.id }} · {{ row.totalDays ?? 0 }} 天 · {{ row.totalTemplates ?? 0 }} 模板 ·
              {{ row.totalActions ?? 0 }} 动作
            </div>
          </div>
          <div class="meta">{{ row.backupType === 1 ? '本地' : (row.backupType === 2 ? '云端' : '—') }}</div>
          <div class="right num meta">{{ Number(row.totalVolumeKg || 0).toLocaleString() }} kg</div>
          <div class="meta num">{{ formatTime(row.createTime) }}</div>
          <div class="right ops" @click.stop>
            <button class="link-btn" type="button" @click="openBackupPreview(row)">预览</button>
            <button class="link-btn" type="button" @click="handleDownloadBackup(row)">下载 JSON</button>
          </div>
        </div>
      </div>

      <!-- 分享模板 -->
      <div v-if="activeTab === 'share'" v-loading="loading.share" class="list-body">
        <div v-if="!shareList.length && !loading.share" class="empty">暂无分享模板</div>
        <div v-for="row in shareList" :key="row.id" class="row">
          <div class="who">
            <div class="cover" :style="{ background: row.coverColor || '#379bff' }"></div>
            <div class="who-text">
              <div class="t1">{{ row.name || '—' }}</div>
              <div class="t2">
                #{{ row.id }} · {{ row.actionCount ?? 0 }} 动作 · {{ row.totalSets ?? 0 }} 组 ·
                浏览 {{ row.viewCount ?? 0 }} · 收藏 {{ row.collectCount ?? 0 }} · 下载 {{ row.downloadCount ?? 0 }}
              </div>
            </div>
          </div>
          <div>
            <span class="dot" :class="shareStatusClass(row.status)">
              <i></i>{{ shareStatusText(row.status) }}
            </span>
          </div>
          <div class="meta num">{{ formatTime(row.createTime) }}</div>
          <div class="meta ellipsis">{{ row.rejectReason || '—' }}</div>
          <div></div>
        </div>
      </div>

      <!-- 反馈历史 -->
      <div v-if="activeTab === 'feedback'" v-loading="loading.feedback" class="list-body">
        <div v-if="!feedbackList.length && !loading.feedback" class="empty">暂无反馈记录</div>
        <div v-for="row in feedbackList" :key="row.id" class="row">
          <div class="who-text">
            <div class="t1">{{ row.title || '—' }}</div>
            <div class="t2">#{{ row.id }} · {{ fbCategoryText(row.category) }}</div>
          </div>
          <div>
            <span class="dot" :class="fbStatusClass(row.status)">
              <i></i>{{ fbStatusText(row.status) }}
            </span>
          </div>
          <div class="meta num">{{ formatTime(row.createTime) }}</div>
          <div></div>
          <div></div>
        </div>
      </div>

      <!-- 分页：三个列表共用一个分页器，按当前分段切换数据源 -->
      <div class="pager">
        <el-pagination
          v-if="activeTab === 'backup'"
          v-model:current-page="backupQuery.page"
          v-model:page-size="backupQuery.size"
          :total="backupTotal"
          :page-sizes="[5, 10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @size-change="fetchBackups"
          @current-change="fetchBackups"
        />
        <el-pagination
          v-else-if="activeTab === 'share'"
          v-model:current-page="shareQuery.page"
          v-model:page-size="shareQuery.size"
          :total="shareTotal"
          :page-sizes="[5, 10, 20]"
          layout="total, sizes, prev, pager, next"
          @size-change="fetchShare"
          @current-change="fetchShare"
        />
        <el-pagination
          v-else
          v-model:current-page="feedbackQuery.page"
          v-model:page-size="feedbackQuery.size"
          :total="feedbackTotal"
          :page-sizes="[5, 10, 20]"
          layout="total, sizes, prev, pager, next"
          @size-change="fetchFeedback"
          @current-change="fetchFeedback"
        />
      </div>
    </el-card>

    <!-- 备份详情预览弹窗（与「备份管理 → 备份列表」共用同一个组件） -->
    <BackupPreviewDialog
      v-model="previewVisible"
      :backup-id="previewBackupId"
      :file-name="previewFileName"
    />
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted, onUnmounted, nextTick, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as echarts from 'echarts/core'
import { LineChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
echarts.use([LineChart, PieChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer])
import {
  getUserDetail, getUserTrainingStats, getUserShareTemplates, deleteUser
} from '@/api/user'
import { getBackupList, downloadBackup } from '@/api/backup'
import { getFeedbackPage } from '@/api/feedback'
import { resolveAvatarUrl } from '@/utils/avatar'
import BackupPreviewDialog from '@/components/BackupPreviewDialog.vue'
// 接口汇总（api/user.js、api/backup.js、api/feedback.js 封装，baseURL 由 utils/request 拼接）：
//   GET  /admin/user/{id}                 用户基础资料
//   GET  /admin/user/{id}/training-stats  训练统计（30天容量趋势 dailyTrend + 部位分布 bodyPartDist + 4 项总量）
//   GET  /admin/user/{id}/share-templates 该用户分享的模板分页（含审核状态/拒绝原因）
//   PUT  /admin/user/{id}/ban  | /unban   封禁 / 解封用户（切换 status 0/1）
//   GET  /admin/backup/list?userId=xxx    该用户的备份分页
//   GET  /admin/backup/{id}/preview       备份详情预览（弹窗组件内调用）
//   GET  /admin/feedback/page?userId=xxx  该用户提交的反馈分页
//   GET  /admin/backup/{id}/download      下载备份原始 JSON（blob 流）

const route = useRoute()
const router = useRouter()
// 用户 id 来自路由 query（/user/detail?id=123），转数字避免 '001' 之类字符串干扰
const userId = computed(() => Number(route.query.id) || 0)

// =================== 基础资料 ===================
const user = ref(null)               // getUserDetail 返回的用户档案对象
// 各区块独立 loading，互不影响：基础资料 / 统计图 / 备份Tab / 分享Tab / 反馈Tab / 封禁按钮
const loading = reactive({
  profile: false,
  stats: false,
  backup: false,
  share: false,
  feedback: false,
  ban: false,
})

/** 拉取用户基础资料：GET /admin/user/{id} */
async function loadProfile() {
  if (!userId.value) return
  loading.profile = true
  try {
    user.value = await getUserDetail(userId.value)
  } finally {
    loading.profile = false
  }
}

/** 删除用户：DELETE /admin/user/{id}（后端逻辑删除）；成功后回到用户列表 */
async function handleDelete() {
  const name = user.value?.username || userId.value
  try {
    await ElMessageBox.confirm(
      `确定删除用户「${name}」吗？该账号将无法再登录，其备份与模板数据仍会保留在数据库中。`,
      '删除用户',
      { type: 'error', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    )
    loading.ban = true
    await deleteUser(userId.value)
    ElMessage.success('已删除')
    router.push('/user')
  } catch (e) {
    // 取消确认框则静默返回
    if (e === 'cancel' || e?.toString?.().includes('cancel')) return
  } finally {
    loading.ban = false
  }
}

// =================== 训练统计（4 大指标 + 折线 + 饼） ===================
// 来自 GET /admin/user/{id}/training-stats：
//   dailyTrend   近30天 [{date, volumeKg}] 累计容量趋势
//   bodyPartDist 最新备份解析出的各部位 [{name, valueKg}] 容量分布
//   其余为用户备份里汇总出的总量
const stats = ref({
  dailyTrend: [], bodyPartDist: [], backupCount: 0,
  totalTrainDays: 0, totalVolumeKg: 0, totalTemplates: 0, totalActions: 0,
})

/** 顶部 4 个指标卡的数据源：把 stats 数值格式化成展示文案（去掉彩色图标块，只留数字与标签） */
const coreStatCards = computed(() => [
  {
    key: 'days', label: '累计训练天数',
    formatted: (stats.value.totalTrainDays || 0).toLocaleString() + ' 天'
  },
  {
    key: 'vol', label: '总训练容量',
    formatted: Number(stats.value.totalVolumeKg || 0).toLocaleString() + ' kg'
  },
  {
    key: 'tpl', label: '模板总数',
    formatted: (stats.value.totalTemplates || 0).toLocaleString() + ' 个'
  },
  {
    key: 'act', label: '动作总数',
    formatted: (stats.value.totalActions || 0).toLocaleString() + ' 个'
  }
])

/** 登录方式文案：1 用户名密码 / 2 微信登录 */
function loginTypeText(t) {
  if (t === 1) return '用户名密码'
  if (t === 2) return '微信登录'
  return '-'
}

/** 分享模板审核状态圆点配色 */
function shareStatusClass(s) {
  if (s === 0) return 'busy'
  if (s === 1) return 'ok'
  if (s === 2) return 'no'
  return ''
}

/** 反馈处理状态圆点配色 */
function fbStatusClass(s) {
  if (s === 1) return 'busy'
  if (s === 2) return 'ok'
  if (s === 3) return 'no'
  return ''
}

/** 图表配色跟随深浅主题：读 html.dark 判断 */
function chartTheme() {
  const dark = document.documentElement.classList.contains('dark')
  return dark
    ? { axis: '#8A94A6', split: 'rgba(255,255,255,0.06)', text: '#C9D2E0', border: '#0E1420' }
    : { axis: '#8A94A6', split: 'rgba(16,24,40,0.06)', text: '#475467', border: '#FFFFFF' }
}

/** 拉取训练统计：GET /admin/user/{id}/training-stats；拉到后等 DOM 更新再渲染两张 ECharts */
async function loadStats() {
  if (!userId.value) return
  loading.stats = true
  try {
    const s = await getUserTrainingStats(userId.value) || {}
    // 数组字段做防御性归一，防止后端某字段缺失导致 .map 报错
    stats.value = {
      dailyTrend: Array.isArray(s.dailyTrend) ? s.dailyTrend : [],
      bodyPartDist: Array.isArray(s.bodyPartDist) ? s.bodyPartDist : [],
      backupCount: s.backupCount || 0,
      totalTrainDays: s.totalTrainDays || 0,
      totalVolumeKg: s.totalVolumeKg || 0,
      totalTemplates: s.totalTemplates || 0,
      totalActions: s.totalActions || 0,
    }
    await nextTick()
    renderLineChart()
    renderPieChart()
  } finally {
    loading.stats = false
  }
}

// ---- ECharts：折线图（严格遵守：最小字段集 + 稳定 formatter + 无空洞）----
const lineRef = ref(null)
let lineChart = null

/** 渲染"近30天累计容量趋势"折线图；数据不足30天时补零基线，保证 x 轴稳定 */
function renderLineChart() {
  if (!lineRef.value) return
  if (!lineChart) lineChart = echarts.init(lineRef.value)

  const dates = stats.value.dailyTrend.map(d => d.date)
  const vols = stats.value.dailyTrend.map(d => Number(d.volumeKg) || 0)

  // 兜底：无数据时给一个空状态基线，避免图空
  const xData = dates.length === 30 ? dates : Array.from({length: 30}, (_,i) => {
    const dt = new Date(); dt.setDate(dt.getDate() - (29-i))
    return dt.toISOString().slice(0,10)
  })
  const yData = vols.length === 30 ? vols : new Array(30).fill(0)

  const series = [{
    type: 'line',
    name: '累计容量kg',
    data: yData,
    smooth: true,
    symbol: 'circle',
    symbolSize: 5,
    lineStyle: { color: '#2F6BFF', width: 2 },
    itemStyle: { color: '#2F6BFF' },
    areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
      colorStops: [{ offset: 0, color: 'rgba(47,107,255,0.20)' }, { offset: 1, color: 'rgba(47,107,255,0.01)' }] } },
  }].filter(Boolean)

  const t = chartTheme()

  lineChart.setOption({
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'line' },
      // ★ 稳定字段 formatter：只用 axisValue / value，不取 marker 或 data 扩展字段
      formatter: params => {
        if (!params || !params.length) return ''
        const p = params[0]
        const date = (p && p.axisValue) ? String(p.axisValue) : ''
        const val = (p && p.value != null) ? Number(p.value).toLocaleString() : '0'
        return date + '<br/>累计容量：<b>' + val + '</b> kg'
      }
    },
    grid: { left: 60, right: 20, top: 24, bottom: 50 },
    xAxis: { type: 'category', boundaryGap: false, data: xData,
      axisLabel: { rotate: 40, fontSize: 11, color: t.axis },
      axisLine: { lineStyle: { color: t.split } } },
    yAxis: { type: 'value', name: 'kg', nameTextStyle: { color: t.axis, fontSize: 11 },
      axisLabel: { color: t.axis, formatter: v => Number(v).toLocaleString() },
      splitLine: { lineStyle: { color: t.split } } },
    series,
  })
}

// ---- ECharts：饼图（严格遵守：data 仅 name/value + 稳定 formatter）----
const pieRef = ref(null)
let pieChart = null

/** 渲染"部位容量分布"环形图：数据来自 bodyPartDist，空数据时占位"暂无数据" */
function renderPieChart() {
  if (!pieRef.value) return
  if (!pieChart) pieChart = echarts.init(pieRef.value)

  const data = stats.value.bodyPartDist.map(d => ({
    name: String(d.name || '其他'),
    value: Number(d.valueKg) || 0,
  })).filter(item => item.value >= 0)

  const t = chartTheme()

  const series = [{
    type: 'pie',
    radius: ['52%', '74%'],
    center: ['50%', '46%'],
    avoidLabelOverlap: true,
    itemStyle: { borderRadius: 6, borderColor: t.border, borderWidth: 2 },
    label: { show: true, formatter: '{b}\n{d}%', fontSize: 12, color: t.text },
    data: data.length ? data : [{ name: '暂无数据', value: 0 }],
  }].filter(Boolean)

  pieChart.setOption({
    color: ['#2F6BFF', '#12B76A', '#F79009', '#F04438', '#8A94A6', '#7A5AF8', '#0BA5EC'],
    tooltip: {
      trigger: 'item',
      // ★ 稳定字段：只取 name / value / percent
      formatter: params => {
        const n = (params && params.name) ? String(params.name) : ''
        const v = (params && params.value != null) ? Number(params.value).toLocaleString() : '0'
        const p = (params && params.percent != null) ? params.percent : 0
        return `<b>${n}</b><br/>容量：${v} kg<br/>占比：${p}%`
      }
    },
    legend: { bottom: 0, icon: 'circle', itemWidth: 10, textStyle: { fontSize: 12 } },
    series,
  })
}

/** 窗口尺寸变化时同步两张图表大小，包 try 防止实例未初始化时报错 */
function handleResize() {
  try { lineChart && lineChart.resize() } catch (_) {}
  try { pieChart && pieChart.resize() } catch (_) {}
}

// =================== 备份列表（"备份历史"Tab） ===================
const backupList = ref([])
const backupTotal = ref(0)
const backupQuery = reactive({ page: 1, size: 5, userId: 0 })

// 备份详情预览弹窗（与备份列表共用的组件）
const previewVisible = ref(false)
const previewBackupId = ref(null)
const previewFileName = ref('')

/** 拉取该用户的备份分页：GET /admin/backup/list?userId=当前用户 */
async function fetchBackups() {
  if (!userId.value) return
  loading.backup = true
  try {
    const res = await getBackupList({ ...backupQuery, userId: userId.value })
    backupList.value = res?.records || []
    backupTotal.value = res?.total || 0
  } finally {
    loading.backup = false
  }
}

/**
 * 下载备份：必须走 axios 携带 Authorization token。
 * 原来的 <a href> 直链不带 token，后端返回 401 UNAUTHORIZED，故改为 blob 下载。
 */
async function handleDownloadBackup(row) {
  if (!row?.id) return
  try {
    const blob = await downloadBackup(row.id)
    downloadBlob(blob, row.fileName || `backup_${row.id}.json`)
  } catch (e) {
    // 错误已在 request 拦截器中提示
  }
}

/**
 * 打开备份详情预览：复用「备份列表」的同一个弹窗组件，
 * 点行或点「预览」都走这里；弹窗自己按 id 拉取并重置内部状态。
 */
function openBackupPreview(row) {
  if (!row?.id) return
  previewBackupId.value = row.id
  previewFileName.value = row.fileName || ''
  previewVisible.value = true
}

/** 下载 blob 文件 */
function downloadBlob(blob, filename) {
  const url = window.URL.createObjectURL(new Blob([blob]))
  const link = document.createElement('a')
  link.href = url
  link.setAttribute('download', filename)
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.URL.revokeObjectURL(url)
}

// =================== 分享模板（"分享模板"Tab） ===================
const shareList = ref([])
const shareTotal = ref(0)
const shareQuery = reactive({ page: 1, size: 5 })

/** 拉取该用户分享到模板广场的模板分页：GET /admin/user/{id}/share-templates */
async function fetchShare() {
  if (!userId.value) return
  loading.share = true
  try {
    const res = await getUserShareTemplates(userId.value, { page: shareQuery.page, size: shareQuery.size })
    shareList.value = res?.records || []
    shareTotal.value = res?.total || 0
  } finally {
    loading.share = false
  }
}

/** 模板审核状态文案：0待审核 1已发布 2已拒绝 3已下架（与模板广场审核页口径一致） */
function shareStatusText(s) {
  if (s === 0) return '待审核'
  if (s === 1) return '已发布'
  if (s === 2) return '已拒绝'
  if (s === 3) return '已下架'
  return '未知'
}
/** 模板审核状态 -> el-tag 主题色 */
function shareStatusTag(s) {
  if (s === 0) return 'warning'
  if (s === 1) return 'success'
  if (s === 2) return 'danger'
  if (s === 3) return 'info'
  return 'info'
}

// =================== 反馈历史（"反馈历史"Tab） ===================
const feedbackList = ref([])
const feedbackTotal = ref(0)
const feedbackQuery = reactive({ page: 1, size: 5, userId: 0 })

/** 拉取该用户提交的反馈分页：GET /admin/feedback/page?userId=当前用户 */
async function fetchFeedback() {
  if (!userId.value) return
  loading.feedback = true
  try {
    const res = await getFeedbackPage({ ...feedbackQuery, userId: userId.value })
    feedbackList.value = res?.records || []
    feedbackTotal.value = res?.total || 0
  } finally {
    loading.feedback = false
  }
}

/** 反馈分类文案：1功能建议 2Bug反馈 3数据问题 4其他 */
function fbCategoryText(c) {
  if (c === 1) return '功能建议'
  if (c === 2) return 'Bug反馈'
  if (c === 3) return '数据问题'
  if (c === 4) return '其他'
  return '-'
}
/** 反馈处理状态文案：0待处理 1处理中 2已解决 3已拒绝 */
function fbStatusText(s) {
  if (s === 0) return '待处理'
  if (s === 1) return '处理中'
  if (s === 2) return '已解决'
  if (s === 3) return '已拒绝'
  return '-'
}
/** 反馈状态 -> el-tag 主题色 */
function fbStatusTag(s) {
  if (s === 0) return 'warning'
  if (s === 1) return 'primary'
  if (s === 2) return 'success'
  if (s === 3) return 'danger'
  return 'info'
}

// =================== 辅助 ===================
const activeTab = ref('backup')   // 默认落在"备份历史"分段

/** 三个分页列表的分段选项 */
const tabOptions = [
  { label: '备份历史', name: 'backup' },
  { label: '分享模板', name: 'share' },
  { label: '反馈历史', name: 'feedback' }
]

/** 点击分段切换：更新 activeTab 后复用原来的懒加载逻辑 */
function switchTab(name) {
  activeTab.value = name
  handleTabChange(name)
}
/** Tab 切换懒加载：切到某个 Tab 且该列表为空时才首次拉取，避免一进页面并发三个分页请求 */
function handleTabChange(name) {
  if (name === 'backup' && !backupList.value.length) fetchBackups()
  if (name === 'share' && !shareList.value.length) fetchShare()
  if (name === 'feedback' && !feedbackList.value.length) fetchFeedback()
  // Tab 切换后卡片宽度变化，图表需要 resize 一次
  nextTick(() => handleResize())
}

/** 时间字符串截取到分钟展示 */
function formatTime(t) {
  if (!t) return '-'
  const s = String(t).replace('T', ' ')
  if (s.length >= 16) return s.slice(0, 16)
  return s
}

// 内联渲染函数式小组件：把 el-pagination 包一层右对齐 div（三处 Tab 分页共用）
const PagerWrap = {
  name: 'PagerWrap',
  setup(_, { slots }) {
    return () => {
      const defaultSlot = slots.default ? slots.default() : []
      return h('div', { class: 'pager-right' }, defaultSlot)
    }
  }
}
import { h } from 'vue'

// =================== 生命周期 ===================
/** 页面挂载：所有首屏接口一次性并行拉取（原先是串行瀑布流，首屏耗时是各接口之和）；注册窗口 resize */
onMounted(async () => {
  if (!userId.value) {
    ElMessage.warning('缺少用户 id 参数')
    return
  }
  await Promise.all([
    loadProfile(),
    loadStats(),
    fetchBackups(),
    fetchShare(),
    fetchFeedback()
  ])
  window.addEventListener('resize', handleResize)
})

/** 页面卸载：移除 resize 监听并销毁 ECharts 实例，防内存泄漏 */
onUnmounted(() => {
  window.removeEventListener('resize', handleResize)
  try { lineChart && lineChart.dispose() } catch (_) {}
  try { pieChart && pieChart.dispose() } catch (_) {}
  lineChart = null
  pieChart = null
})

// 路由 query 变化时重载（理论上这个页面只有进入，不会在内部切 id，保险起见）
watch(() => route.query.id, async () => {
  if (!userId.value) return
  await Promise.all([loadProfile(), loadStats()])
  backupQuery.page = 1
  shareQuery.page = 1
  feedbackQuery.page = 1
  await Promise.all([fetchBackups(), fetchShare(), fetchFeedback()])
})
</script>

<style scoped>
/* ---------- 用户档案头 ---------- */
.profile-card :deep(.el-card__body) { padding: 20px 24px; }

.profile-header {
  display: flex;
  align-items: center;
  gap: 20px;
}

.avatar {
  width: 64px;
  height: 64px;
  flex: none;
  border-radius: 16px;
  background: var(--accent-soft);
  color: var(--accent);
  display: grid;
  place-items: center;
  font-size: 22px;
  font-weight: 650;
  overflow: hidden;
}

.avatar img { width: 100%; height: 100%; object-fit: cover; }

.profile-info { flex: 1; min-width: 0; }

.nickname-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.nickname {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--text);
}

.uid {
  font-size: 12px;
  color: var(--text-3);
  font-variant-numeric: tabular-nums;
}

.meta-line {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  font-size: 13px;
  color: var(--text-2);
}

.meta-item b {
  font-weight: 400;
  color: var(--text-3);
  margin-right: 6px;
}

.openid {
  margin-top: 8px;
  font-size: 12px;
  color: var(--text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.profile-actions { flex: none; }

.dot { display: inline-flex; align-items: center; gap: 7px; font-size: 13px; color: var(--text-2); }
.dot i { width: 6px; height: 6px; border-radius: 50%; background: var(--text-3); flex: none; }
.dot.ok i { background: var(--ok); }
.dot.no i { background: var(--danger); }
.dot.busy i { background: var(--accent); }

/* ---------- 指标卡：无图标，只留数字 ---------- */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}

.stat-card {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 16px 18px;
}

.stat-value {
  font-size: 24px;
  font-weight: 700;
  color: var(--text);
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}

.stat-label {
  font-size: 12.5px;
  color: var(--text-3);
  margin-top: 6px;
}

/* ---------- 图表 ---------- */
.chart-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}

.chart-card :deep(.el-card__header) { padding: 14px 18px; }
.chart-card :deep(.el-card__body) { padding: 8px 12px 12px; }

.card-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text);
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}

.card-sub { font-size: 12px; font-weight: 400; color: var(--text-3); }

.chart-box { height: 320px; width: 100%; }

/* ---------- 三个分页列表 ---------- */
.list-card { overflow: hidden; }
.list-card :deep(.el-card__body) { padding: 0; }

.tabs-bar { padding: 14px 18px 10px; }

.seg {
  display: inline-flex;
  padding: 2px;
  background: rgba(16, 24, 40, .05);
  border-radius: var(--radius-sm);
}

.seg-btn {
  height: 30px;
  padding: 0 14px;
  border: none;
  background: transparent;
  border-radius: 4px;
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
  transition: background .15s, color .15s;
}

.seg-btn:hover { color: var(--text); }

.seg-btn.on {
  background: var(--surface-solid);
  color: var(--text);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(16, 24, 40, .08);
}

.list-body { min-height: 120px; }

.row {
  display: grid;
  grid-template-columns: minmax(240px, 2.4fr) 120px 140px 170px 160px;
  align-items: center;
  gap: 16px;
  padding: 12px 18px;
  border-top: 1px solid rgba(16, 24, 40, .05);
}

.row:hover { background: var(--accent-soft); }
.row.clickable { cursor: pointer; }

/* 备份行右侧两个操作按钮：预览 + 下载 */
.ops {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

.who { display: flex; align-items: center; gap: 12px; min-width: 0; }

.cover { width: 34px; height: 34px; flex: none; border-radius: 8px; }

.who-text { min-width: 0; }
.t1, .t2 { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.t1 { font-weight: 600; color: var(--text); }
.t2 { font-size: 12.5px; color: var(--text-3); }

.meta {
  font-size: 13px;
  color: var(--text-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.num { font-variant-numeric: tabular-nums; }
.right { text-align: right; }

.link-btn {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 13px;
  cursor: pointer;
  padding: 0;
}

.link-btn:hover { text-decoration: underline; }

.empty {
  padding: 48px 0;
  text-align: center;
  color: var(--text-3);
  font-size: 13px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  padding: 12px 18px;
  border-top: 1px solid var(--line-solid);
}

@media (max-width: 1100px) {
  .stat-grid { grid-template-columns: repeat(2, 1fr); }
  .chart-grid { grid-template-columns: 1fr; }
  .row { grid-template-columns: minmax(200px, 2fr) 110px 150px 130px; }
  .row > :nth-child(2) { display: none; }
}
</style>
