<!--
 * ============================================================
 * 页面：管理部位（部位顺序拖拽排序 / 显隐开关）
 * 路由：/subpkg-secondary/trainingStat/bodyPartManager
 *       入口：训练统计页部位网格的"管理"按钮 navigateTo 进入
 * 职责：长按进入拖拽模式上下排序（movable-area / movable-view），
 *       点 ✕ 隐藏部位、点"恢复"重新显示，"恢复默认"还原出厂顺序。
 * 数据流：纯本地 storage —— 进入时读 training_stat_bodypart_config，
 *       返回/退出时把最新顺序与显隐写回同一个键，由训练统计页 onShow 重新读取。
 * 为什么独立成页：movable-view 的坐标基准会被祖先的 backdrop-filter / transform
 *       破坏（弹窗遮罩带毛玻璃时会出现间距错乱、行被吞），独立页面链路干净，
 *       与 manageActions / templateDetail / LocalTemplates 三个拖拽页架构一致。
 * ============================================================
 -->
<template>
  <view class="container"
    :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }">
    <view class="manager-page">
      <!-- 顶部栏：返回 / 标题 / 恢复默认（自定义导航，顶部留出状态栏高度） -->
      <view class="manager-header" :style="{ paddingTop: statusBarHeight + 8 + 'px' }">
        <text class="back-btn" @click="handleBack">‹ 返回</text>
        <text class="manager-title">管理部位</text>
        <text class="reset-btn" @click="handleReset">恢复默认</text>
      </view>

      <!-- 排序列表：拖拽模式下禁用滚动，避免 movable-view 与滚动冲突 -->
      <scroll-view class="manager-body" :scroll-y="!isDragMode" :scroll-with-animation="false">
        <!-- movable-area 高度按条目数动态撑开（rpx），y 坐标用 px -->
        <movable-area class="sort-movable-area" :style="{ height: localOrder.length * ROW_RPX + 'rpx' }">
          <!-- 静态占位槽：固定每个槽位，拖拽交换时只有 movable-view 在动 -->
          <view v-for="(item, index) in localOrder" :key="'slot' + item.id" class="sort-item-slot"
            :style="{ top: index * ROW_RPX + 'rpx' }"></view>
          <!-- 可拖拽卡片：posY 按部位 id 索引；拖动项的 y 拖拽期间不回写，交给原生跟随 -->
          <movable-view v-for="item in localOrder" :key="item.id" direction="vertical" class="sort-movable-item"
            :y="posY[item.id] || 0" :disabled="!isDragMode" :class="{ 'is-dragging': dragKey === item.id }"
            @touchstart="onSortTouchStart($event, item.id)" @touchmove="onSortTouchMove($event, item.id)"
            @touchend="onSortTouchEnd" @change="onSortDragMove($event, item.id)">
            <view class="sort-card" :class="{ 'is-hidden': localVisibility[item.id] === false }">
              <view class="drag-handle">☰</view>
              <text class="sort-card-name">{{ item.name }}</text>
              <view class="card-actions">
                <text v-if="localVisibility[item.id] === false" class="restore-btn"
                  @click.stop="toggleVisibility(item.id)">恢复</text>
                <text v-else class="delete-btn" @click.stop="toggleVisibility(item.id)">✕</text>
              </view>
            </view>
          </movable-view>
        </movable-area>
      </scroll-view>
    </view>
  </view>
</template>

