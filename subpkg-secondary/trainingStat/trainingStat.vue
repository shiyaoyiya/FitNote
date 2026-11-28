<!--
 * ============================================================
 * 页面：训练统计（训练概览 + 部位分布 + 部位对比）
 * 路由：/subpkg-secondary/trainingStat/trainingStat
 *       入口：首页"训练统计"卡片 navigateTo 进入
 * 职责：按月/年两个维度聚合本地训练数据，展示总天数/总组数/总容量；
 *       并按 13 个身体部位统计近 7/14/30 天训练量，支持趋势图、
 *       基线徽章、自适应区间与部位显隐管理。
 * 数据流：全部数据来自本地 storage —— dayDataCacheStore 维护
 *        fitness_daydata_* 键的训练日索引，statUtil.js 的纯函数
 *        负责聚合与基线计算；部位顺序/显隐/基线配置存本地键
 *        training_stat_bodypart_config。全程不依赖后端接口。
 * ============================================================
 -->
<template>
  <scroll-view class="container"
    :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }"
    scroll-y @touchstart="onPageTouchStart" @touchmove="onPageTouchMove" @touchend="onPageTouchEnd">
    <view class="content-area">
      <!-- 顶部筛选栏：月/年切换 + 日期选择器，变更后触发 refreshStats 重算 -->
      <view class="filter-header-row">
        <view class="period-toggle">
          <view class="toggle-btn" :class="{ active: currentPeriod === 'month' }" @click="currentPeriod = 'month'">月
          </view>
          <view class="toggle-btn" :class="{ active: currentPeriod === 'year' }" @click="currentPeriod = 'year'">年
          </view>
        </view>
        <DatePicker :year="currentYear" :month="currentMonth" :period="currentPeriod" :minYear="minYear"
          :minMonth="minMonth" :maxYear="maxYear" :maxMonth="maxMonth" @update:year="onYearChange"
          @update:month="onMonthChange" />
      </view>

      <!-- 训练概览：总天数/总组数/总容量卡片，支持左右横滑切换统计维度（天数/组数/容量） -->
      <TrainingOverview v-show="dataReady" :stats="overviewStats" :period="currentPeriod" :dimension="currentDimension"
        :swipeDeltaX="swipeDeltaX" :swipeViewWidth="swipeViewWidth" :noTransition="swipeNoTransition" :ready="dataReady"
        @update:dimension="onDimensionChange" />

      <!-- 部位趋势折线图：当前选中部位在所选年月内的训练量变化 -->
      <BodyPartTrend v-show="dataReady" :trendData="trendData" :selectedBodyPart="selectedBodyPart" :period="currentPeriod"
        :dimension="currentDimension" @select:bodyPart="onBodyPartSelect" />

      <!-- 部位分布网格：13 个部位卡片按时间窗统计，含徽章、基线弹窗与部位显隐 -->
      <BodyPartGrid v-show="dataReady" :bodyPartData="bodyPartGridData" :dimension="currentDimension" :bodyPartOrder="bodyPartOrder"
        :bodyPartVisibility="bodyPartVisibility" :badgeStatus="badgeStatus" :window="compareWindow"
        :baselineConfig="baselineConfig" :adaptiveRanges="adaptiveRanges"
        @manage="showBodyPartManager = true" @update:window="onCompareWindowChange"
        @update:baselineConfig="onBaselineConfigChange"
        @select:bodyPart="onBodyPartSelect" />


      <!-- 部位管理弹窗：调整部位顺序与显隐，保存到本地配置 -->
      <BodyPartManager v-show="showBodyPartManager" @close="onBodyPartManagerClose" @save="onBodyPartManagerSave" />
    </view>
  </scroll-view>
</template>

