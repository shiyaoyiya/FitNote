<!--
 * ============================================================
 * 页面：模板中心（训练模板管理页）
 * 路由：/subpkg-template/templateManager/templateManager
 *       入口：首页"训练模板"卡片 navigateTo 进入（index.vue goToTemplateManager）
 * 职责：模板总入口，顶部双 Tab 切换「本地模板」与「模板广场」；
 *       管理本地训练模板列表（增删改、跳转模板详情编辑）、
 *       模板导入/导出（JSON 文件）、以及左右滑动手势切 Tab。
 * 数据流：本地模板全部来自 Pinia templateStore（storage 键 fitness_templates），
 *        onLoad/onShow 时 templateStore.load() 从本地 storage 读入；
 *        模板广场数据由子组件 TemplateSquareTab 自行请求后端（此处不直接交互）；
 *        导入时由 TemplateImportExport 解析 JSON 后回调 handleImport，
 *        逐模板按同名策略覆盖/跳过，最终 templateStore.save() 写回本地 storage。
 * ============================================================
 -->
<template>
  <view class="container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }"
    @touchstart="onPageTouchStart" @touchmove="onPageTouchMove" @touchend="onPageTouchEnd">
    <!-- 顶部 Tab 栏 + 高亮框 -->
    <view class="tab-bar" :class="{ 'no-transition': swipeNoTransition }">
      <view
        v-for="(t, i) in tabs"
        :key="t.key"
        class="tab-item"
        :class="{ active: activeTab === t.key }"
        @click="switchTab(t.key, true)"
      >
        <text class="tab-label">{{ t.label }}</text>
      </view>
      <view
        class="tab-highlight"
        :style="tabHighlightStyle"
      ></view>
    </view>

    <!-- Tab 内容 — 用 display 控制可见性，避免 v-if 导致组件销毁/重建引发视图层崩溃 -->
    <view class="tab-content" :style="{ display: activeTab === 'local' ? 'flex' : 'none' }">
      <LocalTemplates
        @open-import-export="showImportExport = true"
        @slide-touch-start="onSlideTouchStart"
        @slide-touch-end="onSlideTouchEnd"
      />
    </view>

    <view class="tab-content" :style="{ display: activeTab === 'square' ? 'flex' : 'none' }">
      <TemplateSquareTab v-if="squareMounted" ref="squareTab" />
    </view>

    <!-- 导入/导出弹窗 -->
    <TemplateImportExport
      :visible="showImportExport"
      :templates="localTemplates"
      @close="showImportExport = false"
      @import="handleImport"
    />
  </view>
</template>

<script>
import { useDaySettingsStore } from '@/stores/daySettings.js'
import { useTemplateStore } from '@/stores/template.js'
import LocalTemplates from './components/LocalTemplates.vue'
import TemplateSquareTab from './components/TemplateSquareTab.vue'
import TemplateImportExport from './components/TemplateImportExport.vue'