<script setup>
  import {
    ref
  } from 'vue'
  import {
    onLoad,
    onUnload
  } from '@dcloudio/uni-app'
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js'

  const CONFIG_KEY = 'training_stat_bodypart_config'

  // 单行高度（rpx）：movable-area / 占位槽用 rpx，movable-view 的 y 用换算后的 px
  const ROW_RPX = 100
  // 长按判定：手指位移超过该值才算"在滑动"，微抖不取消长按（否则长按几乎触发不了）
  const PRESS_MOVE_TOLERANCE = 8
  // 同一对卡片 220ms 内不重复交换，避免手指停在边界时来回抖动
  const SWAP_GUARD_MS = 220
  // 震动节流
  const VIBRATE_GUARD_MS = 150
  // 长按触发阈值（100ms 即进拖拽，手感跟手）
  const LONG_PRESS_MS = 100

  const DEFAULT_ORDER = [
    'chest',
    'upper_traps', 'erector_spinae', 'back',
    'front_delt', 'side_delt', 'rear_delt',
    'biceps', 'triceps',
    'legs', 'calves', 'glutes',
    'abs',
  ]

  const BODY_PARTS_MAP = {
    chest: '胸部',
    upper_traps: '上斜方',
    erector_spinae: '竖脊肌',
    back: '背部',
    front_delt: '前束',
    side_delt: '中束',
    rear_delt: '后束',
    biceps: '二头',
    triceps: '三头',
    legs: '腿部',
    calves: '小腿',
    glutes: '臀部',
    abs: '腹部',
  }

  const OLD_TO_NEW_MAP = {
    upper_chest: 'chest',
    mid_lower_chest: 'chest',
    teres_major: 'back',
    mid_lower_traps: 'back',
    lats: 'back',
    quads: 'legs',
    hamstrings: 'legs',
  }

  const daySettingsStore = useDaySettingsStore()

  const localOrder = ref([])
  const localVisibility = ref({})
  const statusBarHeight = ref(20)

  // ===== 排序状态 =====
  const posY = ref({}) // 每个 movable-view 的 y（px），按部位 id 索引，避免下标错位
  const rowHeight = ref(50) // 单行高度（px，按屏宽换算）
  const isDragMode = ref(false)
  const dragKey = ref('') // 正在拖拽的部位 id
  const isDragTriggered = ref(false)
  const pressKey = ref('') // 当前按下但尚未触发拖拽的卡片
  const pressStartX = ref(0)
  const pressStartY = ref(0)
  const lastSwapKey = ref('') // 上一次交换的对象（防边界抖动）
  const lastSwapTime = ref(0)
  const lastVibrateTime = ref(0)
  let longPressTimer = null

  function migrateBodyPartId(id) {
    return OLD_TO_NEW_MAP[id] || id
  }

  function loadConfig() {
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
          for (const id of DEFAULT_ORDER) {
            if (!seen.has(id)) {
              seen.add(id)
              migratedOrder.push(id)
            }
          }
          localOrder.value = migratedOrder.map(id => ({
            id,
            name: BODY_PARTS_MAP[id] || id,
          }))
          const oldVisibility = config.visibility || {}
          const migratedVisibility = {}
          for (const [id, visible] of Object.entries(oldVisibility)) {
            migratedVisibility[migrateBodyPartId(id)] = visible
          }
          localVisibility.value = migratedVisibility
          return
        }
        localOrder.value = (config.order || [...DEFAULT_ORDER]).map(id => ({
          id,
          name: BODY_PARTS_MAP[id] || id,
        }))
        localVisibility.value = config.visibility || {}
        return
      }
    } catch (e) {}
    localOrder.value = DEFAULT_ORDER.map(id => ({
      id,
      name: BODY_PARTS_MAP[id] || id,
    }))
    localVisibility.value = {}
  }

  function getDefaultOrder() {
    return DEFAULT_ORDER.map(id => ({
      id,
      name: BODY_PARTS_MAP[id] || id,
    }))
  }

  /**
   * 初始化每行 y：按屏幕宽度把 100rpx 换算成 px，第 i 行 y = i * rowHeight。
   * 坐标按部位 id 索引（而非下标），交换数组顺序时不会让别的卡片跟着错位。
   * 同步计算、不查 DOM，避免首帧卡片全部叠在 y=0。
   */
  function initPositions() {
    let windowWidth = 375
    try {
      if (typeof wx !== 'undefined' && wx.getWindowInfo) {
        const info = wx.getWindowInfo()
        windowWidth = info.windowWidth || 375
      } else {
        windowWidth = uni.getSystemInfoSync().windowWidth || 375
      }
    } catch (e) {
      windowWidth = 375
    }
    const rh = (windowWidth / 750) * ROW_RPX
    rowHeight.value = rh
    const pos = {}
    localOrder.value.forEach((item, i) => {
      pos[item.id] = Math.round(i * rh)
    })
    posY.value = pos
  }

  function toggleVisibility(id) {
    const current = localVisibility.value[id]
    localVisibility.value = {
      ...localVisibility.value,
      [id]: current === false ? true : false
    }
  }

  /** 把当前顺序与显隐写回本地配置（返回 / 页面卸载时调用） */
  function persist() {
    try {
      uni.setStorageSync(CONFIG_KEY, {
        order: localOrder.value.map(item => item.id),
        visibility: {
          ...localVisibility.value
        },
      })
    } catch (e) {}
  }

  function clearLongPress() {
    if (longPressTimer) {
      clearTimeout(longPressTimer)
      longPressTimer = null
    }
  }

  function handleBack() {
    cleanup()
    persist()
    uni.navigateBack()
  }

  function handleReset() {
    cleanup()
    localOrder.value = getDefaultOrder()
    localVisibility.value = {}
    initPositions()
  }

  // ===== 长按触发拖拽排序 =====
  /** 触摸开始：起一个长按定时器，按住不动即进入拖拽模式 */
  function onSortTouchStart(e, key) {
    if (isDragMode.value) return
    const t = e.touches[0]
    pressKey.value = key
    pressStartX.value = t.pageX
    pressStartY.value = t.pageY
    clearLongPress()
    longPressTimer = setTimeout(() => {
      onSortDragTrigger(key)
    }, LONG_PRESS_MS)
  }

  /** 手指位移超过容差才说明用户在滑动（非长按），取消长按；手指微抖不取消 */
  function onSortTouchMove(e, key) {
    if (isDragMode.value || key !== pressKey.value) return
    const t = e.touches[0]
    if (Math.abs(t.pageX - pressStartX.value) > PRESS_MOVE_TOLERANCE ||
      Math.abs(t.pageY - pressStartY.value) > PRESS_MOVE_TOLERANCE) {
      clearLongPress()
    }
  }

  function onSortTouchEnd() {
    clearLongPress()
    pressKey.value = ''
    if (isDragMode.value) onSortDragEnd()
  }

  /** 长按命中：进入拖拽模式，震动反馈 */
  function onSortDragTrigger(key) {
    if (isDragMode.value) return
    isDragTriggered.value = true
    dragKey.value = key
    isDragMode.value = true
    lastSwapKey.value = ''
    lastSwapTime.value = 0
    lastVibrateTime.value = Date.now()
    uni.vibrateShort()
  }

  /**
   * 拖拽中 movable-view 的 change 回调（每帧都会触发）：
   * 位移超过半行高才与上/下一行交换；没超过就直接 return ——
   * 拖动项的 y 交给 movable-view 原生跟随手指，逻辑线程不回写、不 setData，所以跟手。
   * 交换时只改"被挤走那一行"的 y，其余行靠 CSS transition 归位。
   */
  function onSortDragMove(e, key) {
    if (!isDragMode.value || dragKey.value !== key) return
    const idx = localOrder.value.findIndex(item => item.id === key)
    if (idx === -1) return
    const offsetY = e.detail.y - idx * rowHeight.value
    const shouldSwapDown = offsetY > rowHeight.value * 0.5 && idx < localOrder.value.length - 1
    const shouldSwapUp = offsetY < -rowHeight.value * 0.5 && idx > 0
    if (!shouldSwapDown && !shouldSwapUp) return

    const targetIdx = shouldSwapDown ? idx + 1 : idx - 1
    const other = localOrder.value[targetIdx]
    const now = Date.now()
    // 同一对卡片短时间内不反复交换，避免手指停在边界时来回抖动
    if (other.id === lastSwapKey.value && now - lastSwapTime.value < SWAP_GUARD_MS) return
    lastSwapKey.value = other.id
    lastSwapTime.value = now

    const list = [...localOrder.value]
    list[idx] = other
    list[targetIdx] = localOrder.value[idx]
    localOrder.value = list
    // 只把被挤走的那一行移到空出来的槽位；拖动项的 posY 不动，继续跟手
    posY.value[other.id] = Math.round(idx * rowHeight.value)

    if (now - lastVibrateTime.value > VIBRATE_GUARD_MS) {
      uni.vibrateShort()
      lastVibrateTime.value = now
    }
  }

  /** 拖拽结束：退出拖拽模式，按最终顺序统一对齐一次位置 */
  function onSortDragEnd() {
    if (!isDragTriggered.value) return
    isDragMode.value = false
    dragKey.value = ''
    lastSwapKey.value = ''
    isDragTriggered.value = false
    initPositions()
  }

  function cleanup() {
    clearLongPress()
    pressKey.value = ''
    isDragMode.value = false
    isDragTriggered.value = false
    dragKey.value = ''
    lastSwapKey.value = ''
  }

  onLoad(() => {
    try {
      statusBarHeight.value = uni.getSystemInfoSync().statusBarHeight || 20
    } catch (e) {
      statusBarHeight.value = 20
    }
    loadConfig()
    initPositions()
  })

  onUnload(() => {
    cleanup()
    persist()
  })
