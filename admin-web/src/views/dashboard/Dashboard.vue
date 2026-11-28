<!--
 * ============================================================
 * 页面：管理后台首页看板（Dashboard）
 * 路由：/dashboard（登录后的默认落地页，侧边栏"首页看板"）
 * 职责：聚合展示系统核心指标——总用户数、今日新增、今日活跃、
 *       累计训练容量(kg)；用 ECharts 渲染"新增/活跃用户趋势"
 *       折线图与"用户状态分布"环形图。
 * 数据流：GET /dashboard/stats、/dashboard/trend/new-users、
 *       /dashboard/trend/active-users 三个接口并行拉取（api/dashboard.js，
 *       实际 baseURL 由 utils/request 拦截器统一拼接）；
 *       任一接口失败时降级为仅渲染饼图，避免整页空白。
 * ============================================================
 -->
<template>
  <div class="dashboard-wrap">
    <!-- 顶部 4 个统计卡片 -->
    <div class="stat-grid">
      <el-card shadow="hover" class="stat-card glass-card">
        <div class="stat-inner">
          <el-icon class="stat-icon" color="#409EFF"><User /></el-icon>
          <div class="stat-text">
            <div class="stat-num">{{ stats.totalUsers ?? 0 }}</div>
            <div class="stat-title">总用户数</div>
          </div>
        </div>
      </el-card>
      <el-card shadow="hover" class="stat-card glass-card">
        <div class="stat-inner">
          <el-icon class="stat-icon" color="#67C23A"><UserFilled /></el-icon>
          <div class="stat-text">
            <div class="stat-num">{{ stats.todayNew ?? 0 }}</div>
            <div class="stat-title">今日新增</div>
          </div>
        </div>
      </el-card>
      <el-card shadow="hover" class="stat-card glass-card">
        <div class="stat-inner">
          <el-icon class="stat-icon" color="#E6A23C"><Aim /></el-icon>
          <div class="stat-text">
            <div class="stat-num">{{ stats.todayActive ?? 0 }}</div>
            <div class="stat-title">今日活跃</div>
          </div>
        </div>
      </el-card>
      <el-card shadow="hover" class="stat-card glass-card">
        <div class="stat-inner">
          <el-icon class="stat-icon" color="#F56C6C"><DataAnalysis /></el-icon>
          <div class="stat-text">
            <div class="stat-num">{{ formatVolume(stats.totalVolumeKg) }}</div>
            <div class="stat-title">累计训练容量(kg)</div>
          </div>
        </div>
      </el-card>
    </div>

    <!-- 折线图：新增用户 / 活跃用户趋势 -->
    <el-card shadow="never" class="chart-block glass-card">
      <template #header>
        <span class="chart-header-title">用户趋势（新增 / 活跃）</span>
      </template>
      <div ref="chartLineRef" class="chart-canvas"></div>
    </el-card>

    <!-- 饼图占位：用户状态分布 -->
    <el-card shadow="never" class="chart-block glass-card">
      <template #header>
        <span class="chart-header-title">用户状态分布</span>
      </template>
      <div ref="chartPieRef" class="chart-canvas"></div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onBeforeUnmount, nextTick } from 'vue'
import * as echarts from 'echarts'
// 看板接口：GET /dashboard/stats（统计指标）、/dashboard/trend/new-users（新增趋势）、/dashboard/trend/active-users（活跃趋势）
import { getStats, getNewUserTrend, getActiveUserTrend } from '@/api/dashboard'

// 统计指标：总用户数 / 今日新增 / 今日活跃 / 累计训练容量（来源 /dashboard/stats）
const stats = reactive({
  totalUsers: 0,
  todayNew: 0,
  todayActive: 0,
  totalVolumeKg: 0
})

// 图表容器 DOM 引用（模板 ref 绑定），ECharts 实例在其上初始化
const chartLineRef = ref(null)
const chartPieRef = ref(null)
let lineChart = null
let pieChart = null

/** 容量数字格式化：非法值返回 '0'，否则按千分位展示 */
function formatVolume(v) {
  if (v === null || v === undefined || isNaN(Number(v))) return '0'
  return Number(v).toLocaleString()
}

