<!--
 * ============================================================
 * 页面：管理动作（自定义动作排序 / 删除 / 添加）
 * 路由：/subpkg-secondary/manageActions/manageActions
 *       入口：训练日页或模板编辑页 navigateTo 进入，
 *       URL 参数 chosenActions 为 JSON 编码的当前已选动作名数组
 * 职责：对当前列表中的动作做三件事 ——
 *       ① 长按进入拖拽模式上下排序（movable-area/movable-view）；
 *       ② 左滑卡片露出删除按钮，二次确认后移除；
 *       ③ 点"添加动作"弹窗从动作库搜索多选追加。
 * 数据流：纯本地，不依赖后端。
 *       进入时读 URL 参数 chosenActions（JSON 数组）初始化 sortedActions；
 *       动作候选名来自 pinia actionStore.actionNames（预设+自定义动作库）；
 *       保存时把排序后的动作名数组写入本地 storage 键 _pendingManageActions，
 *       再 navigateBack 返回上一页，由上一页 onShow 读取该键应用结果。
 * ============================================================
 -->
<template>
  <view class="container"
    :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }">
    <view class="manage-container">
      <!-- <view class="manage-header">
        <text class="manage-back-btn" @click="goBack">‹ 返回</text>
        <text class="manage-title">管理动作</text>
        <text class="manage-hint">长按拖拽排序，左滑删除</text>
      </view> -->

      <!-- 动作排序列表：拖拽模式下禁用滚动，避免 movable-view 与滚动冲突 -->
      <scroll-view class="manage-body" :scroll-y="!isDragMode" :scroll-with-animation="false">
        <!-- movable-area 高度按条目数动态撑开；slot 占位槽 + movable-view 悬浮卡片分离，便于拖拽动画 -->
        <movable-area class="manage-movable-area" :style="{ height: sortedActions.length * 110 + 55 + 'rpx' }">
          <!-- 静态占位槽：每个动作固定位置，拖拽交换时仅动 movable-view -->
          <view v-for="(item, index) in sortedActions" :key="'slot'+index" class="manage-item-slot"
            :style="{ top: index * 110 + 'rpx' }"></view>
          <!-- 可拖拽卡片：direction=vertical 只允许纵向移动，itemY 控制初始/目标位置 -->
          <movable-view v-for="(act, idx) in sortedActions" :key="act" direction="vertical" class="manage-movable-item"
            :y="itemY[idx]" :disabled="!isDragMode" :class="{ 'is-dragging': dragIdx === idx }"
            @touchstart="onSortTouchStart($event, idx)" @touchmove="onSortTouchMove($event, idx)"
            @touchend="onSortTouchEnd($event, idx); isDragMode ? onSortDragEnd() : null"
            @change="onSortDragMove($event, idx)">
            <view class="manage-card-wrapper">
              <!-- 删除按钮底色：左滑露出（sortSlideX[idx] < 0 时淡入） -->
              <view class="manage-delete-bg" :style="{ opacity: (sortSlideX[idx] || 0) < 0 ? 1 : 0 }">
                <text class="manage-delete-btn" @click.stop="handleSortDelete(idx)">删除</text>
              </view>
              <!-- 卡片本体：左滑时 translateX 偏移露出后方删除按钮 -->
              <view class="manage-card" :style="{ transform: 'translateX(' + (sortSlideX[idx] || 0) + 'px)' }"
                @touchstart="onSortSlideStart($event, idx)" @touchmove="onSortSlideMove($event, idx)"
                @touchend="onSortSlideEnd(idx)">
                <text class="manage-card-label">{{ act }}</text>
                <text class="manage-drag-icon">≡</text>
              </view>
            </view>
          </movable-view>
        </movable-area>
        <view v-if="sortedActions.length === 0" class="manage-empty">
          <text class="empty-icon">📭</text>
          <text class="empty-text">暂无动作</text>
          <text class="empty-hint">点击下方"添加动作"按钮添加</text>
        </view>
      </scroll-view>

      <!-- 底部操作栏：添加动作（打开选择弹窗）/ 保存编辑（写 storage 返回） -->
      <view class="manage-footer">
        <button class="manage-btn-add" @click="openAddPopup">添加动作</button>
        <button class="manage-btn-save" @click="saveManageActions">保存编辑</button>
      </view>
    </view>

    <!-- 添加动作弹窗：搜索框 + 动作网格多选，已在列表中的动作置灰 -->
    <view v-if="showAddPopup" class="popup-overlay" @click.self="closeAddPopup">
      <view class="overlay-bg" @click="closeAddPopup"></view>
      <view class="modal-panel action-picker-panel glass-panel fade-in" @click.stop>
        <view class="modal-header action-picker-header">
          <text class="modal-title">选择动作</text>
          <text class="close-icon" @click="closeAddPopup">×</text>
        </view>
        <view class="modal-body action-picker-body">
          <view class="search-bar-container">
            <view class="search-bar-inner glass-panel">
              <text class="search-icon">🔍</text>
              <input ref="searchInput" v-model="searchKeyword" class="search-bar-input" placeholder="搜索动作名称..."
                @input="filterActions" confirm-type="search" :focus="searchFocus" />
              <text v-if="searchKeyword" class="clear-icon" @click="clearSearch">×</text>
            </view>
          </view>
          <view class="action-grid-inner">
            <view v-for="(act, idx) in filteredActions" :key="idx" class="action-grid-item"
              :class="{ 'action-selected': selectedActionIdxs.includes(idx), 'action-already-added': sortedActions.includes(act) }"
              @click="selectAction(idx)">
              <view class="act-name-container">
                <text class="act-name">{{ act }}</text>
              </view>
              <view v-if="selectedActionIdxs.includes(idx)" class="select-check">✓</view>
            </view>
            <view v-if="filteredActions.length === 0" class="no-data-v2">
              <text class="no-data-icon">🤷‍♂️</text>
              <text class="no-data-text">未找到相关动作</text>
              <text class="no-data-sub">请检查关键词或在首页添加</text>
            </view>
            <view class="list-bottom-guard"></view>
          </view>
          <view class="confirm-add-btn" @click="addSelectedAction">确认添加{{ selectedActionIdxs.length ? ' (' + selectedActionIdxs.length + ')' : '' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js'
  import {
    useActionStore
  } from '@/stores/action.js'

  export default {
    data() {
      return {
        // ===== 添加动作弹窗状态 =====
        searchKeyword: '',      // 搜索框关键词
        filteredActions: [],    // 按关键词过滤后的候选动作名列表
        selectedActionIdxs: [], // 弹窗中已勾选的候选下标（多选）
        searchFocus: false,     // 打开弹窗后自动聚焦搜索框
        showAddPopup: false,    // 添加弹窗开关
        // ===== 排序列表状态 =====
        sortedActions: [],  // 当前正在编辑的动作名有序数组（页面核心数据）
        itemY: [],          // 每个 movable-view 的纵向 y 坐标（px），驱动拖拽定位
        isDragMode: false,  // 是否处于长按触发的拖拽排序模式
        dragIdx: -1,        // 正在拖拽的卡片下标
        isDragTriggered: false, // 本次 touch 是否已触发长按拖拽（区分点击 vs 长按）
        lastTargetIdx: -1,  // 拖拽中上一次交换的目标下标（防连续重复交换）
        rowHeight: 130,     // 单行高度（px，按屏幕宽度换算）
        sortLongPressTimer: null, // 长按定时器
        sortLongPressThreshold: 100, // 长按判定阈值 ms（100ms 即触发拖拽，手感跟手）
        // ===== 左滑删除状态 =====
        sortSlideX: {},      // 每行的水平偏移 { idx: px }，负值=左滑露出删除按钮
        sortSlideStartX: 0,
        sortSlideStartY: 0,
        sortSlideActive: false, // 当前行是否已进入左滑手势（方向锁）
        actionStore: null,
        daySettingsStore: null,
      }
    },
    /**
     * 页面加载：从 URL 参数 chosenActions（encodeURIComponent(JSON 数组)）
     * 还原出初始动作列表，再按屏幕宽度换算每行 y 坐标。
     */
    onLoad(e) {
      console.log('[manageActions] page loaded')
      this.daySettingsStore = useDaySettingsStore()
      this.actionStore = useActionStore()
      try {
        const chosen = JSON.parse(decodeURIComponent(e.chosenActions || '[]'))
        this.sortedActions = Array.isArray(chosen) ? [...chosen] : []
      } catch (err) {
        this.sortedActions = []
      }
      this.$nextTick(() => this.initSortPositions())
    },
    methods: {
      goBack() {
        uni.navigateBack()
      },
      /** 搜索过滤：在 actionStore 全部动作名里按关键词模糊匹配，清空已选 */
      filterActions() {
        const kw = this.searchKeyword.trim().toLowerCase()
        const all = this.actionStore ? this.actionStore.actionNames : []
        if (!kw) {
          this.filteredActions = all.slice()
        } else {
          this.filteredActions = all.filter(act =>
            act.toLowerCase().includes(kw)
          )
        }
        this.selectedActionIdxs = []
      },
      clearSearch() {
        this.searchKeyword = ''
        this.filterActions()
      },
      /** 弹窗内点选/反选候选动作（已在列表中的不允许重复添加） */
      selectAction(idx) {
        const act = this.filteredActions[idx]
        if (this.sortedActions.includes(act)) {
          uni.showToast({
            title: '动作已在列表中',
            icon: 'none'
          })
          return
        }
        const i = this.selectedActionIdxs.indexOf(idx)
        if (i === -1) {
          this.selectedActionIdxs.push(idx)
        } else {
          this.selectedActionIdxs.splice(i, 1)
        }
      },
      /** 打开添加弹窗：重置搜索与选中态，自动聚焦输入框 */
      openAddPopup() {
        this.showAddPopup = true
        this.filterActions()
        this.selectedActionIdxs = []
        this.searchKeyword = ''
        this.$nextTick(() => {
          this.searchFocus = true
        })
      },
      closeAddPopup() {
        this.showAddPopup = false
        this.searchFocus = false
        this.selectedActionIdxs = []
        this.searchKeyword = ''
      },
      /** 确认添加：把勾选的候选动作追加到 sortedActions 末尾（去重），重算位置 */
      addSelectedAction() {
        if (this.selectedActionIdxs.length === 0) {
          uni.showToast({
            title: '请选择至少一个动作',
            icon: 'none'
          })
          return
        }
        let added = 0
        let skipped = 0
        this.selectedActionIdxs.forEach(idx => {
          const actName = this.filteredActions[idx]
          if (!this.sortedActions.includes(actName)) {
            this.sortedActions.push(actName)
            added++
          } else {
            skipped++
          }
        })
        this.$nextTick(() => this.initSortPositions())
        this.closeAddPopup()
        if (added > 0) {
          const msg = skipped > 0 ? `已添加 ${added} 个动作（跳过 ${skipped} 个重复）` : `已添加 ${added} 个动作`
          uni.showToast({ title: msg, icon: 'success', duration: 1500 })
        } else {
          uni.showToast({ title: '所选动作已在列表中', icon: 'none' })
        }
      },
      /**
       * 初始化每行 y 坐标：按屏幕宽度把 110rpx 换算成 px，
       * 第 i 行 y = i * rowHeight。拖拽交换后也用它复位。
       */
      initSortPositions() {
        let windowWidth = 375
        try {
          if (typeof wx !== 'undefined' && wx.getWindowInfo) {
            const info = wx.getWindowInfo()
            windowWidth = info.windowWidth || 375
          } else {
            const sys = uni.getSystemInfoSync()
            windowWidth = sys.windowWidth || 375
          }
        } catch (e) {
          windowWidth = 375
        }
        // 750rpx 设计稿宽度换算：110rpx = windowWidth/750*110 px
        const rh = (windowWidth / 750) * 110
        this.rowHeight = rh
        const newItemY = []
        for (let i = 0; i < this.sortedActions.length; i++) {
          newItemY[i] = Math.round(i * rh)
        }
        this.itemY = newItemY
      },
      // ===== 长按触发拖拽排序 =====
      /** 触摸开始：起一个 100ms 长按定时器，未移动则触发拖拽模式 */
      onSortTouchStart(e, idx) {
        if (this.sortLongPressTimer) clearTimeout(this.sortLongPressTimer)
        this.sortLongPressTimer = setTimeout(() => {
          this.onSortDragTrigger(idx)
        }, this.sortLongPressThreshold)
      },
      /** 手指移动说明用户在滑动（非长按），取消拖拽定时器 */
      onSortTouchMove(e, idx) {
        if (this.sortLongPressTimer) clearTimeout(this.sortLongPressTimer)
      },
      onSortTouchEnd(e, idx) {
        if (this.sortLongPressTimer) clearTimeout(this.sortLongPressTimer)
      },
      /** 长按命中：进入拖拽模式，震动反馈 */
      onSortDragTrigger(idx) {
        this.isDragTriggered = true
        this.dragIdx = idx
        this.isDragMode = true
        this.lastTargetIdx = -1
        uni.vibrateShort()
      },
      /**
       * 拖拽中 movable-view 的 change 回调：
       * 当拖动位移超过半行高时与上/下一行交换数组项，并平滑复位其余行 y 坐标；
       * 未超阈值时只 clamped 更新当前行 y，限制在列表首尾范围内。
       */
      onSortDragMove(e, idx) {
        if (!this.isDragMode || this.dragIdx !== idx) return
        const currentY = e.detail.y
        const baseY = idx * this.rowHeight
        const offsetY = currentY - baseY
        // 位移超过半行高 → 与相邻行交换
        const shouldSwapDown = offsetY > this.rowHeight * 0.5 && idx < this.sortedActions.length - 1
        const shouldSwapUp = offsetY < -this.rowHeight * 0.5 && idx > 0
        if (shouldSwapDown || shouldSwapUp) {
          const targetIdx = shouldSwapDown ? idx + 1 : idx - 1
          if (targetIdx === this.lastTargetIdx) return
          this.lastTargetIdx = targetIdx
          // 解构交换数组相邻两项
          const list = [...this.sortedActions];
          [list[idx], list[targetIdx]] = [list[targetIdx], list[idx]]
          this.sortedActions = list
          this.dragIdx = targetIdx
          this.smoothSortPositions()
          uni.vibrateShort()
        } else {
          // 未达交换阈值：跟随手指，但限制在列表首尾范围内
          const minY = 0
          const maxY = (this.sortedActions.length - 1) * this.rowHeight
          const clampedY = Math.max(minY, Math.min(currentY, maxY))
          this.$set(this.itemY, idx, clampedY)
        }
      },
      /** 拖拽交换后，把所有行 y 坐标重新对齐到各自新位置（带 CSS transition 平滑归位） */
      smoothSortPositions() {
        for (let i = 0; i < this.sortedActions.length; i++) {
          this.$set(this.itemY, i, i * this.rowHeight)
        }
      },
      /** 拖拽结束：退出拖拽模式，按最终数组顺序重新对齐位置 */
      onSortDragEnd() {
        if (!this.isDragTriggered) return
        this.isDragMode = false
        this.dragIdx = -1
        this.lastTargetIdx = -1
        this.initSortPositions()
        this.isDragTriggered = false
      },
      /**
       * 保存编辑：把排序后的动作名数组序列化写入本地 storage 键
       * _pendingManageActions，100ms 后 navigateBack；
       * 上一页 onShow 会读取该键拿到最新顺序并应用（跨页传值用 storage 中转）。
       */
      saveManageActions(e) {
        console.log('[manageActions] saveManageActions called, sortedActions:', [...this.sortedActions])
        const dataToSave = JSON.stringify([...this.sortedActions])
        try {
          uni.setStorageSync('_pendingManageActions', dataToSave)
          console.log('[manageActions] storage sync set success')
          // 验证写入
          const verify = uni.getStorageSync('_pendingManageActions')
          console.log('[manageActions] verify read:', verify ? 'OK' : 'FAIL')
        } catch (err) {
          console.error('[manageActions] storage set fail:', err)
        }
        setTimeout(() => {
          uni.navigateBack()
        }, 100)
      },
      // ===== 左滑删除 =====
      onSortSlideStart(e, idx) {
        // 一次只允许一行处于左滑状态，先收起其他行
        this.closeAllSlides(idx)
        this.sortSlideStartX = e.touches[0].pageX
        this.sortSlideStartY = e.touches[0].pageY
        this.sortSlideActive = false
        this.$set(this.sortSlideX, idx, 0)
      },
      /** 收起所有已左滑的行（exceptIdx 除外） */
      closeAllSlides(exceptIdx = -1) {
        const slideKeys = Object.keys(this.sortSlideX)
        slideKeys.forEach(key => {
          const k = Number(key)
          if (k !== exceptIdx && (this.sortSlideX[k] || 0) !== 0) {
            this.$set(this.sortSlideX, k, 0)
          }
        })
      },
      /**
       * 左滑手势：方向锁——横向位移 >10px 且明显大于纵向位移才进入滑动；
       * 只允许左滑（dx<0），最大露出 70px；右滑带阻尼回弹。
       */
      onSortSlideMove(e, idx) {
        const dx = e.touches[0].pageX - this.sortSlideStartX
        const dy = e.touches[0].pageY - this.sortSlideStartY
        if (!this.sortSlideActive) {
          if (Math.abs(dx) > 10 && Math.abs(dx) > Math.abs(dy) * 1.5) {
            this.sortSlideActive = true
          } else {
            return
          }
        }
        if (dx < 0) {
          // 左滑：最多露出 70px
          this.$set(this.sortSlideX, idx, Math.max(dx, -70))
        } else {
          // 右滑：阻尼 0.3，不超出 0
          this.$set(this.sortSlideX, idx, Math.min(0, (this.sortSlideX[idx] || 0) + dx * 0.3))
        }
      },
      /** 松手：左滑超过 35px 则吸住到 -70px（露出删除按钮），否则回弹到 0 */
      onSortSlideEnd(idx) {
        if (!this.sortSlideActive) return
        if ((this.sortSlideX[idx] || 0) < -35) {
          this.$set(this.sortSlideX, idx, -70)
        } else {
          this.$set(this.sortSlideX, idx, 0)
        }
        this.sortSlideActive = false
      },
      /** 点击删除：二次确认后从 sortedActions 移除该动作并复位位置 */
      handleSortDelete(idx) {
        const name = this.sortedActions[idx]
        uni.showModal({
          title: '删除动作',
          content: `确定要删除 "${name}" 吗？`,
          success: (res) => {
            if (res.confirm) {
              this.sortedActions.splice(idx, 1)
              this.initSortPositions()
            }
            this.$set(this.sortSlideX, idx, 0)
          },
        })
      },
    },
    /** 页面卸载前清理长按定时器，避免内存泄漏 */
    beforeUnmount() {
      if (this.sortLongPressTimer) clearTimeout(this.sortLongPressTimer)
    },
  }
</script>

<style scoped>
  .container {
    height: 100vh;
    overflow: hidden;
    display: flex;
    flex-direction: column;
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .manage-container {
    display: flex;
    flex-direction: column;
    height: 100vh;
    overflow: hidden;
  }

  .manage-header {
    padding: 20rpx 30rpx;
    display: flex;
    align-items: center;
    gap: 16rpx;
    flex-wrap: wrap;
    background: var(--bg-secondary);
    border-bottom: 1rpx solid var(--border-color);
    flex-shrink: 0;
  }

  .manage-back-btn {
    font-size: 28rpx;
    color: var(--text-secondary);
    padding: 8rpx 16rpx;
    border-radius: 8rpx;
  }

  .manage-back-btn:active {
    opacity: 0.6;
  }

  .manage-title {
    font-size: 32rpx;
    font-weight: bold;
    color: var(--text-primary);
  }

  .manage-hint {
    font-size: 24rpx;
    color: var(--text-muted);
    margin-left: auto;
  }

  .manage-body {
    flex: 1;
    height: 0;
    background: var(--bg-primary);
  }

  .manage-movable-area {
    width: 100%;
    position: relative;
  }

  .manage-item-slot {
    position: absolute;
    left: 0;
    right: 0;
    height: 110rpx;
    pointer-events: none;
  }

  .manage-movable-item {
    width: 100%;
    height: 66px;
    display: flex;
    align-items: center;
    box-sizing: border-box;
  }

  .manage-movable-item:not(.is-dragging) {
    transition: transform 0.2s cubic-bezier(0.25, 1, 0.5, 1) !important;
  }

  .manage-card-wrapper {
    margin: 0 30rpx;
    width: calc(100% - 60rpx);
    height: 50px;
    position: relative;
  }

  .manage-delete-bg {
    position: absolute;
    right: 0;
    top: 0;
    bottom: 0;
    width: 70px;
    height: 50px;
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 1;
    transition: opacity 0.2s ease;
  }

  .manage-delete-btn {
    background: var(--danger);
    color: #fff;
    font-size: 12px;
    padding: 10px 14px;
    border-radius: 8px;
  }

  .manage-card {
    position: relative;
    z-index: 2;
    width: 100%;
    height: 100%;
    background-color: var(--bg-card);
    border-radius: 12rpx;
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 0 24rpx;
    box-shadow: 0 0 5rpx var(--shadow-color);
    transition: transform 0.15s ease;
    box-sizing: border-box;
  }

  .manage-card-label {
    font-size: 28rpx;
    color: var(--text-primary);
  }

  .manage-drag-icon {
    font-size: 32rpx;
    color: var(--text-muted);
  }

  .is-dragging .manage-card {
    transform: scale(1.05);
    box-shadow: 0 10rpx 30rpx var(--shadow-color);
    border: 1px solid var(--border-color);
    z-index: 999;
  }

  .is-dragging {
    z-index: 999 !important;
    transition: none !important;
  }

  .manage-empty {
    padding: 100rpx 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
  }

  .empty-icon {
    font-size: 60rpx;
    margin-bottom: 20rpx;
  }

  .empty-text {
    font-size: 32rpx;
    color: var(--text-primary);
    font-weight: bold;
    margin-bottom: 12rpx;
  }

  .empty-hint {
    font-size: 26rpx;
    color: var(--text-secondary);
  }

  .manage-footer {
    padding: 30rpx;
    display: flex;
    gap: 20rpx;
    justify-content: center;
    background: var(--bg-secondary);
    border-top: 1rpx solid var(--border-color);
    flex-shrink: 0;
    z-index: 100;
    position: relative;
  }

  .manage-btn-add {
    flex: 1;
    height: 90rpx;
    line-height: 90rpx;
    background-color: var(--bg-tertiary);
    color: var(--text-primary);
    border-radius: 12rpx;
    font-size: 30rpx;
    text-align: center;
    border: 1rpx solid var(--border-color);
  }

  .manage-btn-save {
    flex: 1;
    height: 90rpx;
    line-height: 90rpx;
    background-color: #2ed573;
    color: #fff;
    border-radius: 12rpx;
    font-size: 30rpx;
    text-align: center;
  }

  .fade-in {
    animation: fadeIn 0.2s ease-out;
  }

  @keyframes fadeIn {
    from {
      opacity: 0;
      transform: scale(0.9);
    }

    to {
      opacity: 1;
      transform: scale(1);
    }
  }

  .close-icon {
    width: 40px;
    height: 40px;
  }

  .no-border::after,
  .no-border::before {
    display: none !important;
  }

  .popup-overlay {
    align-items: center;
  }

  .action-picker-panel {
    width: 85vw !important;
    max-height: 70vh !important;
    border-radius: 24px !important;
    overflow: hidden;
    box-shadow: 0 15px 35px var(--shadow-color);
  }

  .action-picker-header {
    padding: 16px 20px 0 !important;
  }

  .action-picker-body {
    padding: 0 20px !important;
    position: relative;
  }

  .search-bar-container {
    padding: 15px 0 12px;
    position: sticky;
    top: 0;
    z-index: 10;
  }

  .search-bar-inner {
    display: flex;
    align-items: center;
    height: 48px;
    background: var(--bg-input);
    border-radius: 100px;
    padding: 0 16px;
    border: 1rpx solid var(--border-color);
    transition: all 0.2s;
  }

  .search-bar-inner:focus-within {
    border-color: rgba(55, 155, 255, 0.3);
  }

  .search-icon {
    font-size: 16px;
    color: var(--text-secondary);
    margin-right: 10px;
  }

  .search-bar-input {
    flex: 1;
    height: 100%;
    font-size: 15px;
    color: var(--text-primary);
  }

  .clear-icon {
    font-size: 20px;
    color: var(--text-secondary);
    padding: 5px;
  }

  .action-grid-inner {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    padding-bottom: 20px;
  }

  .list-bottom-guard {
    height: 8px;
    width: 100%;
    pointer-events: none;
  }

  .action-grid-item {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
    width: calc(50% - 8px);
    margin-bottom: 12px;
    height: 54px;
    background: var(--grid-item-bg);
    border-radius: 14px;
    padding: 0 12px;
    border: 1px solid var(--border-color);
    box-sizing: border-box;
    transition: all 0.15s ease;
  }

  .act-name-container {
    width: 100%;
    display: flex;
    justify-content: center;
    align-items: center;
  }

  .action-grid-item:active {
    transform: scale(0.96);
    opacity: 0.8;
  }

  .act-name {
    font-size: 14px;
    color: var(--text-primary);
    text-align: center;
    line-height: 1.2;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
    font-weight: 500;
  }

  .action-selected {
    background: rgba(55, 155, 255, 0.2) !important;
    border: 2px solid var(--primary) !important;
  }

  .action-selected .act-name {
    color: var(--primary) !important;
    font-weight: bold;
  }

  .action-already-added {
    opacity: 0.5;
  }

  .action-already-added .act-name {
    color: var(--text-muted) !important;
  }

  .select-check {
    position: absolute;
    top: -6px;
    right: -6px;
    width: 18px;
    height: 18px;
    background: var(--primary);
    color: #fff;
    border-radius: 50%;
    font-size: 11px;
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 2;
  }

  .no-data-v2 {
    width: 100%;
    padding: 50px 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    text-align: center;
  }

  .no-data-icon {
    font-size: 40px;
    margin-bottom: 15px;
  }

  .no-data-text {
    font-size: 16px;
    color: var(--text-primary);
    font-weight: bold;
    margin-bottom: 8px;
  }

  .no-data-sub {
    font-size: 13px;
    color: var(--text-secondary);
  }

  .container.light .confirm-add-btn {
    background: rgba(255, 255, 255, 0.6);
    border-color: rgba(200, 200, 200, 0.35);
    box-shadow:
      0 0 0 0.5px rgba(255, 255, 255, 0.5) inset,
      0 1px 3px rgba(255, 255, 255, 0.4) inset,
      0 2px 12px rgba(0, 0, 0, 0.1);
  }

  .confirm-add-btn {
    position: sticky;
    bottom: 20px;
    z-index: 10;
    width: 100%;
    height: 48px;
    background: rgba(36, 36, 36, 0.6);
    border: 1rpx solid rgba(255, 255, 255, 0.12);
    border-radius: 60rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    color: var(--text-primary);
    font-size: 15px;
    font-weight: 400;
    backdrop-filter: blur(20px) saturate(150%);
    -webkit-backdrop-filter: blur(20px) saturate(150%);
    box-shadow:
      0 0 0 0.5px rgba(255, 255, 255, 0.08) inset,
      0 1px 3px rgba(255, 255, 255, 0.06) inset,
      0 2px 12px rgba(0, 0, 0, 0.2);
  }

  .confirm-add-btn:active {
    transform: scale(0.97);
    background: var(--bg-tertiary);
  }
</style>