<script setup>
  // Vue3 组合式 API 基础模块
  import {
    ref,
    computed,
    watch,
    onMounted,
    nextTick
  } from 'vue'
  import {
    onShow
  } from '@dcloudio/uni-app'
  // 页面子组件：日期选择 / 训练概览 / 部位趋势 / 部位网格 / 部位管理
  import DatePicker from './components/DatePicker.vue'
  import TrainingOverview from './components/TrainingOverview.vue'
  import BodyPartTrend from './components/BodyPartTrend.vue'
  import BodyPartGrid from './components/BodyPartGrid.vue'
  import BodyPartManager from './components/BodyPartManager.vue'
  // Pinia stores：动作库、训练日数据缓存（本地索引）、主题/毛玻璃设置
  import {
    useActionStore
  } from '@/stores/action.js'
  import {
    useDayDataCacheStore
  } from '@/stores/dayDataCache.js'
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js'
  // 本地统计纯函数（statUtil.js）：月/年聚合、部位汇总、自适应基线——只读数据、无副作用、跨设备可复现
  import {
    computeStats,
    isCategoryId,
    CATEGORY_NAMES,
    MERGED_CATEGORIES,
    computeBodyPartTotalsByDays,
    computeWindowTotalsByBodyPart,
    computeAdaptiveBaselineByBodyPart
  } from './statUtil.js'
  // 基线配置持久化与自适应区间计算（volumeHistory.js，存本地 storage）
  import {
    loadConfig,
    saveConfig,
    getStatusFromConfig,
    computeAdaptiveRange,
    DEFAULT_CONFIG
  } from './volumeHistory.js'

  // 部位配置（顺序/显隐/基线）本地存储键
  const CONFIG_KEY = 'training_stat_bodypart_config'

  // 默认部位顺序：13 个身体部位（与 statUtil.js 的 CATEGORY_NAMES / 子部位定义对应）
  const DEFAULT_BODY_PARTS = [
    'chest',
    'upper_traps', 'erector_spinae', 'back',
    'front_delt', 'side_delt', 'rear_delt',
    'biceps', 'triceps',
    'legs', 'calves', 'glutes',
    'abs',
  ]

  const actionStore = useActionStore()
  const dayDataCacheStore = useDayDataCacheStore()
  const daySettingsStore = useDaySettingsStore()

  // 当前统计视图状态：目标年月、月/年切换、统计维度（天数/组数/容量）
  const now = new Date()
  const currentYear = ref(now.getFullYear())
  const currentMonth = ref(now.getMonth() + 1)
  const currentPeriod = ref('month')
  const DIM_TABS = ['days', 'sets', 'volume']
  const currentDimension = ref('days')

  // ============ 部位对比时间窗（近7天 / 两周 / 一个月） ============
  const COMPARE_WINDOWS = { '7d': 7, '14d': 14, '30d': 30 }
  const compareWindow = ref('14d')

  // ============ 侧滑手势 ============
  const swipeStartX = ref(0)
  const swipeStartY = ref(0)
  const swipeStartTime = ref(0)
  const swipeDeltaX = ref(0)
  const swipeViewWidth = ref(0)
  const swipeNoTransition = ref(false)
  const swipeIsTracking = ref(false)

  // 页面数据状态：当前选中部位、月/年聚合结果、首屏就绪标记、部位管理弹窗开关
  const selectedBodyPart = ref('chest')
  const allStats = ref(null)
  const dataReady = ref(false)
  const showBodyPartManager = ref(false)

  // 训练基线配置（自适应开关 + 自定义区间），用户显式设置，随备份导出导入
  const baselineConfig = ref(DEFAULT_CONFIG)

  // 自适应基线现算区间（供基线弹窗实时显示，仅自适应开启且有数据时非空）
  const adaptiveRanges = ref({})

  // 部位网格配置：展示顺序、显隐开关、徽章状态（由 refreshStats 计算）
  const bodyPartOrder = ref([])
  const bodyPartVisibility = ref({})
  const badgeStatus = ref({})

  // 日期选择器可选范围：最早训练日期（由训练数据索引算出）~ 当前月
  const minYear = ref(now.getFullYear())
  const minMonth = ref(1)
  const maxYear = now.getFullYear()
  const maxMonth = now.getMonth() + 1

  /** 概览卡片数据：从 allStats 聚合结果中提取总天数/总组数/总容量 */
  const overviewStats = computed(() => {
    if (!allStats.value) return {
      totalDays: 0,
      totalSets: 0,
      totalVolume: 0
    }
    return {
      totalDays: allStats.value.totalDays,
      totalSets: allStats.value.totalSets,
      totalVolume: allStats.value.totalVolume
    }
  })

  /** 部位趋势数据：按选中部位取趋势序列（部位分组或子部位分组） */
  const trendData = computed(() => {
    if (!allStats.value) return []
    if (isCategoryId(selectedBodyPart.value)) {
      return allStats.value.categoryTrends[selectedBodyPart.value] || []
    }
    return allStats.value.subcategoryTrends[selectedBodyPart.value] || []
  })

  /**
   * 部位网格数据：按时间窗（7/14/30 天）统计各部位组数/容量并折算为
   * "平均每周"口径；将归类部位合并到父部位（如胸大肌上/中/下 → chest）
   */
  const bodyPartGridData = computed(() => {
    if (!allStats.value) return []
    // 卡片 sets 显示统一折算为"平均每周"口径（与周基线同口径对照）
    const windowDays = COMPARE_WINDOWS[compareWindow.value]
    const totals = computeBodyPartTotalsByDays({
      days: windowDays,
      refDate: getLatestDate(),
      actionStore,
      dayDataCacheStore,
    })
    const subTotals = totals.subcategoryTotals
    const categoryTotals = totals.categoryTotals
    const mergedMap = {}

    for (const [catId, mergeInfo] of Object.entries(MERGED_CATEGORIES)) {
      const children = mergeInfo.children
      let totalSets = 0
      let totalVolume = 0

      for (const item of subTotals) {
        if (children.includes(item.id)) {
          totalSets += item.sets
          totalVolume += item.volume
        }
      }

      const catItem = categoryTotals.find(c => c.id === catId)

      mergedMap[catId] = {
        id: catId,
        name: MERGED_CATEGORIES[catId].name,
        days: catItem ? catItem.days : 0,
        sets: Math.round(totalSets * 7 / windowDays),
        volume: totalVolume,
      }
    }

    const mergedIds = new Set(Object.keys(MERGED_CATEGORIES))
    const childrenIds = new Set()
    for (const info of Object.values(MERGED_CATEGORIES)) {
      for (const childId of info.children) {
        childrenIds.add(childId)
      }
    }

    const result = []
    for (const item of subTotals) {
      if (!childrenIds.has(item.id)) {
        result.push({
          ...item,
          sets: Math.round(item.sets * 7 / windowDays),
        })
      }
    }

    for (const mergedId of mergedIds) {
      const existingIndex = result.findIndex(item => item.id === mergedId)
      if (existingIndex >= 0) {
        result[existingIndex] = {
          ...mergedMap[mergedId]
        }
      } else {
        result.push({
          ...mergedMap[mergedId]
        })
      }
    }

    return result
  })

  // 旧版部位 ID → 新版 ID 迁移映射（兼容历史配置/数据，如 upper_chest 合并进 chest）
  const OLD_TO_NEW_MAP = {
    upper_chest: 'chest',
    mid_lower_chest: 'chest',
    teres_major: 'back',
    mid_lower_traps: 'back',
    lats: 'back',
    quads: 'legs',
    hamstrings: 'legs',
  }

  /** 部位 ID 迁移：命中旧 ID 映射表则返回新 ID，否则原样返回 */
  function migrateBodyPartId(id) {
    return OLD_TO_NEW_MAP[id] || id
  }

  /** 读取本地部位配置（顺序/显隐）；若配置含旧版部位 ID 则自动迁移并回写新配置 */
  function loadBodyPartConfig() {
    try {
      const raw = uni.getStorageSync(CONFIG_KEY)
      if (raw) {
        const config = typeof raw === 'string' ? JSON.parse(raw) : raw
        const oldOrder = config.order || []
        const hasOldIds = oldOrder.some(id => OLD_TO_NEW_MAP[id])
        if (hasOldIds) {
          const migratedOrder = []
          const seen = new Set()
          for (const id of oldOrder) {
            const newId = migrateBodyPartId(id)
            if (!seen.has(newId)) {
              seen.add(newId)
              migratedOrder.push(newId)
            }
          }
          for (const id of DEFAULT_BODY_PARTS) {
            if (!seen.has(id)) {
              seen.add(id)
              migratedOrder.push(id)
            }
          }
          bodyPartOrder.value = migratedOrder
          const oldVisibility = config.visibility || {}
          const migratedVisibility = {}
          for (const [id, visible] of Object.entries(oldVisibility)) {
            migratedVisibility[migrateBodyPartId(id)] = visible
          }
          bodyPartVisibility.value = migratedVisibility
          saveBodyPartConfig()
        } else {
          bodyPartOrder.value = oldOrder.length > 0 ? oldOrder : [...DEFAULT_BODY_PARTS]
          bodyPartVisibility.value = config.visibility || {}
        }
      } else {
        bodyPartOrder.value = [...DEFAULT_BODY_PARTS]
        bodyPartVisibility.value = {}
      }
    } catch (e) {
      bodyPartOrder.value = [...DEFAULT_BODY_PARTS]
      bodyPartVisibility.value = {}
    }
  }

  /** 保存部位配置（顺序/显隐）到本地 storage */
  function saveBodyPartConfig() {
    uni.setStorageSync(CONFIG_KEY, {
      order: bodyPartOrder.value,
      visibility: bodyPartVisibility.value,
    })
  }

  function onBodyPartManagerClose() {
    showBodyPartManager.value = false
  }

  function onBodyPartManagerSave({
    order,
    visibility
  }) {
    bodyPartOrder.value = order
    bodyPartVisibility.value = visibility
    saveBodyPartConfig()
    showBodyPartManager.value = false
  }

  /** 计算日期选择器最小可选范围：以训练数据索引中最早日期的年/月为下限（无数据则当前月） */
  function computeMinDateRange() {
    dayDataCacheStore.loadIndex()
    const earliestYear = dayDataCacheStore.getEarliestYear()
    const allDates = dayDataCacheStore.indexedDates
    if (allDates.length > 0) {
      allDates.sort()
      const earliest = allDates[0]
      const parts = earliest.split('-')
      minYear.value = parseInt(parts[0])
      minMonth.value = parseInt(parts[1])
    } else {
      minYear.value = now.getFullYear()
      minMonth.value = now.getMonth() + 1
    }
  }

  /** 筛选回调：切换年份 → 重算统计 */
  function onYearChange(y) {
    currentYear.value = y
    refreshStats()
  }

  /** 筛选回调：切换月份 → 重算统计 */
  function onMonthChange(m) {
    currentMonth.value = m
    refreshStats()
  }

  /** 筛选回调：切换统计维度（天数/组数/容量）→ 重算统计 */
  function onDimensionChange(dimension) {
    currentDimension.value = dimension
    refreshStats()
  }

  /** 筛选回调：切换部位对比时间窗（仅影响网格统计口径，不重算聚合） */
  function onCompareWindowChange(window) {
    compareWindow.value = window
  }

  // ============ 侧滑手势 ============
  /** 记录滑动起点与内容区宽度（供后续横滑阈值判定） */
  function onPageTouchStart(e) {
    if (e.touches.length !== 1) return
    swipeStartX.value = e.touches[0].pageX
    swipeStartY.value = e.touches[0].pageY
    swipeStartTime.value = Date.now()
    swipeDeltaX.value = 0
    swipeNoTransition.value = true
    swipeIsTracking.value = true
    uni.createSelectorQuery().select('.content-area').boundingClientRect(rect => {
      if (rect) swipeViewWidth.value = rect.width
    }).exec()
  }

  function onPageTouchMove(e) {
    if (!swipeIsTracking.value || e.touches.length !== 1) return
    const dx = e.touches[0].pageX - swipeStartX.value
    const dy = e.touches[0].pageY - swipeStartY.value
    const absDx = Math.abs(dx)
    const absDy = Math.abs(dy)
    // 方向锁：横向必须明显大于纵向
    if (absDx <= absDy * 1.9) return
    swipeDeltaX.value = dx
    if (e.cancelable) e.preventDefault()
  }

  function onPageTouchEnd() {
    if (!swipeIsTracking.value) return
    swipeIsTracking.value = false
    swipeNoTransition.value = false
    const dx = swipeDeltaX.value
    const absDx = Math.abs(dx)
    const dt = Date.now() - swipeStartTime.value
    const distThreshold = swipeViewWidth.value * 0.15
    const speedThreshold = 0.3
    // 阈值判断：距离 > 视图宽度 15% 或 速度 > 0.3px/ms
    if (absDx < distThreshold && dt > 0 && absDx / dt < speedThreshold) {
      swipeDeltaX.value = 0
      return
    }
    // 方向：右滑 → 上一个(i-1)；左滑 → 下一个(i+1)
    const dir = dx > 0 ? -1 : 1
    const curIdx = DIM_TABS.indexOf(currentDimension.value)
    const nextIdx = curIdx + dir
    if (nextIdx < 0 || nextIdx >= DIM_TABS.length) {
      swipeDeltaX.value = 0
      return
    }
    swipeDeltaX.value = 0
    uni.vibrateShort()
    currentDimension.value = DIM_TABS[nextIdx]
    refreshStats()
  }

  /** 选中部位变更（趋势图与网格联动） */
  function onBodyPartSelect(bodyPartId) {
    selectedBodyPart.value = bodyPartId
  }

  /**
   * 全局数据最新日期（'YYYY-MM-DD'）：所有部位统一的参考日期。
   * 徽章与时间窗窗口均锚定于此，同一份数据 + 相同 refDate 结果可复现（跨设备一致）。
   */
  function getLatestDate() {
    const dates = dayDataCacheStore.indexedDates
    if (!dates || dates.length === 0) return null
    let max = dates[0]
    for (const d of dates) {
      if (d > max) max = d
    }
    return max
  }

  /**
   * 统计重算核心入口：
   * 1) 按月/年调用 computeStats 聚合得到 allStats；
   * 2) 以"全局最新训练日期 + 固定 14 天窗口"为锚，计算各部位徽章状态；
   *    自适应开启时额外现算 56 天历史基线（零持久化），并得出 ±30% 区间
   */
  function refreshStats() {
    allStats.value = computeStats({
      year: currentYear.value,
      month: currentMonth.value - 1,
      periodType: currentPeriod.value,
      actionStore,
      dayDataCacheStore,
    })

    // 徽章：固定 14 天滑动窗口，锚定全局数据最新日期（不随时间窗/月年切换）
    // 判定 = 纯函数（数据 + 显式配置），不读写任何派生状态 → 跨设备可复现
    const refDate = getLatestDate()
    const statusMap = {}
    if (allStats.value && refDate) {
      const windowTotals = computeWindowTotalsByBodyPart({
        refDate,
        days: 14,
        actionStore,
        dayDataCacheStore,
      })
      const cfg = baselineConfig.value || DEFAULT_CONFIG
      let baselineTotals = null
      if (cfg.adaptive) {
        // 自适应基线：当前窗口之前的 8 周（56 天），现算、零持久化
        baselineTotals = computeAdaptiveBaselineByBodyPart({
          refDate,
          windowDays: 14,
          historyDays: 56,
          actionStore,
          dayDataCacheStore,
        })
      }
      // 自适应区间（组/训练日 ±30%），供基线弹窗实时显示；数据不足部位为 null
      const nextAdaptiveRanges = {}
      if (cfg.adaptive && baselineTotals) {
        for (const id of Object.keys(baselineTotals)) {
          nextAdaptiveRanges[id] = computeAdaptiveRange(id, baselineTotals[id])
        }
      }
      adaptiveRanges.value = nextAdaptiveRanges
      for (const item of bodyPartGridData.value) {
        const info = windowTotals[item.id]
        if (!info) continue
        const status = getStatusFromConfig(
          item.id,
          info,
          cfg,
          baselineTotals ? baselineTotals[item.id] : null,
        )
        if (status) {
          statusMap[item.id] = status
        }
      }
    }
    badgeStatus.value = statusMap
  }

  /** 基线配置变更：保存到本地并重算徽章 */
  function onBaselineConfigChange(cfg) {
    baselineConfig.value = cfg
    saveConfig(cfg)
    refreshStats()
  }

  /** 预加载当年其余月份的训练日索引，加快月份切换响应 */
  function preloadRemainingMonths() {
    const year = currentYear.value
    const loadedMonth = currentMonth.value
    for (let m = 1; m <= 12; m++) {
      if (m === loadedMonth) continue
      dayDataCacheStore.preloadMonthsAsync(year, m - 1)
    }
  }

  /** 页面每次显示：强制刷新训练数据索引并重算统计（跨页返回时数据保持最新） */
  onShow(() => {
    dayDataCacheStore.loadIndex(true)
    computeMinDateRange()
    refreshStats()
  })

  /** 页面首次挂载：加载动作库、部位/基线配置并重算；nextTick 后置 dataReady，
   *  规避 v-show 组件动态插入节点导致的 WebView GPU 合成丢层问题 */
  onMounted(() => {
    actionStore.load()
    computeMinDateRange()
    loadBodyPartConfig()
    baselineConfig.value = loadConfig()
    refreshStats()

    nextTick(() => {
      preloadRemainingMonths()
      // v-show 组件已在 DOM 中（display:none），数据就绪后直接显示即可，
      // 不再触发动态插入节点导致的 WebView GPU 合成丢层问题。
      dataReady.value = true
    })
  })

  /** 月/年切换时重算统计 */
  watch(() => currentPeriod.value, () => {
    refreshStats()
  })

  /** 年月变化时预加载对应月份的训练数据索引 */
  watch([currentYear, currentMonth], ([newYear, newMonth], [oldYear, oldMonth]) => {
    if (newYear !== oldYear || newMonth !== oldMonth) {
      dayDataCacheStore.preloadMonthsAsync(newYear, newMonth - 1)
    }
  })