export default {
  components: {
    LocalTemplates,
    TemplateSquareTab,
    TemplateImportExport
  },
  data() {
    return {
      daySettingsStore: useDaySettingsStore(),
      templateStore: useTemplateStore(),
      // 当前激活 Tab：local=本地模板 / square=模板广场
      activeTab: 'local',
      // 模板广场 Tab 是否已挂载：懒加载，首次切到广场才渲染，避免一进页面就请求后端
      squareMounted: false,
      // 导入/导出弹窗显隐
      showImportExport: false,
      tabs: [
        { key: 'local', label: '📁 本地模板' },
        { key: 'square', label: '🏪 模板广场' },
      ],
      // —— 左右滑动切 Tab 的手势追踪状态（见 onPageTouchStart/Move/End）——
      swipeStartX: 0,       // 手势起点 X
      swipeStartY: 0,       // 手势起点 Y（用于区分横滑/竖滑）
      swipeStartTime: 0,    // 手势起点时间（用于计算滑动速度）
      swipeDeltaX: 0,       // 当前实时横向位移（驱动高亮框跟手移动）
      swipeViewWidth: 0,    // Tab 栏容器宽度（用于位移比例换算）
      swipeNoTransition: false, // 手势过程中关闭高亮框过渡动画，避免跟手延迟
      swipeIsTracking: false, // 是否正在追踪本次手势
      blockSwipe: false,    // 卡片内部正在侧滑删除时，禁止页面切 Tab
      tabRects: [],         // 各 Tab 项的 left/width 实测值（measureTabRects 测量）
      tabRectsMeasured: false,
    }
  },
  computed: {
    // 当前激活 Tab 在 tabs 数组中的下标
    activeIndex() {
      return this.tabs.findIndex(t => t.key === this.activeTab)
    },
    // 传给导入/导出弹窗的本地模板列表（直接读 store，与 LocalTemplates 子组件同源）
    localTemplates() {
      return this.templateStore.templates || []
    },
    // 顶部高亮框的实时样式：根据当前 Tab 位置 + 手势位移做插值，
    // 实现手指滑动时高亮框在两个 Tab 之间平滑跟手移动的效果
    tabHighlightStyle() {
      if (!this.tabRectsMeasured || this.tabRects.length === 0) return { opacity: 0 }
      const curIdx = this.activeIndex
      if (curIdx < 0) return { opacity: 0 }
      const cur = this.tabRects[curIdx]
      if (!cur) return { opacity: 0 }
      let left = cur.left
      let width = cur.width
      if (this.swipeDeltaX !== 0 && this.swipeViewWidth > 0) {
        const dir = this.swipeDeltaX > 0 ? -1 : 1
        const nextIdx = curIdx + dir
        if (nextIdx >= 0 && nextIdx < this.tabRects.length) {
          const next = this.tabRects[nextIdx]
          const progress = Math.min(Math.abs(this.swipeDeltaX) / (this.swipeViewWidth * 0.3), 1)
          left = cur.left + (next.left - cur.left) * progress
          width = cur.width + (next.width - cur.width) * progress
        } else {
          left = cur.left + this.swipeDeltaX * 0.2
        }
      }
      return {
        transform: `translateX(${left}px)`,
        width: `${width}px`,
        opacity: 1,
      }
    },
  },
  // 页面首次加载：读主题设置、读本地模板、测量 Tab 栏位置（高亮框定位依赖）
  onLoad() {
    this.daySettingsStore.load()
    this.templateStore.load()
    this.measureTabRects()
  },
  // 每次显示本页都重新加载模板：从模板详情页增删动作返回后，列表数量要刷新
  onShow() {
    // 每次回到模板中心都重新读取模板数据，
    // 确保从详情页增删动作返回后列表数量是最新的
    this.templateStore.load()
    this.measureTabRects()
  },
  methods: {
    // 实测每个 Tab 项的位置/宽度（相对于 Tab 栏容器），供高亮框定位与手势插值使用；
    // 用 setTimeout 等 DOM 渲染稳定后再 query
    measureTabRects() {
      this.$nextTick(() => {
        setTimeout(() => {
          const query = uni.createSelectorQuery().in(this)
          query.select('.tab-bar').boundingClientRect()
          query.selectAll('.tab-item').boundingClientRect()
          query.exec(res => {
            const container = res && res[0]
            const items = res && res[1]
            if (container && items && items.length > 0) {
              this.tabRects = items.map(it => ({
                left: it.left - container.left,
                width: it.width,
              }))
              this.tabRectsMeasured = true
              this.swipeViewWidth = container.width
            }
          })
        }, 50)
      })
    },

    // —— 子组件 LocalTemplates 卡片侧滑删除时，通知父级屏蔽页面切 Tab 手势 ——
    onSlideTouchStart() {
      this.blockSwipe = true
    },
    onSlideTouchEnd() {
      this.blockSwipe = false
    },

    // 页面级触摸开始：记录手势起点，开始追踪横向滑动
    onPageTouchStart(e) {
      if (e.touches.length !== 1) return
      // 卡片正在滑动/拖拽时，禁止页面切换手势
      if (this.blockSwipe) return
      this.swipeStartX = e.touches[0].pageX
      this.swipeStartY = e.touches[0].pageY
      this.swipeStartTime = Date.now()
      this.swipeDeltaX = 0
      this.swipeNoTransition = true
      this.swipeIsTracking = true
      if (!this.tabRectsMeasured) this.measureTabRects()
    },

    // 页面级触摸移动：仅当横向位移明显大于纵向位移（阈值 1.9 倍）才判定为横滑切 Tab，
    // 否则视为列表纵向滚动，不拦截
    onPageTouchMove(e) {
      if (!this.swipeIsTracking || e.touches.length !== 1) return
      if (this.blockSwipe) return
      const dx = e.touches[0].pageX - this.swipeStartX
      const dy = e.touches[0].pageY - this.swipeStartY
      const absDx = Math.abs(dx)
      const absDy = Math.abs(dy)
      if (absDx <= absDy * 1.9) return
      this.swipeDeltaX = dx
      if (e.cancelable) e.preventDefault()
    },

    // 页面级触摸结束：根据位移距离 + 滑动速度判定是否翻到相邻 Tab；
    // 不满足阈值则回弹（swipeDeltaX 清零，高亮框归位）
    onPageTouchEnd(e) {
      if (!this.swipeIsTracking) return
      this.swipeIsTracking = false
      this.swipeNoTransition = false
      if (this.blockSwipe) {
        this.swipeDeltaX = 0
        return
      }
      const dx = this.swipeDeltaX
      const absDx = Math.abs(dx)
      const dt = Date.now() - this.swipeStartTime
      const distThreshold = this.swipeViewWidth * 0.15
      const speedThreshold = 0.3
      if (absDx < distThreshold && dt > 0 && absDx / dt < speedThreshold) {
        this.swipeDeltaX = 0
        return
      }
      const dir = dx > 0 ? -1 : 1
      const nextIdx = this.activeIndex + dir
      if (nextIdx < 0 || nextIdx >= this.tabs.length) {
        this.swipeDeltaX = 0
        return
      }
      this.swipeDeltaX = 0
      uni.vibrateShort()
      this.switchTab(this.tabs[nextIdx].key, false)
      this.measureTabRects()
    },

    // 切 Tab：点击 Tab 项或手势触发都会走这里；首次切到模板广场时才挂载其子组件（懒加载）
    switchTab(key, fromClick) {
      if (fromClick) {
        uni.vibrateShort()
      }
      this.activeTab = key
      if (key === 'square' && !this.squareMounted) {
        this.squareMounted = true
      }
      this.measureTabRects()
    },

    // 导入模板回调：来自 TemplateImportExport 弹窗解析出的模板数组；
    // 逐模板按名称查重，同名弹框让用户选「覆盖」或「跳过」，新模板则生成唯一 id 后追加；
    // 最后统一 templateStore.save() 写入本地 storage（fitness_templates 键）
    async handleImport(importedTemplates) {
      if (!Array.isArray(importedTemplates) || importedTemplates.length === 0) {
        uni.showToast({ title: '没有可导入的模板', icon: 'none' })
        return
      }

      this.templateStore.load()
      let added = 0
      let skipped = 0

      for (const tpl of importedTemplates) {
        if (!tpl || !tpl.name) continue
        const name = String(tpl.name).trim()
        if (!name) continue

        const existing = this.templateStore.templates.find(t => t && t.name === name)
        if (existing) {
          // 同名模板已存在，询问用户覆盖或跳过
          const choice = await new Promise((resolve) => {
            uni.showModal({
              title: '模板已存在',
              content: `模板「${name}」已存在，是否覆盖？`,
              confirmText: '覆盖',
              cancelText: '跳过',
              success: (res) => resolve(res.confirm ? 'overwrite' : 'skip')
            })
          })
          if (choice === 'overwrite') {
            Object.assign(existing, {
              actions: Array.isArray(tpl.actions) ? tpl.actions : [],
              actionSets: tpl.actionSets || {},
              color: tpl.color || '',
              customColors: tpl.customColors || []
            })
            added++
          } else {
            skipped++
          }
        } else {
          this.templateStore.templates.push({
            id: String(Date.now()) + Math.random().toString(36).slice(2),
            name,
            actions: Array.isArray(tpl.actions) ? tpl.actions : [],
            actionSets: tpl.actionSets || {},
            color: tpl.color || '',
            customColors: tpl.customColors || []
          })
          added++
        }
      }

      this.templateStore.save()
      const msg = skipped > 0
        ? `导入完成：新增/覆盖 ${added} 个，跳过 ${skipped} 个`
        : `成功导入 ${added} 个模板`
      uni.showToast({ title: msg, icon: added > 0 ? 'success' : 'none' })
    },
  },
}
</script>

<style scoped>
.container {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background-color: var(--bg-primary);
  padding: 20px;
  box-sizing: border-box;
  overflow-y: auto;
}

.tab-bar {
  position: relative;
  display: flex;
  background: var(--bg-secondary);
  border-radius: 12px;
  padding: 4px;
  margin-bottom: 20px;
}

.tab-item {
  position: relative;
  z-index: 1;
  flex: 1;
  text-align: center;
  padding: 10px 0;
  border-radius: 8px;
  color: var(--text-muted);
  font-size: 14px;
  transition: color 0.28s cubic-bezier(0.22, 0.61, 0.36, 1);
  font-weight: 500;
}

.tab-item.active {
  color: #ffffff !important;
}

.tab-item:active {
  transform: scale(0.97);
}

.tab-highlight {
  position: absolute;
  top: 4px;
  left: 0;
  height: calc(100% - 8px);
  background: var(--primary);
  border-radius: 8px;
  z-index: 0;
  transition: transform 0.32s cubic-bezier(0.22, 0.61, 0.36, 1), width 0.32s cubic-bezier(0.22, 0.61, 0.36, 1);
  will-change: transform;
}

.tab-bar.no-transition .tab-highlight {
  transition: none;
}

.tab-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
}
</style>
