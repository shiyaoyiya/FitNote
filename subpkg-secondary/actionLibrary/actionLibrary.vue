<!--
 * ============================================================
 * 页面：动作库（按身体部位/子部位浏览与维护动作）
 * 路由：/subpkg-secondary/actionLibrary/actionLibrary
 *       入口：训练记录页/模板选择等处 navigateTo 进入
 * 职责：按部位 Tab + 子部位分组展示全部动作；支持动作搜索、新建/编辑/
 *       删除动作（侧滑删除）、单侧/自重模式标记、按名称智能推荐部位；
 *       并可在此弹窗内维护身体部位分类与子分类。
 * 数据流：动作与分类全部来自本地 Pinia store —— useActionStore()
 *        （底层读写本地 storage 键 fitness_actions / fitness_categories），
 *        created/onShow 时 store.load() 拉取；页面本身不直接调后端接口。
 *        动作历史入口跳 actionHistory 页；折叠态存本地键 actionCategoryCollapsed。
 * ============================================================
 -->
<template>
  <view class="container"
    :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode, 'liquid-glass': daySettingsStore.liquidGlassEnabled }"
    @touchstart="onPageTouchStart" @touchmove="onPageTouchMove" @touchend="onPageTouchEnd">
    <!-- 顶部搜索栏：按动作名模糊搜索，右侧齿轮按钮打开分类管理弹窗 -->
    <view class="search-bar">
      <view class="search-inner glass-base">
        <text class="search-icon">🔍</text>
        <input v-model="searchQuery" placeholder="搜索动作名称..." class="search-input" @input="onSearchInput" />
        <text v-if="searchQuery" class="search-clear" @click="clearSearch">×</text>
      </view>
      <view class="manage-cat-btn glass-base" @click="openCategoryManager">
        <text class="manage-cat-icon">⚙</text>
      </view>
    </view>

    <!-- 部位 Tab 栏：「全部」+ 自定义部位，蓝色高亮块随手势/点击跟手迁移 -->
    <view class="category-tabs" :class="{ 'no-transition': swipeNoTransition }" :style="categoryTabsStyle">
      <view class="category-highlight" :style="categoryHighlightStyle"></view>
      <view class="category-scroll" @touchmove.stop>
        <view v-for="cat in allCategories" :key="cat.id" class="category-tab"
          :class="{ active: activeCategory === cat.id }" @click="onTabClick(cat.id)">
          <text class="category-name">{{ cat.name }}</text>
          <text class="category-count">{{ categoryCounts[cat.id] || 0 }}</text>
        </view>
      </view>
    </view>

    <!-- 动作列表：按部位分组 → 子部位分组 → 动作卡片；左滑卡片露出删除按钮 -->
    <scroll-view class="action-list" scroll-y="true" show-scrollbar="false">
      <view class="action-list-content" :class="contentAnimClass" :key="activeCategory + '__' + searchQuery">
        <view v-if="hasResults">
          <view v-for="group in groupedActions" :key="group.categoryId" class="category-section">
            <view v-if="activeCategory === 'all'" class="section-header" @click="toggleCollapse(group.categoryId)">
              <view class="section-header-left">
                <text class="collapse-arrow" :class="{ collapsed: isCollapsed(group.categoryId) }">▾</text>
                <text class="section-title">{{ group.categoryName }}</text>
                <text class="section-count">{{ group.totalCount }}个动作</text>
              </view>
              <view class="section-header-right" @click.stop="openAddPopupForCategory(group.categoryId)">
                <text class="add-inline-btn">+</text>
              </view>
            </view>
            <view class="action-grid-wrapper"
              :class="{ collapsed: activeCategory === 'all' && isCollapsed(group.categoryId) }"
              :style="activeCategory !== 'all' ? 'max-height: none; opacity: 1; overflow-y: auto;' : ''">
              <block v-for="sub in group.subGroups" :key="sub.subcategoryId">
                <view class="subcategory-header">
                  <text class="subcategory-indicator"></text>
                  <text class="subcategory-title">{{ sub.subcategoryName }}</text>
                  <text class="subcategory-count">{{ sub.actions.length }}个动作</text>
                </view>
                <view class="action-grid">
                  <view v-for="act in sub.actions" :key="act.id" class="slide-wrapper">
                    <view class="delete-btn-container" :style="{ opacity: (slideOffset[act.id] || 0) < 0 ? 1 : 0, pointerEvents: (slideOffset[act.id] || 0) < 0 ? 'auto' : 'none' }">
                      <view class="delete-btn" @click.stop="handleDelete(act)">删除</view>
                    </view>
                    <view class="action-card"
                      :style="{ transform: 'translateX(' + ((slideOffset[act.id] !== undefined ? slideOffset[act.id] : 0)) + 'px)' }"
                      @touchstart.stop="onTouchStart($event, act.id)" @touchmove.stop="onTouchMove($event, act.id)"
                      @touchend.stop="onTouchEnd($event, act.id)">
                      <view class="action-info" @click.stop="openEditPopup(act)">
                        <text class="action-name">{{ act.name }}</text>
                        <view class="action-category-tags">
                          <view v-for="catId in act.categories" :key="catId"
                            class="action-category-tag" @click.stop="onTabClick(catId)">{{ getCategoryNameById(catId) }}</view>
                        </view>
                      </view>
                      <view class="action-history-area" @click.stop="goToHistory(act)">
                        <text class="arrow-icon">›</text>
                      </view>
                    </view>
                  </view>
                </view>
              </block>
            </view>
          </view>
        </view>

        <!-- 空态：搜索无结果时支持一键按搜索词快速新建动作 -->
        <view v-else class="empty-state">
          <view class="empty-icon">💪</view>
          <text class="empty-text" v-if="searchQuery">未找到包含"{{ searchQuery }}"的动作</text>
          <text class="empty-text" v-else>动作库暂无内容</text>
          <text class="empty-hint" v-if="searchQuery">是否添加该动作？</text>
          <text class="empty-hint" v-else>点击下方按钮添加第一个动作</text>
          <view class="btn-add-from-empty" @click="quickAddFromSearch" v-if="searchQuery">
            添加"{{ searchQuery }}"
          </view>
        </view>

        <view class="list-bottom-space"></view>
      </view>
    </scroll-view>

    <!-- 底部固定栏：新建动作主按钮 -->
    <view class="bottom-bar" :style="bottomBarStyle">
      <view class="btn-add-action glass-panel" @click="openAddPopup">
        <text class="btn-add-icon">+</text>
        <text class="btn-add-label">新建动作</text>
      </view>
    </view>

    <!-- 新建/编辑动作弹窗：名称、多选部位、单侧与自重开关、选中部位的细分部位选择；新增时按名称自动推荐部位 -->
    <view v-if="showAddPopup" class="popup-overlay" @click.self="closeAddPopup">
      <view class="overlay-bg" @click="closeAddPopup"></view>
      <view class="popup-panel slide-up" @click.stop>
        <view class="panel-header">
          <text class="panel-title">{{ isEditing ? '编辑动作' : '新建动作' }}</text>
          <text class="close-btn" @click="closeAddPopup">×</text>
        </view>
        <view class="panel-body">
          <view class="form-group">
            <text class="form-label">动作名称</text>
            <input v-model="formName" placeholder="输入动作名称" class="form-input" maxlength="20" />
          </view>
          <view class="form-group">
            <text class="form-label">身体部位（可多选）</text>
            <view class="category-selector">
              <view v-for="cat in categoryOptions" :key="cat.id" class="category-option"
                :class="{ selected: formCategories.includes(cat.id) }" @click="toggleFormCategory(cat.id)">
                <text class="category-option-check">{{ formCategories.includes(cat.id) ? '✓' : '' }}</text>
                <text>{{ cat.name }}</text>
              </view>
            </view>
          </view>
          <view class="form-group">
            <view class="checkbox-row" @click="formIsUnilateral = !formIsUnilateral">
              <view class="checkbox-box" :class="{ checked: formIsUnilateral }">
                <text class="checkbox-check" v-if="formIsUnilateral">✓</text>
              </view>
              <view class="checkbox-content">
                <text class="checkbox-label">单侧动作</text>
                <text class="checkbox-hint">（如哑铃单臂弯举，容量自动×2）</text>
              </view>
            </view>
          </view>
          <view class="form-group">
            <view class="checkbox-row" @click="formBodyweightMode = !formBodyweightMode">
              <view class="checkbox-box" :class="{ checked: formBodyweightMode }">
                <text class="checkbox-check" v-if="formBodyweightMode">✓</text>
              </view>
              <view class="checkbox-content">
                <text class="checkbox-label">自重模式</text>
                <text class="checkbox-hint">（如引体向上/双杠臂屈伸，可记录辅助/负重）</text>
              </view>
            </view>
          </view>
          <view class="form-group" v-for="cat in categoryOptions" :key="'sub_'+cat.id">
            <view v-if="formCategories.includes(cat.id) && getSubcategories(cat.id).length > 0"
              class="subcategory-section-form">
              <text class="form-label subcategory-form-label">{{ cat.name }} - 细分部位</text>
              <view class="subcategory-selector">
                <view v-for="sub in getSubcategories(cat.id)" :key="sub.id" class="subcategory-option"
                  :class="{ selected: isSubcategorySelected(cat.id, sub.id) }"
                  @click="toggleSubcategory(cat.id, sub.id)">
                  <text>{{ sub.name }}</text>
                </view>
              </view>
            </view>
          </view>
          <view class="auto-detect-hint" v-if="!isEditing && detectedCategory">
            自动检测：<text class="detected-cat-tag">{{ detectedCategoryName }}</text>
            <text class="use-detected-btn" @click="useDetectedCategory">使用</text>
          </view>
        </view>
        <view class="panel-footer btn-row">
          <text class="btn-return" @click="closeAddPopup">取消</text>
          <text :class="['btn-confirm', 'glass-btn', { 'glass-btn-enabled': canConfirm && daySettingsStore.liquidGlassEnabled, 'is-enabled': canConfirm }]" @click="confirmAction" :style="{ opacity: canConfirm ? 1 : 0.5 }">{{ isEditing ? '保存' : '添加' }}</text>
        </view>
      </view>
    </view>

    <!-- 分类管理弹窗：部位重命名/删除（删除时其下动作可迁移到其他部位）、子分类增删改 -->
    <view v-if="showCategoryManager" class="popup-overlay" @click.self="closeCategoryManager">
      <view class="overlay-bg" @click="closeCategoryManager"></view>
      <view class="popup-panel slide-up" @click.stop>
        <view class="panel-header">
          <text class="panel-title">管理分类</text>
          <text class="close-btn" @click="closeCategoryManager">×</text>
        </view>
        <scroll-view class="cat-manager-body" scroll-y="true" show-scrollbar="false">
          <view class="panel-body cat-manager-inner">
          <view v-for="cat in categoryOptions" :key="cat.id" class="cat-manage-card">
            <view class="cat-manage-header">
              <input class="cat-name-input" :value="cat.name"
                @blur="onCategoryRename(cat.id, $event)" maxlength="10" />
              <text class="cat-delete-btn" @click="confirmDeleteCategory(cat)">删除</text>
            </view>
            <view class="cat-subs-list">
              <view v-for="sub in cat.subcategories" :key="sub.id" class="cat-sub-chip"
                @click="onSubChipClick(cat.id, sub.id)">
                <input v-if="editingSub && editingSub.catId === cat.id && editingSub.subId === sub.id"
                  class="cat-sub-edit-input" :value="sub.name"
                  @blur="onSubRename(cat.id, sub.id, $event)"
                  @click.stop maxlength="10" :focus="true" />
                <text v-else class="cat-sub-name">{{ sub.name }}</text>
                <text class="cat-sub-remove" @click.stop="handleRemoveSubcategory(cat.id, sub.id)">×</text>
              </view>
              <view v-if="cat.subcategories.length === 0" class="cat-subs-empty">无子分类</view>
            </view>
            <view class="cat-add-sub-row">
              <input class="cat-add-sub-input" :value="newSubNames[cat.id] || ''"
                @input="onSubNameInput(cat.id, $event)" placeholder="添加子分类" maxlength="10" />
              <text class="cat-add-sub-btn" @click="handleAddSubcategory(cat.id)">+</text>
            </view>
          </view>
          <view class="cat-add-new-section">
            <input class="cat-add-new-input" :value="newCategoryName"
              @input="onNewCategoryInput" placeholder="新分类名称" maxlength="10" />
            <text class="cat-add-new-btn" @click="handleAddCategory">新增分类</text>
          </view>
          <view class="list-bottom-space"></view>
          </view>
        </scroll-view>
        <view class="panel-footer btn-row">
          <text class="btn-confirm is-enabled" @click="closeCategoryManager">完成</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
  import {
    useActionStore
  } from '@/stores/action.js'
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js'

  export default {
    data() {
      return {
        // —— 列表筛选与展示态 ——
        searchQuery: '',            // 搜索关键词（按动作名模糊匹配）
        activeCategory: 'all',      // 当前选中部位 Tab，'all' 表示全部
        collapsedCategories: this.getSavedCollapsedState(), // 「全部」视图下被折叠的部位分组
        // —— 新建/编辑动作弹窗态 ——
        showAddPopup: false,
        isEditing: false,           // true=编辑已有动作，false=新建
        editingActionId: null,
        formName: '',
        formCategories: [],         // 表单选中的部位 id 列表（可多选）
        formSubcategories: {},      // 表单中每个部位下选中的子部位 { catId: [subId] }
        formIsUnilateral: false,    // 单侧动作：训练记录页容量自动×2
        formBodyweightMode: false,  // 自重模式：可记录辅助/负重重量
        // —— 单张动作卡片的侧滑删除手势 ——
        slideOffset: {},            // 每张卡片的横向位移 { actId: px }
        startX: 0,
        startY: 0,
        startTime: 0,
        isClick: false,
        // —— 整页左右滑动切换部位 Tab 的手势 ——
        swipeStartX: 0,
        swipeStartY: 0,
        swipeStartTime: 0,
        swipeDeltaX: 0,
        swipeViewWidth: 0,
        swipeIsTracking: false,
        swipeNoTransition: false,
        tabRects: [],               // 每个部位 Tab 的实测 left/width（用于高亮块跟手）
        tabRectsMeasured: false,
        tabRepaint: false,          // 首帧后置 true，触发 translateZ 重绘规避 backdrop-filter 不绘制
        contentAnimClass: '',       // 切换部位时的进出场动效类名
        // —— 分类管理弹窗态 ——
        showCategoryManager: false,
        newCategoryName: '',
        newSubNames: {},
        editingSub: null,
      }
    },

    computed: {
      // Tab 栏数据源：固定「全部」+ store 中的自定义部位
      allCategories() {
        return [{
            id: 'all',
            name: '全部'
          },
          ...this.actStore.categories,
        ]
      },
      categoryOptions() {
        return this.actStore.categories
      },
      // 按已输入动作名智能匹配部位（基于内置名称关键词表），用于新增时推荐部位
      detectedCategory() {
        if (this.isEditing || !this.formName.trim()) return null
        return this.actStore.detectCategoryByName(this.formName.trim())
      },
      detectedCategoryName() {
        if (!this.detectedCategory) return ''
        const cat = this.actStore.categories.find(c => c.id === this.detectedCategory)
        return cat ? cat.name : '腹部'
      },
      // 第一层过滤：先按部位 Tab、再按搜索词筛选出动作列表
      filteredActions() {
        let list = this.actStore.actions
        if (this.activeCategory !== 'all') {
          list = list.filter(a => a.categories.includes(this.activeCategory))
        }
        if (this.searchQuery && this.searchQuery.trim()) {
          const q = this.searchQuery.trim().toLowerCase()
          list = list.filter(a => a.name.toLowerCase().includes(q))
        }
        return list
      },
      // 第二层分组：把过滤后的动作按「部位 → 子部位」两级聚合；
      // 未指定子部位的动作归入「通用」组，并按子部位定义顺序排序
      groupedActions() {
        const groups = []
        const catMap = {}
        const allSubcategories = this.actStore.getAllSubcategories()

        this.actStore.categories.forEach(c => {
          catMap[c.id] = {
            categoryId: c.id,
            categoryName: c.name,
            totalCount: 0,
            subGroups: [],
          }
        })

        const uncategorizedSubId = '__uncategorized__'

        this.filteredActions.forEach(act => {
          const catsToProcess = this.activeCategory !== 'all' ? [this.activeCategory] : act.categories
          catsToProcess.forEach(catId => {
            if (!catMap[catId]) return
            const group = catMap[catId]
            const assignedSubs = act.subcategories?.[catId] || []
            const subsList = allSubcategories[catId] || []

            if (assignedSubs.length > 0) {
              assignedSubs.forEach(subId => {
                const subDef = subsList.find(s => s.id === subId)
                const subName = subDef ? subDef.name : subId
                let subGroup = group.subGroups.find(sg => sg.subcategoryId === subId)
                if (!subGroup) {
                  subGroup = {
                    subcategoryId: subId,
                    subcategoryName: subName,
                    actions: [],
                  }
                  group.subGroups.push(subGroup)
                }
                if (!subGroup.actions.find(a => a.id === act.id)) {
                  subGroup.actions.push(act)
                  group.totalCount++
                }
              })
            } else {
              let subGroup = group.subGroups.find(sg => sg.subcategoryId === uncategorizedSubId)
              if (!subGroup) {
                subGroup = {
                  subcategoryId: uncategorizedSubId,
                  subcategoryName: '通用',
                  actions: [],
                }
                group.subGroups.push(subGroup)
              }
              subGroup.actions.push(act)
              group.totalCount++
            }
          })
        })

        this.actStore.categories.forEach(c => {
          if (catMap[c.id] && catMap[c.id].totalCount > 0) {
            const subs = allSubcategories[c.id] || []
            catMap[c.id].subGroups.sort((a, b) => {
              if (a.subcategoryId === uncategorizedSubId) return 1
              if (b.subcategoryId === uncategorizedSubId) return -1
              const idxA = subs.findIndex(s => s.id === a.subcategoryId)
              const idxB = subs.findIndex(s => s.id === b.subcategoryId)
              return idxA - idxB
            })
            groups.push(catMap[c.id])
          }
        })
        return groups
      },
      // 每个部位 Tab 上的动作计数（一个动作属多部位则各部位都计数）
      categoryCounts() {
        const counts = {
          all: 0
        }
        this.actStore.categories.forEach(c => {
          counts[c.id] = 0
        })
        this.actStore.actions.forEach(a => {
          counts.all++
          a.categories.forEach(catId => {
            if (counts[catId] !== undefined) counts[catId]++
          })
        })
        return counts
      },
      hasResults() {
        return this.filteredActions.length > 0
      },
      // 分类高光跟手样式：滑动时在当前 tab 与目标 tab 之间插值
      categoryHighlightStyle() {
        if (!this.tabRectsMeasured || this.tabRects.length === 0) return { opacity: 0 }
        const curIdx = this.allCategories.findIndex(c => c.id === this.activeCategory)
        if (curIdx < 0) return { opacity: 0 }
        const cur = this.tabRects[curIdx]
        if (!cur) return { opacity: 0 }
        let left = cur.left
        let width = cur.width
        if (this.swipeDeltaX !== 0 && this.swipeViewWidth > 0) {
          // 方向：右滑(dx>0) → 上一个；左滑(dx<0) → 下一个
          const dir = this.swipeDeltaX > 0 ? -1 : 1
          const nextIdx = curIdx + dir
          if (nextIdx >= 0 && nextIdx < this.tabRects.length) {
            const next = this.tabRects[nextIdx]
            // 进度：滑动达到视图宽度 30% 即完成高光迁移
            const progress = Math.min(Math.abs(this.swipeDeltaX) / (this.swipeViewWidth * 0.3), 1)
            left = cur.left + (next.left - cur.left) * progress
            width = cur.width + (next.width - cur.width) * progress
          } else {
            // 边界阻尼
            left = cur.left + this.swipeDeltaX * 0.2
          }
        }
        return {
          transform: `translateX(${left}px)`,
          width: `${width}px`,
          opacity: 1,
        }
      },
      // 弹窗确认按钮可点条件：名称非空 且 至少选了一个部位
      canConfirm() {
        return this.formName.trim().length > 0 && this.formCategories.length > 0
      },
      // 首帧后置 translateZ 触发重绘，确保微信小程序 backdrop-filter 首帧正常绘制
      categoryTabsStyle() {
        return this.tabRepaint ? 'transform: translateZ(0);' : ''
      },
      bottomBarStyle() {
        return this.tabRepaint ? 'transform: translateZ(0);' : ''
      },
    },

    // 实例创建：注入动作 store 与主题设置 store，并从本地 storage 加载动作/分类数据
    created() {
      this.actStore = useActionStore()
      this.daySettingsStore = useDaySettingsStore()
      this.actStore.load()
      this.daySettingsStore.load()
    },

    // 每次页面显示时：二次进入要重新 load（别处可能改过动作），并恢复折叠态、重测 Tab 位置
    onShow() {
      // 首次进入已在 created 中完成加载，避免首帧前重复替换 store 数据
      if (this._hasShown) {
        this.actStore.load();
      }
      this._hasShown = true;
      this.collapsedCategories = this.getSavedCollapsedState();
      this.measureTabRects();
    },

    // 页面首帧渲染完成后：重测 Tab 位置，并延时触发一次重绘
    onReady() {
      this.measureTabRects();
      // 首帧渲染完成后强制触发一次重绘，规避微信小程序 backdrop-filter 首帧不绘制
      setTimeout(() => {
        this.tabRepaint = true
      }, 120)
    },

    methods: {
      // ============ 侧滑手势（整页左右滑切换部位 Tab） ============
      // 用 selectorQuery 实测每个 Tab 的 left/width，供高亮块与跟手动画使用
      measureTabRects() {
        this.$nextTick(() => {
          const query = uni.createSelectorQuery().in(this)
          query.select('.category-scroll').boundingClientRect()
          query.selectAll('.category-tab').boundingClientRect()
          query.exec(res => {
            const container = res && res[0]
            const items = res && res[1]
            if (container && items && items.length > 0) {
              this.tabRects = items.map(it => ({
                left: it.left - container.left,
                width: it.width,
              }))
              this.tabRectsMeasured = true
            }
          })
        })
      },

      // 记录横滑起点坐标，并测量列表可视宽度（用于位移阈值换算）
      onPageTouchStart(e) {
        if (this.showAddPopup) return
        if (e.touches.length !== 1) return
        this.swipeStartX = e.touches[0].pageX
        this.swipeStartY = e.touches[0].pageY
        this.swipeStartTime = Date.now()
        this.swipeDeltaX = 0
        this.swipeNoTransition = true
        this.swipeIsTracking = true
        if (!this.tabRectsMeasured) this.measureTabRects()
        uni.createSelectorQuery().in(this).select('.action-list').boundingClientRect(rect => {
          if (rect) this.swipeViewWidth = rect.width
        }).exec()
      },

      // 移动中：仅当横向位移明显大于纵向时才判定为横滑，更新跟手位移 swipeDeltaX
      onPageTouchMove(e) {
        if (!this.swipeIsTracking || e.touches.length !== 1) return
        const dx = e.touches[0].pageX - this.swipeStartX
        const dy = e.touches[0].pageY - this.swipeStartY
        const absDx = Math.abs(dx)
        const absDy = Math.abs(dy)
        if (absDx <= absDy * 1.9) return
        this.swipeDeltaX = dx
        if (e.cancelable) e.preventDefault()
      },

      // 松手：位移达阈值（视图宽15%）或速度够快即切换到上/下一个部位 Tab，并振动反馈
      onPageTouchEnd() {
        if (!this.swipeIsTracking) return
        this.swipeIsTracking = false
        this.swipeNoTransition = false
        const dx = this.swipeDeltaX
        const absDx = Math.abs(dx)
        const dt = Date.now() - this.swipeStartTime
        const distThreshold = this.swipeViewWidth * 0.15
        const speedThreshold = 0.3
        if (absDx < distThreshold && dt > 0 && absDx / dt < speedThreshold) {
          this.swipeDeltaX = 0
          this.measureTabRects()
          return
        }
        // 方向：右滑 → 上一个；左滑 → 下一个
        const dir = dx > 0 ? -1 : 1
        const curIdx = this.allCategories.findIndex(c => c.id === this.activeCategory)
        const nextIdx = curIdx + dir
        if (nextIdx < 0 || nextIdx >= this.allCategories.length) {
          this.swipeDeltaX = 0
          this.measureTabRects()
          return
        }
        this.swipeDeltaX = 0
        uni.vibrateShort()
        const targetCat = this.allCategories[nextIdx]
        // 方向动效：左滑(dir=1) → 内容从右侧淡入；右滑(dir=-1) → 从左侧淡入
        this.contentAnimClass = dir > 0 ? 'anim-right-in' : 'anim-left-in'
        this.activeCategory = targetCat.id
        this.measureTabRects()
        setTimeout(() => { this.contentAnimClass = '' }, 360)
      },

      // 点击部位 Tab 切换：按新旧 Tab 下标方向决定内容进场方向
      onTabClick(catId) {
        if (this.activeCategory === catId) return
        uni.vibrateShort()
        this.swipeNoTransition = false
        const oldIdx = this.allCategories.findIndex(c => c.id === this.activeCategory)
        const newIdx = this.allCategories.findIndex(c => c.id === catId)
        this.contentAnimClass = newIdx > oldIdx ? 'anim-right-in' : 'anim-left-in'
        this.activeCategory = catId
        this.measureTabRects()
        setTimeout(() => { this.contentAnimClass = '' }, 360)
      },

      getCategoryNameById(catId) {
        const cat = this.actStore.categories.find(c => c.id === catId)
        return cat ? cat.name : catId
      },
      getSubcategories(categoryId) {
        return this.actStore.getSubcategories(categoryId)
      },
      isCollapsed(categoryId) {
        return this.collapsedCategories.includes(categoryId)
      },
      // 从本地 storage 读取部位分组折叠状态（键 actionCategoryCollapsed）
      getSavedCollapsedState() {
        try {
          const saved = uni.getStorageSync('actionCategoryCollapsed');
          return saved ? JSON.parse(saved) : [];
        } catch (e) {
          console.error('读取折叠状态失败:', e);
          return [];
        }
      },
      saveCollapsedState() {
        try {
          uni.setStorageSync('actionCategoryCollapsed', JSON.stringify(this.collapsedCategories));
        } catch (e) {
          console.error('保存折叠状态失败:', e);
        }
      },
      // 切换某部位分组的折叠/展开，并持久化到本地
      toggleCollapse(categoryId) {
        const idx = this.collapsedCategories.indexOf(categoryId);
        if (idx === -1) {
          this.collapsedCategories.push(categoryId);
        } else {
          this.collapsedCategories.splice(idx, 1);
        }
        this.saveCollapsedState();
      },

      // 输入搜索词时强制回到「全部」视图，避免只在当前部位里搜
      onSearchInput() {
        this.activeCategory = 'all'
      },

      clearSearch() {
        this.searchQuery = ''
      },

      toggleFormCategory(catId) {
        const idx = this.formCategories.indexOf(catId)
        if (idx === -1) {
          this.formCategories.push(catId)
        } else {
          this.formCategories.splice(idx, 1)
          this.$delete(this.formSubcategories, catId)
        }
      },

      isSubcategorySelected(catId, subId) {
        return this.formSubcategories[catId] && this.formSubcategories[catId].includes(subId)
      },

      toggleSubcategory(catId, subId) {
        if (!this.formSubcategories[catId]) {
          this.$set(this.formSubcategories, catId, [])
        }
        const subs = this.formSubcategories[catId]
        const idx = subs.indexOf(subId)
        if (idx === -1) {
          subs.push(subId)
        } else {
          subs.splice(idx, 1)
        }
      },

      useDetectedCategory() {
        if (this.detectedCategory && !this.formCategories.includes(this.detectedCategory)) {
          this.formCategories.push(this.detectedCategory)
        }
      },

      // 打开新建弹窗：自动带入搜索词作为名称、并用名称智能推荐部位
      openAddPopup() {
        this.isEditing = false
        this.editingActionId = null
        this.formName = this.searchQuery || ''
        const detected = this.detectedCategory
        this.formCategories = detected ? [detected] : []
        this.formSubcategories = {}
        this.formIsUnilateral = false
        this.formBodyweightMode = false
        this.showAddPopup = true
      },

      openAddPopupForCategory(categoryId) {
        this.isEditing = false
        this.editingActionId = null
        this.formName = ''
        this.formCategories = [categoryId]
        this.formSubcategories = {}
        this.formIsUnilateral = false
        this.formBodyweightMode = false
        this.showAddPopup = true
      },

      // 打开编辑弹窗：把动作现有字段深拷贝进表单（子部位需深拷贝避免直接改原对象）
      openEditPopup(act) {
        this.isEditing = true
        this.editingActionId = act.id
        this.formName = act.name
        this.formCategories = [...act.categories]
        this.formSubcategories = JSON.parse(JSON.stringify(act.subcategories || {}))
        this.formIsUnilateral = act.isUnilateral || false
        this.formBodyweightMode = act.bodyweightMode || false
        this.showAddPopup = true
      },

      closeAddPopup() {
        this.showAddPopup = false
        this.editingActionId = null
        this.formName = ''
        this.formCategories = []
        this.formSubcategories = {}
        this.formIsUnilateral = false
        this.formBodyweightMode = false
      },

      // 弹窗确认：校验名称/部位；编辑走 updateAction，新增先 addAction 再补写子部位
      confirmAction() {
        const name = this.formName.trim()
        if (!name) {
          uni.showToast({
            title: '请输入动作名称',
            icon: 'none'
          })
          return
        }

        if (this.formCategories.length === 0) {
          uni.showToast({
            title: '请至少选择一个身体部位',
            icon: 'none'
          })
          return
        }

        if (this.isEditing) {
          this.actStore.updateAction(this.editingActionId, {
            name: name,
            categories: this.formCategories,
            subcategories: {
              ...this.formSubcategories
            },
            isUnilateral: this.formIsUnilateral,
            bodyweightMode: this.formBodyweightMode,
          })
          uni.showToast({
            title: '已更新',
            icon: 'success'
          })
        } else {
          const exists = this.actStore.actions.some(a => a.name === name)
          if (exists) {
            uni.showToast({
              title: '动作已存在',
              icon: 'none'
            })
            return
          }
          this.actStore.addAction(name, this.formCategories, this.formBodyweightMode)
          const newAction = this.actStore.getActionByName(name)
          if (newAction && Object.keys(this.formSubcategories).length > 0) {
            this.actStore.updateAction(newAction.id, {
              subcategories: {
                ...this.formSubcategories
              },
            })
          }
          uni.showToast({
            title: '已添加',
            icon: 'success'
          })
        }
        this.closeAddPopup()
      },

      // 空态一键添加：按搜索词直接新建动作，部位用名称智能匹配结果
      quickAddFromSearch() {
        const name = this.searchQuery.trim()
        if (!name) return
        const exists = this.actStore.actions.some(a => a.name === name)
        if (exists) {
          uni.showToast({
            title: '动作已存在',
            icon: 'none'
          })
          return
        }
        const detectedCategory = this.actStore.detectCategoryByName(name)
        this.actStore.addAction(name, [detectedCategory])
        uni.showToast({
          title: '已添加',
          icon: 'success'
        })
        this.searchQuery = ''
      },

      // —— 单张动作卡片：左滑露出删除按钮 ——
      onTouchStart(e, actId) {
        this.startX = e.touches[0].pageX
        this.startY = e.touches[0].pageY
        this.startTime = Date.now()
        this.isClick = true
        this.$set(this.slideOffset, actId, this.slideOffset[actId] || 0)
      },

      // 横向位移跟随手指，最大露出 100px 的删除区；纵向滑动则复位
      onTouchMove(e, actId) {
        const currentX = e.touches[0].pageX
        const currentY = e.touches[0].pageY
        const deltaX = currentX - this.startX
        const deltaY = currentY - this.startY

        if (Math.abs(deltaX) > 5 || Math.abs(deltaY) > 5) {
          this.isClick = false
        }

        if (Math.abs(deltaX) > Math.abs(deltaY) * 1.5) {
          if (deltaX < 0) {
            this.$set(this.slideOffset, actId, Math.max(deltaX, -100))
          } else if (deltaX > 0 && (this.slideOffset[actId] || 0) < 0) {
            this.$set(this.slideOffset, actId, Math.min(0, (this.slideOffset[actId] || 0) + deltaX))
          }

          if (e.cancelable) {
            e.preventDefault()
            e.stopPropagation()
          }
        } else {
          this.$set(this.slideOffset, actId, 0)
        }
      },

      // 松手：位移超过 -50px 则吸附到 -80px 展开删除区，否则回弹归位
      onTouchEnd(e, actId) {
        const touchDuration = Date.now() - this.startTime

        if ((this.slideOffset[actId] || 0) < -50) {
          this.$set(this.slideOffset, actId, -80)
        } else {
          this.$set(this.slideOffset, actId, 0)
        }

        this.isClick = false
        this.startX = 0
        this.startTime = 0
      },

      // 跳转动作历史页：带动作名参数
      goToHistory(act) {
        uni.navigateTo({
          url: `/subpkg-secondary/actionHistory/actionHistory?action=${encodeURIComponent(act.name)}`
        })
      },

      // 删除动作：二次确认弹窗，确认后调 store 移除并复位卡片位移
      handleDelete(act) {
        uni.vibrateShort({
          type: 'light'
        })
        uni.showModal({
          title: '删除动作',
          content: `确定要删除「${act.name}」吗？`,
          confirmColor: '#ff5a5d',
          success: res => {
            if (res.confirm) {
              this.actStore.removeActionById(act.id)
              this.$set(this.slideOffset, act.id, 0)
            } else {
              this.$set(this.slideOffset, act.id, 0)
            }
          },
        })
      },

      // 打开分类管理弹窗：为每个部位初始化子分类输入框
      openCategoryManager() {
        this.showCategoryManager = true
        this.newCategoryName = ''
        this.newSubNames = {}
        this.actStore.categories.forEach(c => {
          this.$set(this.newSubNames, c.id, '')
        })
      },

      closeCategoryManager() {
        this.showCategoryManager = false
        this.editingSub = null
      },

      onNewCategoryInput(e) {
        this.newCategoryName = e.detail.value
      },

      onSubNameInput(catId, e) {
        this.$set(this.newSubNames, catId, e.detail.value)
      },

      // 新增部位分类：重名则失败提示
      handleAddCategory() {
        const name = this.newCategoryName.trim()
        if (!name) {
          uni.showToast({ title: '请输入分类名称', icon: 'none' })
          return
        }
        const id = this.actStore.addCategory(name)
        if (!id) {
          uni.showToast({ title: '分类名称已存在', icon: 'none' })
          return
        }
        this.newCategoryName = ''
        this.$set(this.newSubNames, id, '')
        this.measureTabRects()
      },

      onCategoryRename(catId, e) {
        const newName = e.detail.value.trim()
        if (!newName) return
        const cat = this.actStore.categories.find(c => c.id === catId)
        if (cat && cat.name === newName) return
        this.actStore.updateCategory(catId, { name: newName })
        this.measureTabRects()
      },

      // 删除部位：空分类直接删；有动作时弹出动作表让用户选择迁移到哪个部位（或不迁移直接删）
      confirmDeleteCategory(cat) {
        const count = this.categoryCounts[cat.id] || 0
        if (count === 0) {
          this.actStore.removeCategory(cat.id, null)
          if (this.activeCategory === cat.id) {
            this.activeCategory = 'all'
          }
          this.measureTabRects()
          return
        }
        const otherCats = this.actStore.categories.filter(c => c.id !== cat.id)
        if (otherCats.length === 0) {
          uni.showToast({ title: '至少保留一个分类', icon: 'none' })
          return
        }
        if (otherCats.length <= 5) {
          uni.showActionSheet({
            itemList: [...otherCats.map(c => c.name), '不迁移'],
            success: res => {
              if (res.tapIndex < otherCats.length) {
                this.actStore.removeCategory(cat.id, otherCats[res.tapIndex].id)
              } else {
                this.actStore.removeCategory(cat.id, null)
              }
              if (this.activeCategory === cat.id) {
                this.activeCategory = 'all'
              }
              this.measureTabRects()
            }
          })
        } else {
          uni.showModal({
            title: '删除分类',
            content: `「${cat.name}」下有${count}个动作，将迁移至「${otherCats[0].name}」`,
            confirmText: '确定',
            cancelText: '取消',
            success: res => {
              if (res.confirm) {
                this.actStore.removeCategory(cat.id, otherCats[0].id)
                if (this.activeCategory === cat.id) {
                  this.activeCategory = 'all'
                }
                this.measureTabRects()
              }
            }
          })
        }
      },

      handleAddSubcategory(catId) {
        const name = (this.newSubNames[catId] || '').trim()
        if (!name) {
          uni.showToast({ title: '请输入子分类名称', icon: 'none' })
          return
        }
        const id = this.actStore.addSubcategory(catId, name)
        if (!id) {
          uni.showToast({ title: '子分类已存在', icon: 'none' })
          return
        }
        this.$set(this.newSubNames, catId, '')
      },

      handleRemoveSubcategory(catId, subId) {
        this.actStore.removeSubcategory(catId, subId)
      },

      onSubChipClick(catId, subId) {
        this.editingSub = { catId, subId }
      },

      onSubRename(catId, subId, e) {
        const newName = e.detail.value.trim()
        if (newName) {
          const ok = this.actStore.updateSubcategory(catId, subId, newName)
          if (!ok) {
            uni.showToast({ title: '名称重复或无效', icon: 'none' })
          }
        }
        this.editingSub = null
      },
    },
  }