/** 渲染"新增/活跃用户趋势"折线图：x 轴为日期，新增/活跃双系列平滑曲线 */
function renderLineChart(newUsers, activeUsers) {
  if (!chartLineRef.value) return
  if (!lineChart) lineChart = echarts.init(chartLineRef.value)
  const dates = newUsers.map(i => i.date)
  lineChart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['新增用户', '活跃用户'], textStyle: { color: '#a8b5cc' } },
    grid: { left: 40, right: 20, top: 40, bottom: 30 },
    xAxis: { type: 'category', data: dates, boundaryGap: false,
      axisLabel: { color: '#6b7a94' }, axisLine: { lineStyle: { color: 'rgba(255,255,255,0.1)' } } },
    yAxis: { type: 'value', minInterval: 1,
      axisLabel: { color: '#6b7a94' }, splitLine: { lineStyle: { color: 'rgba(255,255,255,0.06)' } } },
    series: [
      { name: '新增用户', type: 'line', smooth: true, data: newUsers.map(i => i.count), itemStyle: { color: '#409EFF' } },
      { name: '活跃用户', type: 'line', smooth: true, data: activeUsers.map(i => i.count), itemStyle: { color: '#67C23A' } }
    ]
  })
}

/** 渲染"用户状态分布"环形图：总用户 / 今日新增 / 今日活跃 三段占比 */
function renderPieChart() {
  if (!chartPieRef.value) return
  if (!pieChart) pieChart = echarts.init(chartPieRef.value)
  pieChart.setOption({
    tooltip: { trigger: 'item' },
    legend: { bottom: 0, textStyle: { color: '#a8b5cc' } },
    series: [
      {
        name: '用户状态分布',
        type: 'pie',
        radius: ['40%', '70%'],
        center: ['50%', '45%'],
        data: [
          { name: '总用户数', value: stats.totalUsers || 0 },
          { name: '今日新增', value: stats.todayNew || 0 },
          { name: '今日活跃', value: stats.todayActive || 0 }
        ]
      }
    ]
  })
}

/** 窗口尺寸变化时自适应图表大小（防抖由浏览器 resize 频率控制，图表自带 resize 接口） */
function handleResize() {
  lineChart?.resize()
  pieChart?.resize()
}

/** 页面挂载：并行拉取三个统计接口，成功后渲染双图表；失败时降级只渲染饼图，并注册窗口 resize 监听 */
onMounted(async () => {
  try {
    // GET /dashboard/stats + /dashboard/trend/new-users + /dashboard/trend/active-users 并行请求
    const [s, n, a] = await Promise.all([getStats(), getNewUserTrend(), getActiveUserTrend()])
    Object.assign(stats, s || {})
    await nextTick()
    renderLineChart(n || [], a || [])
    renderPieChart()
  } catch (e) {
    // 单独尝试一次饼图渲染，避免 stats 接口失败时图表不显示
    await nextTick()
    renderPieChart()
    renderLineChart([], [])
  }
  window.addEventListener('resize', handleResize)
})

/** 页面卸载：移除 resize 监听并销毁 ECharts 实例，防止内存泄漏 */
onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  lineChart?.dispose()
  pieChart?.dispose()
  lineChart = null
  pieChart = null
})
</script>

<style scoped>
.dashboard-wrap { padding: 16px; }
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}
.stat-card { height: 100px; }
.stat-card :deep(.el-card__body) { height: 100%; padding: 16px; }
.stat-inner {
  display: flex;
  align-items: center;
  height: 100%;
  gap: 12px;
}
.stat-icon { font-size: 40px; }
.stat-text { flex: 1; }
.stat-num {
  font-size: 28px;
  font-weight: bold;
  color: var(--glass-text);
  line-height: 1.2;
}
.stat-title {
  font-size: 14px;
  color: var(--glass-text-muted);
  margin-top: 4px;
}
.chart-block { margin-bottom: 16px; }
.chart-header-title { font-weight: bold; color: var(--glass-text); }
.chart-canvas { width: 100%; height: 320px; }
</style>
