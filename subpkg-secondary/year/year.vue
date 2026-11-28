<!--
 * ============================================================
 * 页面：年度总览（年度日历热力图，一屏一年，12 个月迷你日历）
 * 路由：/subpkg-secondary/year/year
 *       入口：首页"年度总览"卡片 navigateTo 进入
 * 职责：按年展示训练热力图 —— 每个年份占满一屏，4 行 3 列排布 12 个
 *       迷你月历；有训练的日期按当天模板颜色填色，今天蓝色高亮；
 *       顶部显示该年总训练天数；点某月跳转回训练日首页定位到该月。
 *       滚动带整屏吸附（类似分页效果），向下滑懒加载更早年份。
 * 数据流：纯本地，不依赖后端 —— 颜色从 dayDataCacheStore 读
 *        fitness_daydata_YYYY-MM-DD 训练日数据：优先当天自定义色，
 *        其次模板色（模板未存色则查全局 fitness_templates，
 *        有氧模板默认马尔斯绿 #01847f）；总训练天数 = 当年有颜色的格子数。
 * ============================================================
 -->
<template>
  <view class="container year-container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode }">
    <!-- 外部垂直滚动容器：scrollTop 由 snapTo 程序化控制实现整屏吸附 -->
    <scroll-view class="year-scroll-container" scroll-y="true" :scroll-with-animation="true"
      :scroll-top="scrollTop" @scrolltolower="onScrollToLower" @scroll="onScroll">

      <!-- 年份列表：每年一个 100vh 区块，懒加载逐年向下追加 -->
      <view v-for="yearData in yearList" :key="yearData.year" class="year-section">
        <!-- 年份标题行：年份 + 该年累计训练天数 -->
        <view class="year-header">
          <text class="year-title">{{ yearData.year }} 年 · 共训练{{ yearData.totalDays }}天</text>
        </view>

        <!-- 四行三列的 12 个月布局（33% 宽换行） -->
        <view class="year-grid">
          <view v-for="monthObj in yearData.months" :key="monthObj.monthIndex" class="month-block"
            @click.stop="selectMonth(yearData.year, monthObj.monthIndex)">

            <!-- 月份标签：本月高亮为蓝色 -->
            <view class="month-label">
              <text class="month-text" :style="getMonthLabelStyle(yearData.year, monthObj.monthIndex)">
                {{ monthObj.monthIndex + 1 }}月
              </text>
            </view>

            <!-- 星期缩写行（小号字体） -->
            <view class="weekday-row-sm">
              <text class="weekday-sm">日</text>
              <text class="weekday-sm">一</text>
              <text class="weekday-sm">二</text>
              <text class="weekday-sm">三</text>
              <text class="weekday-sm">四</text>
              <text class="weekday-sm">五</text>
              <text class="weekday-sm">六</text>
            </view>

            <!-- 当月天数网格：有训练则按模板色填背景，今天蓝色高亮 -->
            <view class="month-days-grid">
              <view v-for="date in monthObj.days" :key="date.key" class="day-cell-sm"
                :style="!date.empty ? getCellStyle(date.full) : {}">
                <!-- 1. 空格子（月初前置/月末后置占位） -->
                <template v-if="date.empty">
                </template>

                <!-- 2. 今天：文字白色（背景由 getCellStyle 给色） -->
                <template v-else-if="date.isToday">
                  <text class="day-text-sm" style="color: #FFFFFF;">
                    {{ date.day }}
                  </text>
                </template>

                <!-- 3. 有训练颜色的日期：背景用模板色，文字用计算出的对比色（黑/白） -->
                <template v-else-if="getTemplateColor(date.full)">
                  <text class="day-text-sm" :style="{ color: getContrastColor(getTemplateColor(date.full)) }">
                    {{ date.day }}
                  </text>
                </template>

                <!-- 4. 普通无训练日期：文字继承默认色 -->
                <template v-else>
                  <text class="day-text-sm">{{ date.day }}</text>
                </template>
              </view>

            </view>
          </view>
        </view>
      </view>
      <!-- 底部占位：保证滚动内容始终高于容器，scrolltolower 才能触发懒加载 -->
      <view class="scroll-spacer"></view>
    </scroll-view>
  </view>
