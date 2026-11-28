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
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <!-- 顶部返回栏：标题带用户昵称，右侧为账号状态标签 + 封禁/解封操作按钮 -->
    <el-page-header @back="$router.push('/user')" :content="'用户画像详情 · ' + (user?.nickname || user?.username || '#' + userId)" class="glass-page-header">
      <template #extra>
        <el-tag v-if="user?.status === 1" type="success" class="glass-tag">状态：正常</el-tag>
        <el-tag v-else type="danger" class="glass-tag">状态：封禁</el-tag>
        <el-button
          v-if="user?.status === 1"
          type="danger" size="small" style="margin-left:12px"
          v-hasPerm="'user:status'"
          :loading="loading.ban"
          class="glass-btn-danger"
          @click="handleBan"
        >封禁用户</el-button>
        <el-button
          v-else
          type="success" size="small" style="margin-left:12px"
          v-hasPerm="'user:status'"
          :loading="loading.ban"
          class="glass-btn-success"
          @click="handleUnban"
        >解封用户</el-button>
      </template>
    </el-page-header>
    <el-divider class="glass-divider" />

    <!-- 基础资料 -->
    <el-card shadow="never" v-loading="loading.profile" class="mb-16 glass-card glass-loading">
      <div class="profile-header">
        <el-avatar :size="76" :src="resolveAvatar(user?.avatarUrl)">{{ (user?.nickname || user?.username || '?').slice(0,1) }}</el-avatar>
        <div class="profile-info">
          <h2 class="nickname-row">
            {{ user?.nickname || user?.username || '用户 #' + userId }}
            <el-tag v-if="user?.id" type="info" style="margin-left:10px" class="glass-tag">ID {{user.id}}</el-tag>
          </h2>
          <div class="meta-row">
            <span class="meta-label">用户名</span>
            <span>{{user?.username || '-'}}</span>
          </div>
          <div class="meta-row">
            <span class="meta-label">登录方式</span>
            <el-tag v-if="user?.loginType === 1" type="primary" size="small" class="glass-tag">账号密码</el-tag>
            <el-tag v-else-if="user?.loginType === 2" type="success" size="small" class="glass-tag">微信登录</el-tag>
            <span v-else>-</span>
          </div>
          <div v-if="user?.openid" class="meta-row">
            <span class="meta-label">OpenID</span>
            <span style="font-family: monospace; font-size: 12px;">{{user.openid}}</span>
          </div>
          <div class="meta-row">
            <span class="meta-label">注册</span>
            <span>{{formatTime(user?.registerTime)}}</span>
            <span class="meta-divider">·</span>
            <span class="meta-label">最后登录</span>
            <span>{{formatTime(user?.lastLoginTime)}}</span>
            <span class="meta-divider">·</span>
            <span class="meta-label">最后活跃</span>
            <span>{{formatTime(user?.lastActiveTime)}}</span>
          </div>
        </div>
      </div>
    </el-card>

    <!-- 4 大核心指标 + 备份徽章 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :span="6" v-for="c in coreStatCards" :key="c.key">
        <el-card shadow="hover" class="stat-card-wrap glass-card">
          <div class="stat-card">
            <div class="stat-icon" :style="{ background: c.bg }">{{ c.icon }}</div>
            <div class="stat-main">
              <div class="stat-value">{{ c.formatted }}</div>
              <div class="stat-label">{{ c.label }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 2 张图 -->
    <el-row :gutter="16">
      <el-col :span="12">
        <el-card shadow="never" v-loading="loading.stats" class="glass-card glass-loading">
          <template #header>
            <div class="card-title">📈 近 30 天累计容量趋势（kg）
              <el-tag size="small" effect="plain" style="margin-left:8px" class="glass-tag">快照：用户上传备份当日累计值</el-tag>
            </div>
          </template>
          <div ref="lineRef" class="chart-box"></div>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="never" v-loading="loading.stats" class="glass-card glass-loading">
          <template #header>
            <div class="card-title">🥧 部位容量分布（最新备份解析）
              <el-tag size="small" effect="plain" style="margin-left:8px" class="glass-tag">关键字匹配：胸/背/腿/肩/臂/核心</el-tag>
            </div>
          </template>
          <div ref="pieRef" class="chart-box"></div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 3 Tab 分页列表 -->
    <el-card shadow="never" style="margin-top:16px" class="glass-card">
      <el-tabs v-model="activeTab" type="card" @tab-change="handleTabChange" class="glass-tabs">
        <!-- 备份历史 -->
        <el-tab-pane label="备份历史" name="backup">
          <el-table :data="backupList" v-loading="loading.backup" border stripe class="glass-table" scrollbar-always-on>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="fileName" label="文件名" min-width="220" show-overflow-tooltip />
            <el-table-column label="备份时间" width="160">
              <template #default="{row}">{{ formatTime(row.createTime) }}</template>
            </el-table-column>
            <el-table-column prop="totalDays" label="天数" width="80" align="right" />
            <el-table-column label="容量(kg)" width="120" align="right">
              <template #default="{row}">{{ Number(row.totalVolumeKg || 0).toLocaleString() }}</template>
            </el-table-column>
            <el-table-column prop="totalTemplates" label="模板" width="80" align="right" />
            <el-table-column prop="totalActions" label="动作" width="80" align="right" />
            <el-table-column label="类型" width="80">
              <template #default="{row}">{{ row.backupType === 1 ? '本地' : (row.backupType === 2 ? '云端' : '-') }}</template>
            </el-table-column>
            <el-table-column label="操作" width="110" fixed="right" align="center">
              <template #default="{row}">
                <el-button type="primary" size="small" link @click="handleDownloadBackup(row)">下载 JSON</el-button>
              </template>
            </el-table-column>
          </el-table>
          <PagerWrap>
            <el-pagination
              v-model:current-page="backupQuery.page"
              v-model:page-size="backupQuery.size"
              :total="backupTotal"
              :page-sizes="[5, 10, 20, 50]"
              layout="total, sizes, prev, pager, next"
              background
              class="glass-pagination"
              @size-change="fetchBackups"
              @current-change="fetchBackups"
            />
          </PagerWrap>
        </el-tab-pane>

        <!-- 分享模板 -->
        <el-tab-pane label="分享模板" name="share">
          <el-table :data="shareList" v-loading="loading.share" border stripe class="glass-table" scrollbar-always-on>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column label="封面" width="80" align="center">
              <template #default="{row}">
                <div class="tpl-cover-mini" :style="{ background: row.coverColor || '#379bff' }">📋</div>
              </template>
            </el-table-column>
            <el-table-column prop="name" label="模板名" min-width="200" show-overflow-tooltip />
            <el-table-column label="状态" width="90" align="center">
              <template #default="{row}"><el-tag size="small" :type="shareStatusTag(row.status)" class="glass-tag">{{shareStatusText(row.status)}}</el-tag></template>
            </el-table-column>
            <el-table-column prop="actionCount" label="动作" width="70" align="right" />
            <el-table-column prop="totalSets" label="组数" width="70" align="right" />
            <el-table-column prop="viewCount" label="浏览" width="70" align="right" />
            <el-table-column prop="collectCount" label="收藏" width="70" align="right" />
            <el-table-column prop="downloadCount" label="下载" width="70" align="right" />
            <el-table-column label="创建时间" width="160">
              <template #default="{row}">{{ formatTime(row.createTime) }}</template>
            </el-table-column>
            <el-table-column prop="rejectReason" label="拒绝原因" min-width="180" show-overflow-tooltip />
          </el-table>
          <PagerWrap>
            <el-pagination
              v-model:current-page="shareQuery.page"
              v-model:page-size="shareQuery.size"
              :total="shareTotal"
              :page-sizes="[5, 10, 20]"
              layout="total, sizes, prev, pager, next"
              background
              class="glass-pagination"
              @size-change="fetchShare"
              @current-change="fetchShare"
            />
          </PagerWrap>
        </el-tab-pane>

        <!-- 反馈历史 -->
        <el-tab-pane label="反馈历史" name="feedback">
          <el-table :data="feedbackList" v-loading="loading.feedback" border stripe class="glass-table" scrollbar-always-on>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
            <el-table-column label="分类" width="90" align="center">
              <template #default="{row}">{{ fbCategoryText(row.category) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90" align="center">
              <template #default="{row}"><el-tag size="small" :type="fbStatusTag(row.status)" class="glass-tag">{{ fbStatusText(row.status) }}</el-tag></template>
            </el-table-column>
            <el-table-column label="提交时间" width="160">
              <template #default="{row}">{{ formatTime(row.createTime) }}</template>
            </el-table-column>
          </el-table>
          <PagerWrap>
            <el-pagination
              v-model:current-page="feedbackQuery.page"
              v-model:page-size="feedbackQuery.size"
              :total="feedbackTotal"
              :page-sizes="[5, 10, 20]"
              layout="total, sizes, prev, pager, next"
              background
              class="glass-pagination"
              @size-change="fetchFeedback"
              @current-change="fetchFeedback"
            />
          </PagerWrap>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted, onUnmounted, nextTick, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import {
  getUserDetail, getUserTrainingStats, getUserShareTemplates, banUser, unbanUser
} from '@/api/user'
import { getBackupList, downloadBackup } from '@/api/backup'
import { getFeedbackPage } from '@/api/feedback'
// 接口汇总（api/user.js、api/backup.js、api/feedback.js 封装，baseURL 由 utils/request 拼接）：
//   GET  /admin/user/{id}                 用户基础资料
//   GET  /admin/user/{id}/training-stats  训练统计（30天容量趋势 dailyTrend + 部位分布 bodyPartDist + 4 项总量）
//   GET  /admin/user/{id}/share-templates 该用户分享的模板分页（含审核状态/拒绝原因）
//   PUT  /admin/user/{id}/ban  | /unban   封禁 / 解封用户（切换 status 0/1）
//   GET  /admin/backup/list?userId=xxx    该用户的备份分页
//   GET  /admin/feedback/page?userId=xxx  该用户提交的反馈分页
//   GET  /admin/backup/{id}/download      下载备份原始 JSON（blob 流）

const route = useRoute()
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

/** 头像地址兜底拼接：外链/base64/静态资源直接用；/avatars 与 /api 同源时去掉 base 里的 /api 段再拼 */
function resolveAvatar(url) {
  if (!url) return ''
  // 完整外链 / 协议相对 / base64 直接使用
  if (/^(https?:)?\/\//.test(url) || url.startsWith('data:')) return url
  // 前端静态资源直接使用
  if (url.startsWith('@/static') || url.startsWith('/static')) return url
  const base = import.meta.env.VITE_API_BASE || '/api'
  // /avatars 走后端静态映射：与 /api 同源时直接用相对路径（dev 由 vite 代理），
  // 若 VITE_API_BASE 配了完整后端地址，则从其中取出源拼接
  if (url.startsWith('/avatars')) {
    if (/^https?:\/\//.test(base)) {
      return base.replace(/\/+$/, '').replace(/\/api\/?$/, '') + url
    }
    return url
  }
  if (url.startsWith('/')) return base + url
  return base + '/' + url
}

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

/** 封禁用户：PUT /admin/user/{id}/ban；成功后本地把 status 改为 0（封禁），避免再请求一次列表 */
async function handleBan() {
  try {
    await ElMessageBox.confirm(`确定封禁用户「${user.value?.nickname || user.value?.username || userId.value}」吗？`, '提示', { type: 'warning' })
    loading.ban = true
    await banUser(userId.value)
    ElMessage.success('已封禁')
    user.value.status = 0
  } catch (e) {
    // 取消确认框则静默返回
    if (e === 'cancel' || e?.toString?.().includes('cancel')) return
  } finally {
    loading.ban = false
  }
}

/** 解封用户：PUT /admin/user/{id}/unban；成功后本地把 status 改为 1（正常） */
async function handleUnban() {
  try {
    await ElMessageBox.confirm(`确定解封用户「${user.value?.nickname || user.value?.username || userId.value}」吗？`, '提示', { type: 'warning' })
    loading.ban = true
    await unbanUser(userId.value)
    ElMessage.success('已解封')
    user.value.status = 1
  } catch (e) {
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

/** 顶部 4 个指标卡的数据源：把 stats 数值格式化成展示文案 + 配图标/渐变色 */
const coreStatCards = computed(() => [
  {
    key: 'days', label: '累计训练天数',
    formatted: (stats.value.totalTrainDays || 0).toLocaleString() + ' 天',
    icon: '🏋️', bg: 'linear-gradient(135deg,#379bff,#2d82d6)',
  },
  {
    key: 'vol', label: '总训练容量',
    formatted: Number(stats.value.totalVolumeKg || 0).toLocaleString() + ' kg',
    icon: '⚖️', bg: 'linear-gradient(135deg,#67c23a,#529b2e)',
  },
  {
    key: 'tpl', label: '模板总数',
    formatted: (stats.value.totalTemplates || 0).toLocaleString() + ' 个',
    icon: '📋', bg: 'linear-gradient(135deg,#e6a23c,#c08827)',
  },
  {
    key: 'act', label: '动作总数',
    formatted: (stats.value.totalActions || 0).toLocaleString() + ' 个' + (stats.value.backupCount ? ` · ${stats.value.backupCount}份备份` : ''),
    icon: '🎯', bg: 'linear-gradient(135deg,#a076ff,#7d54e6)',
  },
])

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
    lineStyle: { color: '#379bff', width: 2 },
    itemStyle: { color: '#379bff' },
    areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
      colorStops: [{ offset: 0, color: 'rgba(55,155,255,0.25)' }, { offset: 1, color: 'rgba(55,155,255,0.02)' }] } },
  }].filter(Boolean)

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
      axisLabel: { rotate: 40, fontSize: 11, color: '#6b7a94' },
      axisLine: { lineStyle: { color: 'rgba(255,255,255,0.1)' } } },
    yAxis: { type: 'value', name: 'kg', nameTextStyle: { color: '#6b7a94', fontSize: 11 },
      axisLabel: { color: '#6b7a94', formatter: v => Number(v).toLocaleString() },
      splitLine: { lineStyle: { color: 'rgba(255,255,255,0.06)' } } },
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

  const series = [{
    type: 'pie',
    radius: ['40%', '68%'],
    center: ['50%', '46%'],
    avoidLabelOverlap: true,
    itemStyle: { borderRadius: 6, borderColor: 'rgba(20,28,48,0.8)', borderWidth: 2 },
    label: { show: true, formatter: '{b}\n{d}%', fontSize: 12, color: '#a8b5cc' },
    data: data.length ? data : [{ name: '暂无数据', value: 0 }],
  }].filter(Boolean)

  pieChart.setOption({
    color: ['#379bff','#67c23a','#e6a23c','#f56c6c','#909399','#a076ff','#13c2c2'],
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
const activeTab = ref('backup')   // 默认落在"备份历史"Tab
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
/** 页面挂载：校验 id 后并行拉基础资料 + 训练统计，再拉备份Tab；注册窗口 resize */
onMounted(async () => {
  if (!userId.value) {
    ElMessage.warning('缺少用户 id 参数')
    return
  }
  await Promise.all([loadProfile(), loadStats()])
  await fetchBackups()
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
.page-wrap { padding: 16px; }
.mb-16 { margin-bottom: 16px; }
.card-title { font-size: 15px; font-weight: 600; color: var(--glass-text); }

.profile-header { display: flex; gap: 24px; align-items: flex-start; padding: 8px; }
.profile-info { flex: 1; min-width: 0; }
.nickname-row {
  font-size: 22px; font-weight: 700; color: var(--glass-text);
  margin: 0 0 12px 0; display: flex; align-items: center;
}
.meta-row { color: var(--glass-text-secondary); margin: 6px 0; font-size: 14px; }
.meta-label { color: var(--glass-text-muted); margin-right: 6px; }
.meta-divider { margin: 0 10px; color: var(--glass-border-light); }

/* 核心指标卡 */
.stat-row { margin: 16px 0; }
.stat-card-wrap { }
.stat-card {
  display: flex; gap: 14px; align-items: center;
  padding: 6px 4px;
}
.stat-icon {
  width: 52px; height: 52px; border-radius: 14px;
  color: #fff; font-size: 22px;
  display: flex; align-items: center; justify-content: center;
  flex-shrink: 0;
  box-shadow: 0 4px 12px rgba(0,0,0,0.2);
}
.stat-main { flex: 1; min-width: 0; }
.stat-value { font-size: 24px; font-weight: 700; color: var(--glass-text); line-height: 1.2; }
.stat-label { font-size: 12px; color: var(--glass-text-muted); margin-top: 4px; }

.chart-box { height: 360px; width: 100%; }

.pager-right {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}

.tpl-cover-mini {
  width: 40px; height: 40px; border-radius: 8px;
  display: inline-flex; align-items: center; justify-content: center;
  color: #fff; font-size: 18px;
}
</style>