</script>

<style scoped>
  .container {
    display: flex;
    flex-direction: column;
    height: 100vh;
    overflow: hidden;
    background-color: var(--bg-primary);
    color: var(--text-primary);
  }

  .search-bar {
    display: flex;
    align-items: center;
    padding: 10px 16px;
    gap: 8px;
    flex-shrink: 0;
  }

  .search-inner {
    flex: 1;
    display: flex;
    align-items: center;
    background-color: var(--bg-tertiary);
    border-radius: 10px;
    padding: 0 12px;
    height: 40px;
  }

  .manage-cat-btn {
    flex-shrink: 0;
    width: 40px;
    height: 40px;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 10px;
    background-color: var(--bg-tertiary);
  }

  .container.light .manage-cat-btn {
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
  }

  .manage-cat-btn:active {
    opacity: 0.7;
  }

  .manage-cat-icon {
    font-size: 18px;
    color: var(--text-secondary);
  }

  .container.light .manage-cat-icon {
    color: var(--text-muted);
  }

  .container.light .search-inner {
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
  }

  .search-icon {
    font-size: 16px;
    margin-right: 8px;
    flex-shrink: 0;
  }

  .search-input {
    flex: 1;
    height: 100%;
    font-size: 15px;
    color: inherit;
    background: transparent;
    border: none;
    outline: none;
  }

  .search-input::placeholder {
    color: var(--text-secondary);
  }

  .container.light .search-input::placeholder {
    color: var(--text-secondary);
  }

  /* search-inner 已改用 glass-base 工具类 */

  .search-clear {
    font-size: 18px;
    color: var(--text-secondary);
    padding: 4px 4px 4px 8px;
    flex-shrink: 0;
  }

  .category-tabs {
    position: relative;
    flex-shrink: 0;
    padding: 0 16px 8px 16px;
  }

  .category-highlight {
    position: absolute;
    top: 0;
    bottom: 8px;
    left: 16px;
    border-radius: 20px;
    background: linear-gradient(135deg, #379bff, #0048ff);
    z-index: 0;
    pointer-events: none;
    transition: transform 0.32s cubic-bezier(0.22, 0.61, 0.36, 1), width 0.32s cubic-bezier(0.22, 0.61, 0.36, 1);
    will-change: transform;
  }

  .category-tabs.no-transition .category-highlight {
    transition: none;
  }

  .category-scroll {
    position: relative;
    z-index: 1;
    display: flex;
    flex-direction: row;
    white-space: nowrap;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
  }

  .category-tab {
    display: inline-flex;
    align-items: center;
    padding: 6px 14px;
    margin-right: 8px;
    border-radius: 20px;
    background-color: transparent;
    font-size: 13px;
    color: var(--text-secondary);
    flex-shrink: 0;
    transition: color 0.28s cubic-bezier(0.22, 0.61, 0.36, 1);
  }

  .container.light .category-tab {
    color: var(--text-muted);
  }

  .container.light .category-tab.active {
    color: #fff;
  }

  .category-tab.active {
    color: #fff;
  }

  .category-name {
    margin-right: 6px;
  }

  .category-count {
    font-size: 11px;
    opacity: 0.8;
  }

  .action-list-content {
    padding: 0 16px;
  }

  .action-list {
    flex: 1;
    overflow-y: auto;
  }

  .list-bottom-space {
    height: 80px;
  }

  .category-section {
    margin-bottom: 8px;
  }

  .section-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 10px 4px;
    cursor: pointer;
    border-radius: 8px;
    transition: background-color 0.15s;
  }

  .section-header:active {
    background-color: rgba(255, 255, 255, 0.05);
  }

  .container.light .section-header:active {
    background-color: rgba(0, 0, 0, 0.05);
  }

  .section-header-left {
    display: flex;
    align-items: center;
    gap: 8px;
    flex: 1;
    min-width: 0;
  }

  .section-header-right {
    width: 28px;
    height: 28px;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 50%;
    background-color: var(--bg-tertiary);
    flex-shrink: 0;
  }

  .container.light .section-header-right {
    background-color: var(--bg-tertiary);
  }

  .section-header-right:active {
    opacity: 0.6;
  }

  .add-inline-btn {
    font-size: 18px;
    font-weight: bold;
    color: var(--primary);
    line-height: 1;
  }

  .collapse-arrow {
    font-size: 30px;
    color: var(--text-secondary);
    transition: transform 0.2s ease;
    flex-shrink: 0;
    width: 30px;
    height: 30px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    transform-origin: center center;
  }

  .container.light .collapse-arrow {
    color: var(--text-secondary);
  }

  .collapse-arrow.collapsed {
    transform: rotate(-90deg);
  }

  .section-title {
    font-size: 16px;
    font-weight: 600;
    color: inherit;
  }

  .section-count {
    font-size: 12px;
    color: var(--text-secondary);
  }

  .container.light .section-count {
    color: var(--text-secondary);
  }

  .action-grid-wrapper {
    overflow-y: auto;
    max-height: 600px;
    transition: max-height 0.25s ease, opacity 0.2s ease;
    opacity: 1;
  }

  .action-grid-wrapper.collapsed {
    max-height: 0;
    opacity: 0;
  }

  /* 子分类 section-header 样式 */
  .subcategory-header {
    display: flex;
    align-items: center;
    padding: 6px 4px 6px 24px;
    gap: 8px;
  }

  .subcategory-indicator {
    width: 3px;
    height: 16px;
    border-radius: 2px;
    background: linear-gradient(180deg, #379bff, #0048ff);
    flex-shrink: 0;
  }

  .subcategory-title {
    font-size: 14px;
    font-weight: 500;
    color: var(--text-secondary);
  }

  .container.light .subcategory-title {
    color: var(--text-secondary);
  }

  .subcategory-count {
    font-size: 11px;
    color: var(--text-muted);
  }

  .container.light .subcategory-count {
    color: var(--text-secondary);
  }

  .action-grid {
    display: flex;
    flex-direction: column;
    gap: 6px;
    padding: 0 4px 4px 4px;
  }

  .slide-wrapper {
    position: relative;
    width: 100%;
    overflow: visible;
    background-color: transparent;
  }

  .delete-btn-container {
    position: absolute;
    right: 0;
    top: 0;
    bottom: 0;
    display: flex;
    align-items: center;
    z-index: 1;
    opacity: 0;
    transition: opacity 0.15s ease;
    pointer-events: none;
  }

  .delete-btn {
    width: 70px;
    height: 62px;
    background-color: var(--danger);
    border-radius: 14px;
    display: flex;
    align-items: center;
    justify-content: center;
    color: #fff;
    font-size: 13px;
    font-weight: 500;
    margin-right: 2px;
  }

  .delete-btn:active {
    opacity: 0.8;
  }

  .action-card {
    position: relative;
    z-index: 2;
    display: flex;
    align-items: center;
    justify-content: space-between;
    background-color: var(--bg-secondary);
    border-radius: 12px;
    padding: 2px 16px;
    transition: transform 0.2s ease;
  }

  .container.light .action-card {
    background-color: var(--bg-secondary);
  }

  .action-info {
    display: flex;
    align-items: center;
    gap: 10px;
    flex: 1;
    min-width: 0;
  }

  .action-name {
    font-size: 15px;
    color: inherit;
    font-weight: 500;
    flex-shrink: 0;
  }

  .action-category-tags {
    display: flex;
    align-items: center;
    gap: 4px;
    flex-wrap: nowrap;
    overflow: hidden;
  }

  .action-category-tag {
    display: inline-flex;
    align-items: center;
    font-size: 10px;
    color: var(--text-secondary);
    background-color: var(--bg-tertiary);
    padding: 1px 6px;
    margin-right: 4px;
    border-radius: 8px;
    flex-shrink: 0;
  }

  .action-category-tag:active {
    opacity: 0.6;
  }

  .container.light .action-category-tag {
    background-color: var(--bg-tertiary);
  }

  .action-history-area {
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
    margin-left: 8px;
    padding: 8px 4px 8px 12px;
    border-radius: 8px;
    min-height: 44px;
    min-width: 44px;
  }

  .action-history-area:active {
    background-color: rgba(255, 255, 255, 0.1);
  }

  .container.light .action-history-area:active {
    background-color: rgba(0, 0, 0, 0.05);
  }

  .arrow-icon {
    font-size: 20px;
    color: var(--text-placeholder);
  }

  .container.light .arrow-icon {
    color: var(--text-secondary);
  }

  .empty-state {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    padding: 60px 20px;
  }

  .empty-icon {
    font-size: 48px;
    margin-bottom: 16px;
  }

  .empty-text {
    font-size: 15px;
    color: var(--text-secondary);
    text-align: center;
    margin-bottom: 6px;
  }

  .empty-hint {
    font-size: 13px;
    color: var(--text-muted);
    text-align: center;
    margin-bottom: 16px;
  }

  .btn-add-from-empty {
    background: linear-gradient(135deg, #379bff, #0048ff);
    color: #fff;
    padding: 10px 24px;
    border-radius: 10px;
    font-size: 14px;
    box-shadow: 0 4px 12px rgba(55, 155, 255, 0.3);
  }

  .btn-add-from-empty:active {
    opacity: 0.8;
  }

  .bottom-bar {
    position: fixed;
    bottom: 0;
    left: 0;
    right: 0;
    padding: 10px 16px;
    padding-bottom: calc(10px + env(safe-area-inset-bottom));
    background: rgba(20, 20, 20, 0.9);
    backdrop-filter: blur(25px);
    border-top: 1px solid rgba(255, 255, 255, 0.05);
    z-index: 100;
  }

  .container.light .bottom-bar {
    background: rgba(255, 255, 255, 0.9);
    border-top-color: rgba(0, 0, 0, 0.05);
  }

  .btn-add-action {
    display: flex;
    align-items: center;
    justify-content: center;
    background: linear-gradient(135deg, #379bff, #0048ff);
    border-radius: 12px;
    padding: 14px 0;
    box-shadow: 0 4px 12px rgba(55, 155, 255, 0.3);
  }

  .btn-add-action:active {
    opacity: 0.8;
  }

  .btn-add-icon {
    font-size: 20px;
    color: #fff;
    margin-right: 6px;
    font-weight: bold;
  }

  .btn-add-label {
    font-size: 16px;
    color: #fff;
    font-weight: 500;
  }

  .popup-overlay {
    align-items: flex-end;
  }

  .popup-panel {
    width: 100%;
    max-width: 100%;
    border-radius: 16px 16px 0 0;
    background-color: var(--bg-secondary);
    box-shadow: 0 -10px 30px rgba(0, 0, 0, 0.3);
    position: relative;
    z-index: 1;
    animation: slideUp 0.25s ease-out;
  }

  .container.light .popup-panel {
    background-color: var(--bg-secondary);
  }

  @keyframes slideUp {
    from {
      transform: translateY(100%);
    }

    to {
      transform: translateY(0);
    }
  }

  .panel-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 16px 20px;
    border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  }

  .container.light .panel-header {
    border-bottom-color: rgba(0, 0, 0, 0.08);
  }

  .panel-title {
    font-size: 17px;
    font-weight: 600;
    color: inherit;
  }

  .close-btn {
    font-size: 22px;
    color: var(--text-secondary);
    padding: 4px 8px;
  }

  .container.light .close-btn {
    color: var(--text-muted);
  }

  .close-btn:active {
    opacity: 0.6;
  }

  .panel-body {
    padding: 20px;
  }

  .form-group {
    margin-bottom: 20px;
  }

  .form-label {
    display: block;
    font-size: 14px;
    color: var(--text-secondary);
    margin-bottom: 8px;
  }

  .form-input {
    width: 100%;
    height: 44px;
    background-color: var(--bg-tertiary);
    border: none;
    border-radius: 10px;
    padding: 0 14px;
    font-size: 16px;
    color: inherit;
    box-sizing: border-box;
  }

  .container.light .form-input {
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
  }

  .form-input::placeholder {
    color: var(--text-muted);
  }

  .container.light .form-input::placeholder {
    color: var(--text-secondary);
  }

  .auto-detect-hint {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 10px 14px;
    background-color: var(--bg-tertiary);
    border-radius: 10px;
    font-size: 13px;
    color: var(--text-secondary);
  }

  .container.light .auto-detect-hint {
    background-color: var(--bg-tertiary);
  }

  .detected-cat-tag {
    background: linear-gradient(135deg, #379bff, #0048ff);
    color: #fff;
    padding: 2px 10px;
    border-radius: 10px;
    font-size: 12px;
  }

  .use-detected-btn {
    color: var(--primary);
    font-size: 12px;
    text-decoration: underline;
    margin-left: auto;
  }

  .container.light .use-detected-btn {
    color: var(--primary);
  }

  .use-detected-btn:active {
    opacity: 0.6;
  }

  .category-selector {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
  }

  .category-option {
    display: flex;
    align-items: center;
    padding: 8px 14px;
    border-radius: 20px;
    background-color: var(--bg-tertiary);
    font-size: 13px;
    color: var(--text-secondary);
  }

  .container.light .category-option {
    background-color: var(--bg-tertiary);
    color: var(--text-muted);
  }

  .category-option.selected {
    background: linear-gradient(135deg, #379bff, #0048ff);
    color: #fff;
  }

  .category-option:active {
    opacity: 0.7;
  }

  .category-option-check {
    font-size: 12px;
    font-weight: bold;
  }

  .checkbox-row {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 14px;
    background-color: var(--bg-tertiary);
    border-radius: 10px;
    transition: background-color 0.2s ease;
  }

  .container.light .checkbox-row {
    background-color: var(--bg-tertiary);
  }

  .checkbox-box {
    width: 22px;
    height: 22px;
    border-radius: 6px;
    border: 2px solid var(--text-placeholder);
    display: flex;
    align-items: center;
    justify-content: center;
    transition: all 0.2s ease;
    flex-shrink: 0;
  }

  .container.light .checkbox-box {
    border-color: var(--text-secondary);
  }

  .checkbox-box.checked {
    background: linear-gradient(135deg, #379bff, #0048ff);
    border-color: var(--primary);
  }

  .checkbox-check {
    color: #fff;
    font-size: 14px;
    font-weight: bold;
  }

  .checkbox-content {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .checkbox-label {
    font-size: 15px;
    color: inherit;
    font-weight: 500;
  }

  .checkbox-hint {
    font-size: 12px;
    color: var(--text-secondary);
  }

  .container.light .checkbox-hint {
    color: var(--text-secondary);
  }

  .subcategory-section-form {
    margin-top: -8px;
  }

  .subcategory-form-label {
    font-size: 12px;
    color: var(--text-secondary);
    padding-left: 12px;
    margin-bottom: 6px;
  }

  .container.light .subcategory-form-label {
    color: var(--text-secondary);
  }

  .subcategory-selector {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    padding-left: 12px;
  }

  .subcategory-option {
    padding: 5px 12px;
    border-radius: 14px;
    background-color: var(--bg-tertiary);
    font-size: 12px;
    color: var(--text-secondary);
    border: 1px solid transparent;
    transition: all 0.2s ease;
  }

  .container.light .subcategory-option {
    background-color: var(--bg-tertiary);
    color: var(--text-muted);
  }

  .subcategory-option.selected {
    background-color: rgba(55, 155, 255, 0.2);
    border-color: var(--primary);
    color: var(--primary);
  }

  .subcategory-option:active {
    opacity: 0.7;
  }

  .panel-footer {
    padding: 16px 20px;
    padding-bottom: calc(16px + env(safe-area-inset-bottom));
  }

  .btn-row {
    display: flex;
    gap: 12px;
  }

  .btn-return {
    flex: 1;
    text-align: center;
    padding: 12px 0;
    border-radius: 10px;
    font-size: 15px;
    color: var(--text-secondary);
    background-color: var(--bg-tertiary);
  }

  .container.light .btn-return {
    background-color: var(--bg-tertiary);
    color: var(--text-muted);
  }

  .btn-return:active {
    opacity: 0.7;
  }

  .btn-confirm {
    flex: 1;
    text-align: center;
    padding: 12px 0;
    border-radius: 10px;
    font-size: 15px;
    color: #fff;
    background: linear-gradient(135deg, #379bff, #0048ff);
    box-shadow: 0 4px 12px rgba(55, 155, 255, 0.3);
  }

  /* btn-confirm.liquid-glass-btn 已改用 glass-btn 工具类 */

  .btn-confirm:active {
    opacity: 0.8;
  }

  /* ===== 侧滑切换方向动效 ===== */
  .anim-right-in {
    animation: animRightIn 0.36s cubic-bezier(0.22, 0.61, 0.36, 1);
  }

  .anim-left-in {
    animation: animLeftIn 0.36s cubic-bezier(0.22, 0.61, 0.36, 1);
  }

  @keyframes animRightIn {
    from {
      opacity: 0;
      transform: translateX(30px);
    }

    to {
      opacity: 1;
      transform: translateX(0);
    }
  }

  @keyframes animLeftIn {
    from {
      opacity: 0;
      transform: translateX(-30px);
    }

    to {
      opacity: 1;
      transform: translateX(0);
    }
  }

  .cat-manager-body {
    max-height: 60vh;
    width: 100%;
    box-sizing: border-box;
    overflow-x: hidden;
  }

  .cat-manager-inner {
    box-sizing: border-box;
    width: 100%;
  }

  .cat-manage-card {
    background-color: var(--bg-tertiary);
    border-radius: 12px;
    padding: 12px 14px;
    margin-bottom: 10px;
    box-sizing: border-box;
    width: 100%;
    overflow: hidden;
  }

  .container.light .cat-manage-card {
    background-color: var(--bg-tertiary);
    border: 1px solid var(--border-color);
  }

  .cat-manage-header {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 10px;
  }

  .cat-name-input {
    flex: 1;
    height: 36px;
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
    border-radius: 8px;
    padding: 0 10px;
    font-size: 15px;
    color: inherit;
    box-sizing: border-box;
  }

  .container.dark .cat-name-input {
    background-color: rgba(0, 0, 0, 0.2);
    border-color: rgba(255, 255, 255, 0.1);
  }

  .cat-name-input:focus {
    border-color: var(--primary);
  }

  .cat-delete-btn {
    flex-shrink: 0;
    font-size: 13px;
    color: var(--danger);
    padding: 6px 12px;
    border-radius: 8px;
    background-color: rgba(255, 90, 93, 0.12);
  }

  .cat-delete-btn:active {
    opacity: 0.7;
  }

  .cat-subs-list {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-bottom: 8px;
  }

  .cat-sub-chip {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 4px 8px 4px 10px;
    border-radius: 14px;
    background-color: var(--bg-secondary);
    font-size: 12px;
    color: var(--text-secondary);
  }

  .container.light .cat-sub-chip {
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
  }

  .cat-sub-remove {
    font-size: 14px;
    color: var(--text-muted);
    padding: 0 2px;
  }

  .cat-sub-edit-input {
    font-size: 12px;
    color: inherit;
    background-color: transparent;
    border: none;
    outline: none;
    min-width: 40px;
    padding: 0;
    margin: 0;
    line-height: 1.4;
  }

  .cat-sub-remove:active {
    color: var(--danger);
  }

  .cat-subs-empty {
    font-size: 12px;
    color: var(--text-muted);
    padding: 2px 0;
  }

  .cat-add-sub-row {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .cat-add-sub-input {
    flex: 1;
    height: 32px;
    background-color: var(--bg-secondary);
    border: 1px solid var(--border-color);
    border-radius: 8px;
    padding: 0 10px;
    font-size: 13px;
    color: inherit;
    box-sizing: border-box;
  }

  .container.dark .cat-add-sub-input {
    background-color: rgba(0, 0, 0, 0.2);
    border-color: rgba(255, 255, 255, 0.1);
  }

  .cat-add-sub-input::placeholder {
    color: var(--text-muted);
    font-size: 13px;
  }

  .cat-add-sub-btn {
    flex-shrink: 0;
    width: 32px;
    height: 32px;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 8px;
    background: linear-gradient(135deg, #379bff, #0048ff);
    color: #fff;
    font-size: 18px;
    font-weight: bold;
  }

  .cat-add-sub-btn:active {
    opacity: 0.8;
  }

  .cat-add-new-section {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 4px;
  }

  .cat-add-new-input {
    flex: 1;
    height: 40px;
    background-color: var(--bg-tertiary);
    border: 1px solid var(--border-color);
    border-radius: 10px;
    padding: 0 14px;
    font-size: 15px;
    color: inherit;
    box-sizing: border-box;
  }

  .container.dark .cat-add-new-input {
    background-color: rgba(0, 0, 0, 0.2);
    border-color: rgba(255, 255, 255, 0.1);
  }

  .cat-add-new-input::placeholder {
    color: var(--text-muted);
  }

  .cat-add-new-btn {
    flex-shrink: 0;
    padding: 0 16px;
    height: 40px;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 10px;
    background: linear-gradient(135deg, #379bff, #0048ff);
    color: #fff;
    font-size: 14px;
    font-weight: 500;
    box-shadow: 0 2px 8px rgba(55, 155, 255, 0.3);
  }

  .cat-add-new-btn:active {
    opacity: 0.8;
  }

  /* 液态玻璃下移除小交互元素的 backdrop-filter，规避微信小程序首帧不绘制问题 */
  .container.liquid-glass .search-inner,
  .container.liquid-glass .manage-cat-btn {
    -webkit-backdrop-filter: none !important;
    backdrop-filter: none !important;
  }
</style>