</script>

<style scoped>
  /* 页面根节点：只用纯色背景，绝不能加 backdrop-filter / transform / filter ——
     这些属性会给后代创建新的包含块，导致 movable-view 坐标基准错乱。 */
  .container {
    height: 100vh;
    overflow: hidden;
    display: flex;
    flex-direction: column;
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .manager-page {
    display: flex;
    flex-direction: column;
    height: 100vh;
    overflow: hidden;
  }

  .manager-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 16px;
    flex-shrink: 0;
  }

  .manager-title {
    font-size: 17px;
    font-weight: 600;
    color: var(--text-primary);
  }

  .back-btn {
    font-size: 16px;
    color: #379bff;
    padding: 4px 0;
  }

  .reset-btn {
    font-size: 14px;
    color: #ff6b6b;
    padding: 4px 0;
  }

  .manager-body {
    flex: 1;
    height: 0;
  }

  .sort-movable-area {
    width: 100%;
    position: relative;
  }

  .sort-item-slot {
    position: absolute;
    left: 0;
    right: 0;
    height: 100rpx;
    pointer-events: none;
  }

  .sort-movable-item {
    width: 100%;
    height: 100rpx;
    display: flex;
    align-items: center;
    box-sizing: border-box;
  }

  /* 非拖拽行靠 transition 平滑归位；拖拽行必须关掉过渡，否则会跟手抢位置 */
  .sort-movable-item:not(.is-dragging) {
    transition: transform 0.2s cubic-bezier(0.25, 1, 0.5, 1) !important;
  }

  .sort-movable-item.is-dragging {
    transition: none !important;
    z-index: 999 !important;
  }

  .sort-movable-item.is-dragging .sort-card {
    transform: scale(1.05);
    box-shadow: 0 10px 30px rgba(0, 0, 0, 0.5);
  }

  .sort-card {
    margin: 0 16px;
    width: calc(100% - 32px);
    display: flex;
    align-items: center;
    background-color: var(--card-bg);
    border-radius: 10px;
    padding: 8px 14px;
    position: relative;
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
  }

  .container.dark .sort-card {
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
  }

  .sort-card.is-hidden {
    opacity: 0.5;
  }

  .drag-handle {
    font-size: 16px;
    color: var(--text-secondary);
    padding-right: 8px;
    flex-shrink: 0;
  }

  .card-actions {
    flex-shrink: 0;
    margin-left: auto;
  }

  .sort-card-name {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 16px;
    color: var(--text-primary);
  }

  .delete-btn {
    font-size: 16px;
    color: #ff6b6b;
    padding: 4px 8px;
  }

  .restore-btn {
    font-size: 13px;
    color: #379bff;
    padding: 4px 8px;
  }
</style>