</template>

<script>
  import {
    useDayDataCacheStore
  } from '@/stores/dayDataCache.js';
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js';

  export default {
    data() {
      return {
        daySettingsStore: useDaySettingsStore(),
        currentYear: new Date().getFullYear(), // 起始加载年份（今年）
        yearList: [], // 年份数据数组 [{ year, months, totalDays }]，按年降序
        todayYear: new Date().getFullYear(),   // 今天所属年/月（用于高亮"今天"和本月标签）
        todayMonth: new Date().getMonth(),
        DAYDATA_PREFIX: 'fitness_daydata_',
        templateColorCache: new Map(), // 日期→模板色 缓存，避免逐格重复读 storage
        dayDataCacheStore: null,
        earliestYear: null, // 本地训练数据中最早的年份（懒加载下限）
        lastKnownDates: '', // 用于检测训练数据变化的标记
        loadedYears: new Set(), // 已加载进 yearList 的年份
        // ===== 整屏吸附效果相关 =====
        scrollTop: 0,   // 程序控制的滚动位置（用于 snapTo 吸附动画）
        isSnapping: false, // 吸附动画进行中锁定，期间不响应新的吸附判定
        snapTarget: null,  // 当前吸附目标 scrollTop
        sectionHeight: 0,  // 一屏高度（px），与 .year-section 的 100vh 一致
        snapTimer: null,   // 吸附锁定时长兜底
      };
    },
    /** 页面加载：初始化 store 索引，从今年开始加载第一年数据 */
    onLoad(options) {
      console.log('年页面开始加载');

      this.daySettingsStore.load()

      uni.showLoading({
        title: '加载中...',
        mask: true
      });

      this.dayDataCacheStore = useDayDataCacheStore();
      // 清空 store 缓存，防止跨页面缓存污染导致读取到旧数据
      this.dayDataCacheStore.clearCache();
      this.dayDataCacheStore.loadIndex();

      uni.setNavigationBarTitle({
        title: '年度总览'
      });

      // 兜底：一屏高度先用系统窗口高度
      this.sectionHeight = uni.getSystemInfoSync().windowHeight;

      // 获取最早年份
      this.earliestYear = this.dayDataCacheStore.getEarliestYear();
      // 初始加载当前年份
      this.loadedYears = new Set();
      this.loadNextYear(() => {
        // 等待 Vue 渲染完成后再隐藏 loading
        this.$nextTick(() => {
          uni.hideLoading();
        });
      });
    },

    /** 从训练日页返回时：强制重建索引、清颜色缓存、重算当年列表，保证数据最新 */
    onShow() {
      // 重新加载索引（强制刷新，确保显示最新数据）
      if (this.dayDataCacheStore) {
        // 清空 store 的日数据缓存，强制重新从 storage 读取
        this.dayDataCacheStore.clearCache();
        // 强制重建索引，而不是使用缓存的索引
        this.dayDataCacheStore.buildIndex();
        // 每次回来都清空颜色缓存，确保显示最新数据
        this.templateColorCache.clear();
        console.log('年页面 onShow，清空数据缓存，重建索引，清空颜色缓存');

        // 更新最早年份（可能变化）
        const newEarliestYear = this.dayDataCacheStore.getEarliestYear();
        if (newEarliestYear !== this.earliestYear) {
          this.earliestYear = newEarliestYear;
        }

        // 重新加载当前年份数据，确保 UI 刷新
        if (this.yearList.length > 0) {
          this.rebuildYearList();
        }
      }
    },

    /** 页面布局完成后：用实际 scroll-view 高度校准一屏高度，吸附边界才准 */
    onReady() {
      // 用实际 scroll-view 高度精确校准一屏高度，确保吸附边界准确
      this.measureSectionHeight();
    },

    /** 离开页面：清理吸附定时器、释放数据，避免内存占用 */
    onUnload() {
      // 离开页面时清空缓存，确保下次进入时重新计算
      if (this.snapTimer) {
        clearTimeout(this.snapTimer);
        this.snapTimer = null;
      }
      this.isSnapping = false;
      this.yearList = [];
      this.loadedYears.clear();
      this.templateColorCache.clear();
    },

    methods: {
      /** 数据变化后重建：保留已加载年份集合，逐个重新算月份结构与训练天数 */
      // 重新构建年份列表（用于数据更新后刷新UI）
      rebuildYearList() {
        console.log('重建年份列表');
        // 保存已加载的年份集合
        const yearsToRebuild = [...this.loadedYears];
        // 清空现有数据
        this.yearList = [];
        // 重新构建每个年份的数据
        yearsToRebuild.forEach(year => {
          const months = this.buildBasicMonthStructure(year);
          this.yearList.push({
            year: year,
            months,
            totalDays: this.countYearTrainingDays(year)
          });
        });
        // 按年份排序（新的在前面）
        this.yearList.sort((a, b) => b.year - a.year);
      },

      /**
       * 懒加载下一个更早的年份：从 currentYear 往前找第一个未加载的年份，
       * 构建 12 个月结构 + 统计该年训练天数，追加到列表并按年降序排序。
       */
      // 懒加载下一个年份
      loadNextYear(callback = null) {
        // 从当前年份往下加载，直到最早年份
        if (this.earliestYear === null) {
          this.earliestYear = this.dayDataCacheStore.getEarliestYear();
        }

        // 找到下一个未加载的年份
        let yearToLoad = this.currentYear;
        while (this.loadedYears.has(yearToLoad) && yearToLoad >= this.earliestYear) {
          yearToLoad--;
        }

        // 如果没有更多年份需要加载，停止
        if (yearToLoad < this.earliestYear || this.loadedYears.has(yearToLoad)) {
          console.log('所有年份已加载完成');
          if (callback) callback();
          return;
        }

        console.log(`懒加载年份: ${yearToLoad}`);

        // 构建月份数据
        const months = this.buildBasicMonthStructure(yearToLoad);

        // 添加到列表（保持年份从新到旧排序）
        this.yearList.push({
          year: yearToLoad,
          months,
          totalDays: this.countYearTrainingDays(yearToLoad)
        });

        // 标记为已加载
        this.loadedYears.add(yearToLoad);

        // 按年份排序（新的在前面）
        this.yearList.sort((a, b) => b.year - a.year);

        // 执行回调
        if (callback) callback();
      },

      /**
       * 构建某一年 12 个月的日历格子结构：
       * 前置空格让 1 号对齐星期列 → 当月日期 → 后置补空格凑成 7 的倍数，
       * 防止 flex 换行错位。
       */
      // 【核心修正】构建月份结构，确保星期对齐
      buildBasicMonthStructure(year) {
        // 强制转成数字，防止字符串年份导致Date计算异常
        year = Number(year);
        const arr = [];
        const todayStr = this.formatDate(new Date());

        for (let m = 0; m < 12; m++) {
          const firstDay = new Date(year, m, 1);
          const monthDays = new Date(year, m + 1, 0).getDate();
          // 0=周日, 1=周一, ..., 6=周六，和星期行顺序完全对应
          const startDay = firstDay.getDay();

          const days = [];
          // 1. 前置空格：让当月1号对齐到正确的星期列
          for (let i = 0; i < startDay; i++) {
            days.push({
              day: null,
              empty: true,
              key: `empty-pre-${year}-${m}-${i}` // 单独key防止Vue复用错乱
            });
          }

          // 2. 添加当月日期
          for (let d = 1; d <= monthDays; d++) {
            const dt = new Date(year, m, d);
            const fullDate = this.formatDate(dt);
            days.push({
              day: d,
              full: fullDate,
              empty: false,
              isToday: fullDate === todayStr,
              key: `day-${year}-${m}-${d}`
            });
          }

          // 3. 后置补空格：确保每个月的格子数是7的倍数，防止flex换行错位
          const totalCells = Math.ceil((startDay + monthDays) / 7) * 7;
          for (let i = days.length; i < totalCells; i++) {
            days.push({
              day: null,
              empty: true,
              key: `empty-post-${year}-${m}-${i}`
            });
          }

          arr.push({
            monthIndex: m,
            days: days
          });
        }
        return arr;
      },

      /**
       * 点击某月：把选中的年月存到本地 storage，再 navigateTo 首页训练日页，
       * 首页 onLoad 读这两个键定位到对应月份。
       */
      // 选择月份
      selectMonth(year, month) {
        console.log('点击月份:', year, month);
        // 保存选中的年月，让首页加载时使用
        uni.setStorageSync('selectedYear', year);
        uni.setStorageSync('selectedMonth', month);
        // 使用 navigateTo 跳转到首页，保持完整页面栈
        uni.navigateTo({
          url: '/pages/index/index'
        });
      },

      // 格式化日期
      formatDate(date) {
        const year = date.getFullYear();
        const month = String(date.getMonth() + 1).padStart(2, '0');
        const day = String(date.getDate()).padStart(2, '0');
        return `${year}-${month}-${day}`;
      },

      /** 取某天绑定的模板名（休息日取第一个模板名，训练日取最后一个） */
      // 获取模板名称
      getTemplateName(fullDate) {
        // 使用store缓存获取数据
        const dayData = this.dayDataCacheStore.getDayData(fullDate);

        if (dayData.isRestDay) {
          const tplNames = Object.keys(dayData.templates || {});
          return tplNames.length > 0 ? tplNames[0] : null;
        }

        if (dayData.templates && typeof dayData.templates === 'object') {
          const tplNames = Object.keys(dayData.templates);
          if (tplNames.length > 0) {
            return tplNames[tplNames.length - 1];
          }
        }
        return null;
      },

      /**
       * 取某天日历格子的背景色（带 Map 缓存）：
       * 优先级 ① 当天自定义色（休息日/普通） → ② 当天绑定模板上存的色
       *       → ③ 全局模板表 fitness_templates 里的色 → ④ 有氧默认马尔斯绿
       *       → ⑤ 有模板但没色给浅蓝兜底。
       * 返回空串表示当天无训练数据。
       */
      // 获取模板颜色（带缓存）
      getTemplateColor(fullDate) {
        if (this.templateColorCache.has(fullDate)) {
          return this.templateColorCache.get(fullDate);
        }

        // 使用store缓存获取数据
        const dayData = this.dayDataCacheStore.getDayData(fullDate);
        let color = '';

        // 1. 休息日颜色
        if (dayData.isRestDay && dayData.color) {
          color = dayData.color;
        }
        // 2. 全局颜色
        else if (dayData.color) {
          color = dayData.color;
        }
        // 3. 模板颜色
        else if (dayData.templates) {
          const tplNames = Object.keys(dayData.templates);
          if (tplNames.length > 0) {
            const lastTplName = tplNames[tplNames.length - 1];
            const tplData = dayData.templates[lastTplName];

            // 优先使用日期数据中保存的模板颜色
            if (tplData && tplData.color) {
              color = tplData.color;
            } else {
              // 如果日期数据中没有颜色，尝试从全局模板中查找
              const tplArr = uni.getStorageSync('fitness_templates') || [];
              const globalTpl = tplArr.find(t => t.name === lastTplName);
              if (globalTpl && globalTpl.color) {
                color = globalTpl.color;
              }
              // 有氧模板默认色（马尔斯绿），用户自定义颜色优先
              if (!color && tplData && tplData.isAerobic) {
                color = '#01847f';
              }
            }
          }
        }

        // 4. 如果没有找到颜色，但有 templates 数据，使用默认颜色
        if (!color && dayData.templates && Object.keys(dayData.templates).length > 0) {
          color = '#93d5dc';
        }

        this.templateColorCache.set(fullDate, color);
        return color;
      },

      /**
       * 按背景色亮度自动选黑/白文字：用 YIQ 亮度公式
       * (R*299+G*587+B*114)/1000 > 128 用深字，否则白字，保证可读。
       */
      // 计算对比色
      getContrastColor(hex) {
        if (hex && typeof hex === 'object' && 'value' in hex) {
          hex = hex.value;
        }
        if (!hex || typeof hex !== 'string') {
          return '#333333';
        }
        hex = hex.replace(/^#/, '');
        if (hex.length === 3) {
          hex = hex[0] + hex[0] + hex[1] + hex[1] + hex[2] + hex[2];
        }
        const r = parseInt(hex.substr(0, 2), 16);
        const g = parseInt(hex.substr(2, 2), 16);
        const b = parseInt(hex.substr(4, 2), 16);
        const brightness = (r * 299 + g * 587 + b * 114) / 1000;
        return brightness > 128 ? '#333333' : '#FFFFFF';
      },
      /**
       * 统计某年训练总天数：遍历当年 365/366 天，
       * getTemplateColor 返回非空（即有训练数据）的天数累加。
       */
      // 计算指定年份的训练总天数（有颜色格子 = 有训练数据）
      countYearTrainingDays(year) {
        let total = 0;
        // 遍历当年12个月
        for (let month = 0; month < 12; month++) {
          // 获取当月总天数
          const monthDays = new Date(year, month + 1, 0).getDate();
          // 遍历当月每一天
          for (let day = 1; day <= monthDays; day++) {
            const fullDate = this.formatDate(new Date(year, month, day));
            // 有颜色 = 有训练数据，计数+1
            if (this.getTemplateColor(fullDate)) {
              total++;
            }
          }
        }
        return total;
      },
      /** 日期格子背景：今天固定高亮（有色用色、无色默认蓝），其他日期有训练色则填色 */
      getCellStyle(fullDate) {
        const todayStr = this.formatDate(new Date());
        const color = this.getTemplateColor(fullDate);

        // 今天有颜色：用颜色
        if (fullDate === todayStr && color) return {
          backgroundColor: color
        };
        // 今天无颜色：默认蓝色高亮（修复丢失的功能）
        if (fullDate === todayStr) return {
          backgroundColor: '#0d82cf'
        };
        // 普通日期有颜色
        if (color) return {
          backgroundColor: color
        };
        return {};
      },
      /** 本月的月份标签高亮为蓝色 */
      getMonthLabelStyle(year, monthIndex) {
        if (monthIndex === this.todayMonth && year === this.todayYear) {
          return {
            color: '#117bca'
          };
        }
        return {};
      },
      // 测量一屏高度
      measureSectionHeight() {
        try {
          uni.createSelectorQuery().in(this).select('.year-scroll-container').boundingClientRect(rect => {
            if (rect && rect.height > 0) {
              this.sectionHeight = rect.height;
            }
          }).exec();
        } catch (e) {}
      },

      /** 按需预加载目标屏对应的年份（最多向前预取 60 屏防御死循环） */
      // 确保某一屏已加载（按需懒加载，最多加载到目标屏）
      ensureYearLoaded(targetIndex) {
        let guard = 0;
        while (this.yearList.length <= targetIndex && guard < 60) {
          const before = this.yearList.length;
          this.loadNextYear();
          guard++;
          if (this.yearList.length === before) break;
        }
      },

      /**
       * 吸附到目标 scrollTop：先确保目标屏已加载，限制在已加载范围内，
       * 然后通过改 scrollTop 触发吸附动画，700ms 兜底解锁。
       */
      // 吸附到指定位置（一次只移动一屏）
      snapTo(target) {
        const H = this.sectionHeight;
        if (!H || this.yearList.length <= 0) return;

        // 先确保目标屏已加载
        this.ensureYearLoaded(Math.floor(target / H));

        // 限制目标不超出已加载范围，避免跳到未加载的年份
        const maxTarget = (this.yearList.length - 1) * H;
        if (target > maxTarget) target = maxTarget;
        if (target < 0) target = 0;

        if (Math.abs(target - this.scrollTop) < 1) return;

        this.isSnapping = true;
        this.snapTarget = target;
        this.$nextTick(() => {
          this.scrollTop = target;
          if (this.snapTimer) clearTimeout(this.snapTimer);
          this.snapTimer = setTimeout(() => {
            this.isSnapping = false;
            this.snapTarget = null;
          }, 700);
        });
      },

      /** 滚动到底部：懒加载更早一个年份 */
      // 滚动到底部，加载下一年份
      onScrollToLower() {
        console.log('滚动到底部，加载更多年份');
        this.loadNextYear();
      },

      /**
       * 滚动吸附判定：离开当前屏超过 2/3 就吸附到下一屏；
       * 离开不足 1/3 就吸附回当前屏；中间区间不吸附，让用户自由停。
       */
      // 滚动事件（实现吸附）
      onScroll(e) {
        const H = this.sectionHeight;
        if (!H) return;
        const st = e.detail.scrollTop;

        // 吸附动画进行中：等待到达目标后解锁
        if (this.isSnapping) {
          if (this.snapTarget !== null && Math.abs(st - this.snapTarget) < 2) {
            this.isSnapping = false;
            this.snapTarget = null;
            this.scrollTop = st;
            if (this.snapTimer) {
              clearTimeout(this.snapTimer);
              this.snapTimer = null;
            }
          }
          return;
        }

        const index = Math.floor(st / H);
        const offset = st - index * H;

        // 上划：下一个年份占屏超过 2/3，吸附到下一屏
        if (offset > H * (2 / 3)) {
          this.snapTo((index + 1) * H);
        } else if (offset < H * (1 / 3)) {
          // 下划：当前年份重新占屏超过 2/3，吸附回当前屏
          this.snapTo(index * H);
        }
      }
    }
  };
</script>

<style lang="scss" scoped>
  .year-container {
    min-height: 100vh;
    background: var(--bg-primary);
    padding-bottom: env(safe-area-inset-bottom);
  }

  .year-scroll-container {
    height: 100vh;
  }

  .scroll-spacer {
    height: 2px;
  }

  .year-section {
    height: 100vh;
    border-bottom: 2rpx solid var(--border-color);
  }

  .year-header {
    padding: 30rpx 20rpx;
    text-align: center;
  }

  .year-title {
    font-size: 32rpx;
    font-weight: bold;
    color: var(--text-primary);
  }

  .year-grid {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
  }

  .month-block {
    width: calc(33.333% - 1rpx);
    padding: 10rpx;
    box-sizing: border-box;
    cursor: pointer;
    margin-bottom: 5rpx;
  }

  .month-label {
    margin-bottom: 10rpx;
    margin-left: 10rpx;
    pointer-events: none;
  }

  .month-text {
    font-size: 28rpx;
    font-weight: bold;
    color: var(--text-primary);
    pointer-events: none;
  }

  .weekday-row-sm {
    display: flex;
    justify-content: space-around;
    margin-bottom: 5rpx;
    pointer-events: none;
  }

  .weekday-sm {
    font-size: 16rpx;
    color: var(--text-muted);
    width: 36rpx;
    text-align: center;
    pointer-events: none;
  }

  .month-days-grid {
    display: flex;
    flex-wrap: wrap;
    pointer-events: none;
  }

  .day-cell-sm {
    width: 28rpx;
    height: 40rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 5rpx;
    margin: 2rpx 2rpx;
    pointer-events: none;
  }

  .day-text-sm {
    font-size: 18rpx;
    color: var(--text-primary);
    pointer-events: none;
  }

  .dark {
    .year-title {
      color: var(--text-primary);
    }

    .month-text {
      color: var(--text-primary);
    }

    .weekday-sm {
      color: var(--text-muted);
    }

    .day-text-sm {
      color: var(--text-secondary);
    }
  }

  .light {
    background: linear-gradient(to bottom, var(--bg-primary) 0%, var(--bg-secondary) 100%);

    .year-title {
      color: var(--text-primary);
    }

    .month-block {
      background: var(--bg-tertiary);
    }

    .month-text {
      color: var(--text-primary);
    }

    .weekday-sm {
      color: var(--text-muted);
    }

    .day-text-sm {
      color: var(--text-secondary);
    }

    .year-section {
      border-bottom-color: var(--border-color);
    }
  }

  .year-container.light {
    background: var(--bg-primary);
  }

  .year-container.light .year-title {
    color: var(--text-primary);
  }

  .year-container.light .month-text {
    color: var(--text-primary);
  }

  .year-container.light .weekday-sm {
    color: var(--text-muted);
  }

  .year-container.light .day-text-sm {
    color: var(--text-secondary);
  }

  .year-container.light .year-section {
    border-bottom-color: var(--border-color);
  }

  .year-container.light .month-block {
    background: var(--bg-tertiary);
  }
</style>