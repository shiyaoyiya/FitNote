<!--
 * ============================================================
 * 页面：动作历史（单个动作的历次训练记录 + 重量趋势图）
 * 路由：/subpkg-secondary/actionHistory/actionHistory
 *       入口：动作库 / 训练日页点击某个动作名 navigateTo 进入，
 *       URL 参数 options.action 为动作名（encodeURIComponent 编码）
 * 职责：展示某动作每次训练的逐组重量/次数、当日总容量、与上一次的增减；
 *       顶部固定重量趋势折线图；支持长按多选并复制历史到剪贴板、
 *       顶部直接重命名动作名（同步到全局动作库）。
 * 数据流：纯本地，不依赖后端 —— 扫描本地 storage 中全部
 *        fitness_daydata_YYYY-MM-DD 键，取出该动作名下的 entries 聚合；
 *        改名走 pinia actionStore.renameAction（同步改写所有训练日数据里的动作名）。
 * ============================================================
 -->
<template>
  <view class="container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode }">
    <!-- 顶部改名输入框：失焦时触发 onNameBlur，调用 actionStore 全局改名 -->
    <view class="header-fixed">
      <span class="text">重命名：</span>
      <input v-model="actionName" @blur="onNameBlur(actionName)" class="action-name-input" />
    </view>
    <!-- 进步折线图（固定在顶部，不随列表滚动）；数据扫描完再挂载，避免首帧就创建 canvas -->
    <ProgressChart v-if="chartReady" :data="chartData" :title="actionName + ' 重量趋势'" canvas-id="actionProgressCanvas"
      :is-light-mode="!daySettingsStore.isDarkMode" @range-change="onChartRangeChange" />
    <!-- 底部操作栏（选择模式时显示） -->
    <view v-if="isSelectMode" class="action-bar">
      <view class="action-bar-left">
        <view class="select-all-btn" @tap="toggleSelectAll">
          <text>{{ isAllSelected ? '取消全选' : '全选' }}</text>
        </view>
        <text class="selected-count">已选 {{ selectedIndices.size }} 项</text>
      </view>
      <view class="action-bar-right">
        <view class="export-btn" @tap="exportSelected">
          <text>复制</text>
        </view>
        <view class="cancel-btn" @tap="cancelSelect">
          <text>取消</text>
        </view>
      </view>
    </view>
    <scroll-view class="history-list" scroll-y @scrolltolower="loadMore" :lower-threshold="100">
      <view v-for="(item, idx) in historyItems" :key="idx" class="history-row"
        :class="{ 'selected': selectedIndices.has(idx) }" @touchstart="onRowTouchStart($event, idx)"
        @touchmove="onRowTouchMove" @touchend="onRowTouchEnd" @tap="onRowTap(idx)">
        <!-- 复选框（选择模式时显示） -->
        <view v-if="isSelectMode" class="checkbox-wrapper">
          <view class="checkbox" :class="{ 'checked': selectedIndices.has(idx) }">
            <text v-if="selectedIndices.has(idx)" class="checkmark">✓</text>
          </view>
        </view>
        <!-- 左侧：上面是 entriesText，下面是 "总重(±增减)" -->
        <view class="left-block">
          <!-- 明细列表：展示每组重量 -->
          <view v-if="actionEntries[idx]?.length > 0" class="action-entries">
            <view v-for="(entry, eidx) in actionEntries[idx].filter(e => !e.isPlaceholder)" :key="eidx"
              class="entry-row">
              <text class="entry-index">第{{ eidx + 1 }}组：</text>
               <text class="entry-text">{{ getHistoryEntryText(entry) }}</text>
            </view>
          </view>
          <!-- 第二行：总重/总次数 + （增减） -->
          <text v-if="!isBodyweightAction" class="total-diff-text">
             {{ getTotalDisplayText(item, actionEntries[idx]) }}
            <text v-if="allHist[idx + 1]"
              :class="item.diffValue > 0 ? 'diff-positive' : (item.diffValue < 0 ? 'diff-negative' : 'diff-neutral')">
              {{ getDiffText(item, actionEntries[idx]) }}
            </text>
          </text>
        </view>
        <!-- 右侧显示格式化日期 YYYY/MM/DD -->
        <view class="right-block">
          <text class="date-text">{{ item.displayDate }}</text>
        </view>
      </view>
      <!-- 如果没有记录，显示"暂无历史"（扫描中先显示加载态，避免误报"暂无"） -->
      <view v-if="isScanning && historyItems.length === 0" class="no-data">
        <text>加载中...</text>
      </view>
      <view v-else-if="historyItems.length === 0" class="no-data">
        <text>暂无该动作历史记录</text>
      </view>
      <!-- 加载更多提示 -->
      <view v-if="historyItems.length < allHist.length" class="load-more">
        <text class="load-more-text">{{ loadingMore ? '加载中...' : '上滑加载更多' }}</text>
      </view>
      <!-- 没有更多数据提示 -->
      <view v-if="historyItems.length > 0 && historyItems.length === allHist.length" class="no-more">
        <text class="no-more-text">没有更多记录了</text>
      </view>
    </scroll-view>
  </view>