</script>

<style scoped>
  .container {
    height: 100vh;
    overflow-y: auto;
  }

  .content-area {
    padding: 16px;
    padding-bottom: 60px;
  }

  .filter-header-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 8px;
  }

  .period-toggle {
    display: flex;
    gap: 4px;
  }

  .period-toggle .toggle-btn {
    padding: 6px 14px;
    font-size: 14px;
    border-radius: 8px;
    background: transparent;
    color: var(--text-muted);
    transition: all 0.3s ease;
  }

  .period-toggle .toggle-btn.active {
    background: #379bff;
    color: #ffffff;
  }

  .calories-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 12px;
  }

  .calories-title {
    font-size: 16px;
    font-weight: bold;
    color: var(--section-title, #1a1a1a);
  }

  .calories-total {
    font-size: 15px;
    font-weight: 600;
    color: #f59e0b;
  }

  .calories-empty {
    display: flex;
    align-items: center;
    justify-content: center;
    height: 48px;
    color: var(--empty-text, #999999);
    font-size: 14px;
  }

  .calories-bars {
    width: 100%;
    overflow-x: auto;
    display: flex;
    flex-direction: row;
    align-items: flex-end;
    gap: 12px;
    padding-top: 4px;
  }

  .calories-bar-wrapper {
    display: flex;
    flex-direction: column;
    align-items: center;
    flex-shrink: 0;
    min-height: 2px;
  }

  .calories-bar-value {
    font-size: 11px;
    color: var(--chart-text, #666666);
    margin-bottom: 4px;
  }

  .calories-bar {
    width: 28px;
    min-height: 2px;
    border-radius: 4px 4px 0 0;
    background-color: #f59e0b;
    transition: height 0.3s ease;
  }

  .calories-bar-label {
    font-size: 11px;
    color: var(--chart-label, #999999);
    margin-top: 6px;
    text-align: center;
  }
</style>