</template>

<script>
  import {
    useDayDataStore
  } from '../stores/dayData.js'
  import {
    useActionStore
  } from '@/stores/action.js'
  import {
    useDayDataCacheStore
  } from '@/stores/dayDataCache.js'
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js'
  import ProgressChart from '@/components/ProgressChart.vue'
  import {
    afterFirstPaint,
    runChunked
  } from '@/utils/pageLoad.js'
  import {
    getDayDataDates
  } from '@/utils/dayKeys.js'
  import {
    normalizeEntry,
    getEntryDisplayText
  } from '@/utils/dayHelper.js'
  export default {
    components: {
      ProgressChart
    },
    data() {
      return {
        daySettingsStore: useDaySettingsStore(), // 主题 store（深色/浅色模式）
        // 动作名：当前显示名 / 进入页时的原始名（用于判断是否真的改了名）
        actionName: '',
        originalName: '',
        // 分页列表：historyItems（展示用）/ actionEntries（每组明细）是 allHist/allEnts 的前 displayCount 条切片
        historyItems: [],
        actionEntries: [],
        allHist: [],   // 全部历史（日期降序）：{ displayDate, totalToday, diffValue }
        allEnts: [],   // 全部历史对应的逐组原始 entries
        allRecs: [],   // 全部历史的原始记录（含 dateStr/totalToday/details），供图表计算
        displayCount: 10, // 分页：每次加载 10 条
        loadingMore: false,
        isScanning: true, // 首帧后分片扫描 storage 中（扫描期间不显示"暂无历史"）
        DAYDATA_PREFIX: 'fitness_daydata_', // 本地训练日数据 storage 键前缀（与 dayData store 一致）
        chartData: [], // 趋势图数据：每日 { date, maxWeight, maxReps, maxVolume }（日期升序）
        chartReady: false, // 扫描完成后再挂载趋势图组件（首帧不创建 canvas）
        // 长按多选模式
        isSelectMode: false,
        selectedIndices: new Set(),
        // 长按手势识别：400ms 内未移动则判定为长按进入选择模式
        touchStartTime: 0,
        touchStartPos: null,
        touchMoved: false,
        longPressTimer: null,
      }
    },

    computed: {
      /** 是否已全选：选中条数等于当前展示条数 */
      isAllSelected() {
        return this.historyItems.length > 0 && this.selectedIndices.size === this.historyItems.length
      },
      /** 是否徒手动作（bodyweightMode）：徒手动作显示"总次数"而非"总重 kg" */
      isBodyweightAction() {
        const action = this.actStore ? this.actStore.getActionByName(this.actionName) : null
        return action ? action.bodyweightMode : false
      },
    },

    /** 页面加载：从 URL 参数取动作名、设置导航栏标题、初始化动作库 store */
    onLoad(options) {
      this.daySettingsStore.load()
      if (options.action) {
        this.actionName = decodeURIComponent(options.action);
        this.originalName = this.actionName;
      } else {
        this.actionName = '未知动作';
      }
      uni.setNavigationBarTitle({
        title: this.actionName + ' 历史记录'
      });
      // 初始化 store
      this.actStore = useActionStore()
      this.actStore.load()
      // 训练日缓存 store：扫描历史时优先命中内存缓存（首页已后台预热）
      this.dayDataCacheStore = useDayDataCacheStore()
    },

    /** 首次挂载：扫描本地训练日数据，构建该动作的历史列表与趋势图。
     *  扫描放到首帧之后（afterFirstPaint），页面壳立刻渲染，不卡跳转。 */
    mounted() {
      // 等转场动画结束再开始扫描：点击入口先"立刻进去"，数据随后补齐
      afterFirstPaint(() => {
        this.buildActionHistory()
      }, 350)
    },

    /** 离开页面：中止还在排队分片扫描，避免后台继续读 storage */
    onUnload() {
      if (this._scanTask) {
        this._scanTask.cancel()
        this._scanTask = null
      }
    },

    methods: {
      /** 触摸开始 */
      onRowTouchStart(e, idx) {
        this.touchStartTime = Date.now()
        this.touchStartPos = {
          x: e.touches[0].clientX,
          y: e.touches[0].clientY
        }
        this.touchMoved = false
        this.longPressTimer = setTimeout(() => {
          if (!this.touchMoved) {
            this.onRowLongPress(idx)
          }
        }, 400)
      },

      /** 触摸移动 */
      onRowTouchMove(e) {
        if (!this.touchStartPos) return
        const dx = Math.abs(e.touches[0].clientX - this.touchStartPos.x)
        const dy = Math.abs(e.touches[0].clientY - this.touchStartPos.y)
        if (dx > 10 || dy > 10) {
          this.touchMoved = true
          clearTimeout(this.longPressTimer)
        }
      },

      /** 触摸结束 */
      onRowTouchEnd() {
        clearTimeout(this.longPressTimer)
        this.touchStartPos = null
      },

      /** 长按进入选择模式 */
      onRowLongPress(idx) {
        uni.vibrateShort()
        if (!this.isSelectMode) {
          this.isSelectMode = true
          this.selectedIndices = new Set()
        }
        this.toggleSelection(idx)
      },

      /** 点击行（选择模式下切换选中状态） */
      onRowTap(idx) {
        if (this.isSelectMode) {
          this.toggleSelection(idx)
        }
      },

      /** 切换选中状态 */
      toggleSelection(idx) {
        const newSet = new Set(this.selectedIndices)
        if (newSet.has(idx)) {
          newSet.delete(idx)
        } else {
          newSet.add(idx)
        }
        this.selectedIndices = newSet
      },

      /** 全选/取消全选 */
      toggleSelectAll() {
        if (this.isAllSelected) {
          this.selectedIndices = new Set()
        } else {
          const newSet = new Set()
          for (let i = 0; i < this.historyItems.length; i++) {
            newSet.add(i)
          }
          this.selectedIndices = newSet
        }
      },

      /** 取消选择模式 */
      cancelSelect() {
        this.isSelectMode = false
        this.selectedIndices = new Set()
      },

      /** 导出选中项到剪贴板 */
      exportSelected() {
        if (this.selectedIndices.size === 0) {
          uni.showToast({
            title: '请先选择记录',
            icon: 'none'
          })
          return
        }

        const sortedIndices = Array.from(this.selectedIndices).sort((a, b) => a - b)
        let output = this.actionName + '：\n'

        sortedIndices.forEach((idx, i) => {
          const item = this.historyItems[idx]
          const entries = this.actionEntries[idx]
          const realEntries = entries ? entries.filter(e => !e.isPlaceholder) : []

          output += item.displayDate + '\n'
          realEntries.forEach((entry, eidx) => {
            output += '第' + (eidx + 1) + '组：' + this.getHistoryEntryText(entry) + '\n'
          })

          if (i < sortedIndices.length - 1) {
            output += '\n'
          }
        })

        uni.setClipboardData({
          data: output,
          success: () => {
            uni.showToast({
              title: '已复制到剪贴板',
              icon: 'success'
            })
            this.cancelSelect()
          }
        })
      },

      /** 获取历史条目显示文本（处理旧格式 + 单位） */
      getHistoryEntryText(entry) {
        const normalized = normalizeEntry(entry)
        return normalized ? getEntryDisplayText(normalized) : (entry.input || '')
      },

      /** 获取总重/总次数显示文本 */
      getTotalDisplayText(item, entries) {
        const realEntries = entries ? entries.filter(e => !e.isPlaceholder) : []
        const modes = realEntries.map(e => e.bwMode).filter(Boolean)
        if (modes.some(m => m === 'bodyweight')) {
          return `总次数：${item.totalToday}`
        }
        if (modes.some(m => m === 'weighted')) {
          return `总重：+${item.totalToday}kg`
        }
        return `总重：${item.totalToday}kg`
      },

      /** 获取差值显示文本 */
      getDiffText(item, entries) {
        const realEntries = entries ? entries.filter(e => !e.isPlaceholder) : []
        const isBW = realEntries.some(e => e.bwMode === 'bodyweight')
        const sign = item.diffValue > 0 ? '+' : ''
        return `(${sign}${item.diffValue}${isBW ? '' : 'kg'})`
      },

      /** 改名后的处理：调用 pinia 全局改名（改写所有训练日数据里的动作名），再重建历史 */
      onNameBlur(newNameRaw) {
        const newName = newNameRaw.trim()
        const oldName = this.originalName.trim()
        if (!newName || newName === oldName) return

        // 调用 pinia 全局改名
        this.actStore.renameAction(oldName, newName)
        this.actionName = newName
        this.originalName = newName
        uni.setNavigationBarTitle({
          title: newName + ' 历史记录'
        })

        // 重新加载当前页
        this.buildActionHistory()
      },

      /**
       * 构建该动作的全部历史（核心）：
       * 1) 遍历本地 storage 所有 fitness_daydata_* 键，取出该动作名下 entries；
       * 2) 跳过占位组（isPlaceholder），累加当日总容量；
       * 3) 按日期降序（最新在上），并计算每条相对上一次（更旧一条）的容量增减 diffValue；
       * 4) 切片分页 + 触发趋势图数据构建。
       *
       * 性能：整页扫描是同步读 storage，数据多时会把首屏卡住，
       * 所以改成「首帧之后 + 按日期降序分片读取 + 边读边渲染」：
       * 页面立刻可见，最新记录先出来，读完再画趋势图。
       */
      buildActionHistory() {
        // 中止上一次未完成的扫描（改名后会重跑）
        if (this._scanTask) {
          this._scanTask.cancel()
          this._scanTask = null
        }

        // 训练日键：走共享枚举缓存（首页后台预热已枚举过一次），命中时零 storage 读取
        let dates = []
        try {
          dates = getDayDataDates().slice().sort((a, b) => b.localeCompare(a)) // 日期降序（最新在前）
        } catch (e) {
          this.resetHistory()
          return
        }

        // 增量构建（都是普通数组，不进响应式）：避免每片都全量重建 + 全量 setData
        const recs = []
        const hist = []
        const ents = []
        this.displayCount = 10
        this.isScanning = true
        this._scanTask = runChunked(dates, {
          chunkSize: 40,
          onItem: (dateStr) => {
            // 走 dayDataCacheStore：首页后台预热过的日期直接命中内存缓存，零 storage 读取；
            // 数据新鲜度由 utils/dataVersion.js 的脏标记保证
            const dd = this.dayDataCacheStore ?
              this.dayDataCacheStore.getDayData(dateStr) : (uni.getStorageSync(this.DAYDATA_PREFIX + dateStr) || {})
            // 取该训练日里本动作的全部组记录
            const arr = Array.isArray(dd.entries?.[this.actionName]) ?
              dd.entries[this.actionName] : []
            // 过滤掉占位空组，只保留真实做过的组
            const realEntries = Array.isArray(arr) ? arr.filter(e => !e.isPlaceholder) : []
            if (realEntries.length > 0) {
              const i = recs.length
              // 当日总容量 = 所有真实组 total 之和（保留两位小数）
              const totalToday = Math.round(realEntries.reduce((s, e) => s + e.total, 0) * 100) / 100
              recs.push({
                dateStr,
                totalToday,
                details: arr,
              })
              const parts = dateStr.split('-')
              hist.push({
                displayDate: `${parts[0]}/${parts[1]}/${parts[2]}`,
                totalToday,
                diffValue: 0, // 还没有更旧的一条，先给 0，下面补算上一条
              })
              ents.push(arr)
              // 上一条（较新）现在有了"更旧的一条"，补算它的容量增减
              if (i > 0) {
                hist[i - 1].diffValue = Math.round((recs[i - 1].totalToday - totalToday) * 100) / 100
              }
            }
          },
          // 每片结束刷新一次可见列表：只写"当前可见的前 displayCount 条"，
          // 不再每片重建整个 allHist/allEnts/allRecs（原来 20 次全量重建 + 20 次大 setData）
          onSlice: () => {
            const count = Math.min(this.displayCount, hist.length)
            this.historyItems = hist.slice(0, count)
            this.actionEntries = ents.slice(0, count)
            // 模板里 allHist[idx + 1] 用来判断"有没有上一次训练"，多给一条
            this.allHist = hist.slice(0, count + 1)
          },
          onDone: () => {
            this.allHist = hist
            this.allEnts = ents
            this.allRecs = recs
            this.updateDisplayData()
            this.buildChartData()
            this.isScanning = false
            this.chartReady = true
          }
        })
      },

      /** 清空历史（读取 storage 失败时兜底） */
      resetHistory() {
        this.allHist = []
        this.allEnts = []
        this.allRecs = []
        this.historyItems = []
        this.actionEntries = []
        this.chartData = []
        this.chartReady = true
        this.isScanning = false
      },

      /** 分页切片：只展示前 displayCount 条，其余随"上滑加载更多"逐步放出 */
      updateDisplayData() {
        const count = Math.min(this.displayCount, this.allHist.length)
        this.historyItems = this.allHist.slice(0, count)
        this.actionEntries = this.allEnts.slice(0, count)
      },

      /** 触底加载更多：每次多放 10 条，200ms 防抖模拟加载态 */
      loadMore() {
        if (this.loadingMore || this.historyItems.length >= this.allHist.length) {
          return
        }
        this.loadingMore = true
        setTimeout(() => {
          this.displayCount += 10
          this.updateDisplayData()
          this.loadingMore = false
        }, 200)
      },

      /**
       * 构建趋势折线图数据：遍历每次训练，逐组累加
       * 当日总容量(Σ weight×reps)、当日最大重量及其对应次数；
       * 最终按日期升序排列（图表横轴从左到右时间推进）。
       */
      buildChartData() {
        const data = []
        for (const rec of this.allRecs) {
          let maxWeight = 0
          let maxRepsAtMaxWeight = 0
          let totalVolume = 0
          for (const entry of rec.details) {
            // 兼容旧版组结构：normalizeEntry 归一化出 stages（每阶段重量×次数）
            const normalized = normalizeEntry(entry)
            const stages = normalized ? normalized.stages : []
            for (const stage of stages) {
              const w = Number(stage.weight) || 0
              const r = Number(stage.reps) || 0
              totalVolume += Math.round(w * r * 100) / 100
              if (w > maxWeight) {
                maxWeight = w
                maxRepsAtMaxWeight = r
              }
            }
          }
          data.push({
            date: rec.dateStr,
            maxWeight,
            maxReps: maxRepsAtMaxWeight,
            maxVolume: totalVolume,
          })
        }
        // 图表横轴需时间升序，故此处反转排序
        data.sort((a, b) => a.date.localeCompare(b.date))
        this.chartData = data
      },

      /** 趋势图切换时间范围（近 N 次）：当前由图表组件内部自处理筛选，页面预留扩展点 */
      onChartRangeChange(range) {
        // 图表组件内部自行处理筛选，这里可按需扩展
      },
    },
  }
</script>

<style scoped>
  /* ================= 整体容器 & 深色模式 ================= */
  .header-fixed {
    flex-shrink: 0;
    background: inherit;
    z-index: 10;
    border-bottom: 1px solid var(--border-color);
    display: flex;
    align-items: center;
    height: 44px;
  }

  .container.light .header-fixed {
    border-bottom-color: var(--border-color);
  }

  .container.dark .header-fixed {
    border-color: var(--text-placeholder);
    color: var(--text-primary);
  }

  .text {
    flex: 0 0 auto;
    height: 36px;
    font-size: 18px;
    margin-top: 5px;
    margin-left: 10px;
    color: var(--text-muted);
  }

  .container.light .text {
    color: var(--text-muted);
  }

  .container.dark .text {
    color: var(--text-secondary);
  }

  .action-name-input {
    width: 100%;
    height: 36px;
    font-size: 18px;
    border: none;
  }

  .container.dark .action-name-input {
    border-color: var(--text-placeholder);
    color: var(--text-primary);
  }

  .container {
    position: relative;
    height: 100vh;
    overflow: hidden;
    display: flex;
    flex-direction: column;
  }

  .container.light {
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .container.dark {
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  /* 历史列表：scroll-view 负责滚动 */
  .history-list {
    flex: 1;
    height: 0;
    overflow-y: auto;
    width: 100vw;
  }

  .history-list::-webkit-scrollbar {
    width: 0;
    height: 0;
  }

  /* 每一行的布局 */
  .history-row {
    display: flex;
    flex-direction: row;
    justify-content: space-between;
    align-items: flex-start;
    padding: 10px 10px;
    border-bottom: 1px solid var(--border-color);
  }

  .container.dark .history-row {
    border-color: var(--border-color);
  }

  /* 左侧的两行：entries-text + diff */
  .left-block {
    display: flex;
    flex-direction: column;
  }

  .entry-index,
  .entry-text {
    font-size: 14px;
    margin-right: 2px;
  }

  /* 第二行：总重量 + 括号增减 */
  .total-diff-text {
    margin-top: 4px;
    font-size: 16px;
    color: var(--text-secondary);
  }

  .container.dark .total-diff-text {
    color: var(--text-secondary);
  }

  /* 括号里的"增减"要比总重量字体小一点 */
  .total-diff-text text {
    font-size: 14px;
    margin-left: 4px;
  }

  /* 增减文本颜色 */
  .diff-positive {
    color: var(--danger);
  }

  .diff-negative {
    color: var(--success);
  }

  .diff-neutral {
    color: var(--text-muted);
  }

  /* 右侧的日期 */
  .right-block {
    /* 右对齐 */
  }

  .date-text {
    font-size: 14px;
    color: var(--text-secondary);
  }

  .container.dark .date-text {
    color: var(--text-secondary);
  }

  /* "暂无历史" 文本 */
  .no-data {
    margin-top: 50px;
    text-align: center;
    color: var(--text-secondary);
  }

  .container.dark .no-data {
    color: var(--text-secondary);
  }

  /* 加载更多提示 */
  .load-more,
  .no-more {
    padding: 20px 0;
    text-align: center;
  }

  .load-more-text,
  .no-more-text {
    font-size: 14px;
    color: var(--text-secondary);
  }

  .container.dark .load-more-text,
  .container.dark .no-more-text {
    color: var(--text-secondary);
  }

  /* 底部操作栏 */
  .action-bar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 10px 16px;
    background-color: var(--bg-secondary);
    border-top: 1px solid var(--border-color);
    flex-shrink: 0;
  }

  .container.dark .action-bar {
    background-color: var(--bg-secondary);
    border-color: var(--border-color);
  }

  .action-bar-left,
  .action-bar-right {
    display: flex;
    align-items: center;
    gap: 12px;
  }

  .select-all-btn,
  .export-btn,
  .cancel-btn {
    padding: 8px 16px;
    border-radius: 6px;
    font-size: 14px;
  }

  .select-all-btn {
    background-color: var(--bg-tertiary);
    color: var(--text-primary);
  }

  .export-btn {
    background-color: var(--primary);
    color: #fff;
  }

  .cancel-btn {
    background-color: var(--bg-tertiary);
    color: var(--text-secondary);
  }

  .selected-count {
    font-size: 14px;
    color: var(--text-secondary);
  }

  /* 复选框样式 */
  .checkbox-wrapper {
    display: flex;
    align-items: center;
    margin-right: 10px;
  }

  .checkbox {
    width: 22px;
    height: 22px;
    border: 2px solid var(--border-color);
    border-radius: 4px;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .checkbox.checked {
    background-color: var(--primary);
    border-color: var(--primary);
  }

  .checkmark {
    color: #fff;
    font-size: 14px;
    font-weight: bold;
  }

  /* 选中行高亮 */
  .history-row.selected {
    background-color: var(--bg-secondary);
  }

  .container.dark .history-row.selected {
    background-color: var(--bg-secondary);
  }
</style>
